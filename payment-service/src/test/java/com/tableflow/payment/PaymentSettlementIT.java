package com.tableflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.tableflow.payment.application.OrderToPay;
import com.tableflow.payment.application.PaymentClaim;
import com.tableflow.payment.application.PaymentOpening;
import com.tableflow.payment.application.PaymentRepository;
import com.tableflow.payment.application.PaymentSettlement;
import com.tableflow.payment.application.ProviderNotification;
import com.tableflow.payment.domain.Money;
import com.tableflow.payment.domain.Payment;
import com.tableflow.payment.domain.PaymentStatus;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Every row of the decision table (docs/plans/T13.md), against the database. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class PaymentSettlementIT {

  private static final Money TOTAL = Money.of(2450, "EUR");

  @Autowired private PaymentSettlement settlement;
  @Autowired private PaymentOpening opening;
  @Autowired private PaymentRepository payments;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  void settle_successForTheFullAmount_completesThePaymentAndAnnouncesIt() {
    var payment = anOpenPayment();
    var success = succeeded(payment, intent(), TOTAL);

    settlement.settle(success, "req-success");

    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCEEDED);
    var event = singleEventOf(payment);
    assertThat(event)
        .containsEntry("event_type", "payment.completed")
        .containsEntry("event_version", 1)
        .containsEntry("restaurant_id", payment.restaurantId())
        .containsEntry("request_id", "req-success");
    String body = (String) event.get("body");
    assertThat(JsonPath.<String>read(body, "$.payload.paymentId"))
        .isEqualTo(payment.id().toString());
    assertThat(JsonPath.<Integer>read(body, "$.payload.totalMinorUnits")).isEqualTo(2450);
    assertThat(JsonPath.<String>read(body, "$.payload.currency")).isEqualTo("EUR");
    assertThat(recordOf(success))
        .containsEntry("event_type", "payment_intent.succeeded")
        .containsEntry("intent_id", success.intentId())
        .containsEntry("restaurant_id", payment.restaurantId())
        .containsEntry("order_id", payment.orderId())
        .containsEntry("amount_minor_units", 2450L)
        .containsEntry("currency", "EUR")
        .containsEntry("outcome", "APPLIED");
  }

  @Test
  void settle_theSameEventThreeTimes_changesAndAnnouncesOnce(CapturedOutput output) {
    var payment = anOpenPayment();
    var success = succeeded(payment, intent(), TOTAL);

    settlement.settle(success, null);
    settlement.settle(success, null);
    settlement.settle(success, null);

    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCEEDED);
    assertThat(eventsOf(payment)).hasSize(1);
    assertThat(recordsOf(payment)).hasSize(1);
    // A repeat is not mistaken for a second payment of the order.
    assertThat(linesNaming(output, success.intentId()))
        .noneMatch(line -> line.contains("NEEDS_REFUND"));
  }

  @Test
  void settle_theSameEventAtTheSameTime_changesOnceWithoutAnError() throws Exception {
    var payment = anOpenPayment();
    var success = succeeded(payment, intent(), TOTAL);

    atTheSameTime(success, success);

    assertThat(eventsOf(payment)).hasSize(1);
    assertThat(recordsOf(payment)).hasSize(1);
  }

  @Test
  void settle_theSameSuccessUnderAnotherEventId_isIgnored() {
    var payment = anOpenPayment();
    String intent = intent();

    settlement.settle(succeeded(payment, intent, TOTAL), null);
    settlement.settle(succeeded(payment, intent, TOTAL), null);

    assertThat(eventsOf(payment)).hasSize(1);
    assertThat(recordsOf(payment)).hasSize(1);
  }

  @Test
  void settle_theSameUnmatchedSuccessUnderAnotherEventId_isRecordedOnce() {
    String intent = intent();
    var first = new ProviderNotification.Succeeded(eventId(), intent, Optional.empty(), TOTAL);
    var again = new ProviderNotification.Succeeded(eventId(), intent, Optional.empty(), TOTAL);

    settlement.settle(first, null);
    settlement.settle(again, null);

    assertThat(
            jdbc.queryForObject(
                "select count(*) from processed_webhook where intent_id = ?", Long.class, intent))
        .isEqualTo(1);
  }

  /** The customer paid twice: the order is paid once and the other money has to go back. */
  @Test
  void settle_twoSuccessesOfOneOrderAtTheSameTime_completesOnceAndKeepsTheOtherForRefund(
      CapturedOutput output) throws Exception {
    var payment = anOpenPayment();

    atTheSameTime(succeeded(payment, intent(), TOTAL), succeeded(payment, intent(), TOTAL));

    assertThat(eventsOf(payment)).hasSize(1);
    assertThat(recordsOf(payment))
        .extracting(row -> row.get("outcome"))
        .containsExactlyInAnyOrder("APPLIED", "NEEDS_REFUND");
    assertThat(linesNaming(output, payment.orderId().toString()))
        .anyMatch(line -> line.contains("ERROR") && line.contains("NEEDS_REFUND"));
  }

  @ParameterizedTest
  @CsvSource({"2449, EUR", "2451, EUR", "2450, GBP"})
  void settle_successForAnotherAmount_leavesThePaymentPending(
      long amount, String currency, CapturedOutput output) {
    var payment = anOpenPayment();
    var wrong = succeeded(payment, intent(), Money.of(amount, currency));

    settlement.settle(wrong, null);

    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.PENDING);
    assertThat(eventsOf(payment)).isEmpty();
    assertThat(recordOf(wrong)).containsEntry("outcome", "AMOUNT_MISMATCH");
    assertThat(linesNaming(output, wrong.eventId()))
        .anyMatch(line -> line.contains("ERROR") && line.contains("AMOUNT_MISMATCH"));
  }

  @Test
  void settle_cancellationOfTheFullAmount_failsThePaymentAndAnnouncesIt() {
    var payment = anOpenPayment();
    var cancelled = cancelled(payment, TOTAL);

    settlement.settle(cancelled, "req-cancel");

    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.FAILED);
    var event = singleEventOf(payment);
    assertThat(event).containsEntry("event_type", "payment.failed");
    assertThat(JsonPath.<String>read((String) event.get("body"), "$.payload.reason"))
        .isEqualTo("CANCELLED_AT_PROVIDER");
    assertThat(recordOf(cancelled)).containsEntry("outcome", "APPLIED");
  }

  @Test
  void settle_cancellationOfAnotherAmount_changesNothing() {
    var payment = anOpenPayment();
    var partial = cancelled(payment, Money.of(500, "EUR"));

    settlement.settle(partial, null);

    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.PENDING);
    assertThat(eventsOf(payment)).isEmpty();
    assertThat(recordOf(partial)).containsEntry("outcome", "NO_CHANGE");
  }

  /** Out of order: news older than the success must not undo it. */
  @Test
  void settle_cancellationOrDeclineAfterSuccess_changesNothing() {
    var payment = anOpenPayment();
    settlement.settle(succeeded(payment, intent(), TOTAL), null);
    var cancelled = cancelled(payment, TOTAL);
    var declined = declined(payment);

    settlement.settle(cancelled, null);
    settlement.settle(declined, null);

    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCEEDED);
    assertThat(eventsOf(payment)).hasSize(1);
    assertThat(recordOf(cancelled)).containsEntry("outcome", "NO_CHANGE");
    assertThat(recordOf(declined)).containsEntry("outcome", "DECLINE_NOTED");
  }

  @Test
  void settle_declineThenSuccess_completesThePayment() {
    var payment = anOpenPayment();

    settlement.settle(declined(payment), null);
    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.PENDING);
    assertThat(eventsOf(payment)).isEmpty();
    settlement.settle(succeeded(payment, intent(), TOTAL), null);

    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCEEDED);
    assertThat(eventsOf(payment)).hasSize(1);
  }

  @Test
  void settle_successAfterTheOrderFailed_isKeptForRefund() {
    var payment = anOpenPayment();
    settlement.settle(cancelled(payment, TOTAL), null);
    var late = succeeded(payment, intent(), TOTAL);

    settlement.settle(late, null);

    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.FAILED);
    assertThat(eventsOf(payment))
        .extracting(row -> row.get("event_type"))
        .containsExactly("payment.failed");
    assertThat(recordOf(late)).containsEntry("outcome", "NEEDS_REFUND");
  }

  /** The metadata names an order, but under a restaurant it does not belong to. */
  @Test
  void settle_anotherRestaurantsOrder_isUnmatchedAndChangesNothing(CapturedOutput output) {
    var payment = anOpenPayment();
    var foreign =
        new ProviderNotification.Succeeded(
            eventId(),
            intent(),
            Optional.of(new PaymentClaim(UUID.randomUUID(), payment.orderId(), null)),
            TOTAL);

    settlement.settle(foreign, null);

    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.PENDING);
    assertThat(eventsOf(payment)).isEmpty();
    assertThat(recordOf(foreign)).containsEntry("outcome", "UNMATCHED");
    assertThat(linesNaming(output, foreign.eventId()))
        .anyMatch(line -> line.contains("ERROR") && line.contains("UNMATCHED"));
  }

  @Test
  void settle_noUsableMetadata_isRecordedAsUnmatched() {
    var unknown = new ProviderNotification.Succeeded(eventId(), intent(), Optional.empty(), TOTAL);

    settlement.settle(unknown, null);

    assertThat(recordOf(unknown))
        .containsEntry("outcome", "UNMATCHED")
        .containsEntry("restaurant_id", null)
        .containsEntry("order_id", null);
  }

  @Test
  void settle_cancellationOrDeclineWithNoPayment_isRecordedAsUnmatched() {
    var cancelled =
        new ProviderNotification.Cancelled(eventId(), intent(), Optional.empty(), TOTAL);
    var declined = new ProviderNotification.Declined(eventId(), intent(), Optional.empty(), TOTAL);

    settlement.settle(cancelled, null);
    settlement.settle(declined, null);

    assertThat(recordOf(cancelled)).containsEntry("outcome", "UNMATCHED");
    assertThat(recordOf(declined)).containsEntry("outcome", "UNMATCHED");
  }

  @Test
  void settle_aShareInTheMetadata_isStored() {
    var payment = anOpenPayment();
    UUID share = UUID.randomUUID();
    var success =
        new ProviderNotification.Succeeded(
            eventId(),
            intent(),
            Optional.of(new PaymentClaim(payment.restaurantId(), payment.orderId(), share)),
            TOTAL);

    settlement.settle(success, null);

    assertThat(recordOf(success)).containsEntry("share_id", share);
  }

  /** The change, the record and the event are one unit: Stripe's next delivery applies all. */
  @Test
  void settle_theEventCannotBeWritten_commitsNothingAndTheRepeatApplies() {
    var payment = anOpenPayment();
    var success = succeeded(payment, intent(), TOTAL);
    // The database refuses this order's event, as it would any row it cannot take.
    jdbc.execute(
        "alter table outbox_event add constraint settlement_it_refusal"
            + " check (aggregate_id <> '%s') not valid".formatted(payment.orderId()));
    try {
      assertThatThrownBy(() -> settlement.settle(success, null))
          .isInstanceOf(DataIntegrityViolationException.class);
      assertThat(statusOf(payment)).isEqualTo(PaymentStatus.PENDING);
      assertThat(recordsOf(payment)).isEmpty();
    } finally {
      jdbc.execute("alter table outbox_event drop constraint settlement_it_refusal");
    }

    settlement.settle(success, null);

    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCEEDED);
    assertThat(eventsOf(payment)).hasSize(1);
  }

  /** Waiting is limited: the failure reaches Stripe, which delivers the event again. */
  @Test
  void settle_thePaymentLockedTooLong_failsAndRecordsNothing() {
    var payment = anOpenPayment();
    // A decline updates no payment: only the lock taken for it can make it wait.
    var declined = declined(payment);

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              jdbc.queryForList("select id from payment where id = ? for update", payment.id());
              var attempt = CompletableFuture.runAsync(() -> settlement.settle(declined, null));
              assertThat(attempt)
                  .failsWithin(10, TimeUnit.SECONDS)
                  .withThrowableThat()
                  .havingCause()
                  .isInstanceOf(PessimisticLockingFailureException.class);
            });

    assertThat(statusOf(payment)).isEqualTo(PaymentStatus.PENDING);
    assertThat(recordsOf(payment)).isEmpty();
  }

  private static List<String> linesNaming(CapturedOutput output, String name) {
    return output.getAll().lines().filter(line -> line.contains(name)).toList();
  }

  private void atTheSameTime(ProviderNotification first, ProviderNotification second)
      throws Exception {
    var barrier = new CyclicBarrier(2);
    ExecutorService threads = Executors.newFixedThreadPool(2);
    try {
      var attempts =
          List.of(first, second).stream()
              .map(
                  notification ->
                      CompletableFuture.runAsync(
                          () -> {
                            await(barrier);
                            settlement.settle(notification, null);
                          },
                          threads))
              .toList();
      for (var attempt : attempts) {
        attempt.get(10, TimeUnit.SECONDS);
      }
    } finally {
      threads.shutdownNow();
    }
  }

  private static void await(CyclicBarrier barrier) {
    try {
      barrier.await(10, TimeUnit.SECONDS);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private Payment anOpenPayment() {
    var order =
        new OrderToPay(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            TOTAL);
    opening.open(order);
    return payments.findByOrder(order.restaurantId(), order.orderId()).orElseThrow();
  }

  private static ProviderNotification.Succeeded succeeded(
      Payment payment, String intent, Money amount) {
    return new ProviderNotification.Succeeded(eventId(), intent, claimOf(payment), amount);
  }

  private static ProviderNotification.Cancelled cancelled(Payment payment, Money amount) {
    return new ProviderNotification.Cancelled(eventId(), intent(), claimOf(payment), amount);
  }

  private static ProviderNotification.Declined declined(Payment payment) {
    return new ProviderNotification.Declined(eventId(), intent(), claimOf(payment), TOTAL);
  }

  private static Optional<PaymentClaim> claimOf(Payment payment) {
    return Optional.of(new PaymentClaim(payment.restaurantId(), payment.orderId(), null));
  }

  private static String eventId() {
    return "evt_" + UUID.randomUUID();
  }

  private static String intent() {
    return "pi_" + UUID.randomUUID();
  }

  private PaymentStatus statusOf(Payment payment) {
    return payments.findByOrder(payment.restaurantId(), payment.orderId()).orElseThrow().status();
  }

  private List<Map<String, Object>> eventsOf(Payment payment) {
    return jdbc.queryForList(
        "select *, payload::text as body from outbox_event where aggregate_id = ?",
        payment.orderId());
  }

  private Map<String, Object> singleEventOf(Payment payment) {
    var events = eventsOf(payment);
    assertThat(events).hasSize(1);
    return events.getFirst();
  }

  private List<Map<String, Object>> recordsOf(Payment payment) {
    return jdbc.queryForList(
        "select * from processed_webhook where order_id = ?", payment.orderId());
  }

  private Map<String, Object> recordOf(ProviderNotification notification) {
    return jdbc.queryForMap(
        "select * from processed_webhook where event_id = ?", notification.eventId());
  }
}
