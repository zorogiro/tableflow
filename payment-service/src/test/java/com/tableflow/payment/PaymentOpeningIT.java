package com.tableflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.tableflow.payment.application.ConflictingOrderException;
import com.tableflow.payment.application.OrderToPay;
import com.tableflow.payment.application.PaymentOpening;
import com.tableflow.payment.application.PaymentRepository;
import com.tableflow.payment.domain.Money;
import com.tableflow.payment.domain.PaymentStatus;
import com.tableflow.testsupport.PostgresTestConfiguration;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Opening payments against the database: concurrency, atomicity and tenant isolation. */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class PaymentOpeningIT {

  @Autowired private PaymentOpening opening;
  @Autowired private PaymentRepository payments;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private EntityManager entities;

  @Test
  void findByOrder_anotherRestaurant_findsNothing() {
    var order = anOrder(UUID.randomUUID(), UUID.randomUUID());

    opening.open(order);

    assertThat(payments.findByOrder(order.restaurantId(), order.orderId())).isPresent();
    assertThat(payments.findByOrder(UUID.randomUUID(), order.orderId())).isEmpty();
  }

  @Test
  void open_sameEventAtTheSameTime_opensOnePaymentWithoutAnError() throws Exception {
    var order = anOrder(UUID.randomUUID(), UUID.randomUUID());

    var attempts = atTheSameTime(List.of(order, order));

    attempts.forEach(attempt -> assertThat(attempt).succeedsWithin(10, TimeUnit.SECONDS));
    assertThat(paymentsOf(order.orderId())).isEqualTo(1);
  }

  /** The loser fails on the unique key and, delivered again, finds the payment and agrees. */
  @Test
  void open_aSecondAnnouncementWhileTheFirstIsUncommitted_failsAndSucceedsWhenRepeated()
      throws Exception {
    var first = anOrder(UUID.randomUUID(), UUID.randomUUID());
    var second =
        new OrderToPay(
            UUID.randomUUID(),
            first.restaurantId(),
            first.orderId(),
            first.tableId(),
            first.sessionId(),
            first.total());
    ExecutorService thread = Executors.newSingleThreadExecutor();
    try {
      // The first stays open until the second is waiting for its unique key.
      var loser =
          new TransactionTemplate(transactionManager)
              .execute(
                  status -> {
                    opening.open(first);
                    entities.flush();
                    var attempt = CompletableFuture.runAsync(() -> opening.open(second), thread);
                    await().atMost(Duration.ofSeconds(10)).until(this::someoneWaitsForALock);
                    return attempt;
                  });

      assertThat(loser)
          .failsWithin(10, TimeUnit.SECONDS)
          .withThrowableThat()
          .withCauseInstanceOf(DataIntegrityViolationException.class);
    } finally {
      thread.shutdownNow();
    }
    assertThat(processedTimes(second.eventId())).isZero();

    opening.open(second);

    assertThat(processedTimes(second.eventId())).isEqualTo(1);
    assertThat(paymentsOf(first.orderId())).isEqualTo(1);
  }

  /** The database lists the statuses too, and Hibernate does not compare the two lists. */
  @ParameterizedTest
  @EnumSource(PaymentStatus.class)
  void schema_everyStatus_canBeStored(PaymentStatus status) {
    var order = anOrder(UUID.randomUUID(), UUID.randomUUID());
    opening.open(order);

    int updated =
        jdbc.update(
            "update payment set status = ? where order_id = ?", status.name(), order.orderId());

    assertThat(updated).isEqualTo(1);
  }

  @Test
  void open_contradictingAnEarlierAnnouncement_recordsNothingOfIt() {
    var first = anOrder(UUID.randomUUID(), UUID.randomUUID());
    opening.open(first);
    var contradiction =
        new OrderToPay(
            UUID.randomUUID(),
            first.restaurantId(),
            first.orderId(),
            first.tableId(),
            first.sessionId(),
            Money.of(1, "EUR"));

    assertThatThrownBy(() -> opening.open(contradiction))
        .isInstanceOf(ConflictingOrderException.class);

    // Rolled back with the effects it never had: replayed later, it is looked at again.
    assertThat(processedTimes(contradiction.eventId())).isZero();
  }

  private List<CompletableFuture<Void>> atTheSameTime(List<OrderToPay> orders) throws Exception {
    ExecutorService threads = Executors.newFixedThreadPool(orders.size());
    try {
      var start = new CyclicBarrier(orders.size());
      var attempts =
          IntStream.range(0, orders.size())
              .mapToObj(
                  i ->
                      CompletableFuture.runAsync(
                          () -> {
                            awaitQuietly(start);
                            opening.open(orders.get(i));
                          },
                          threads))
              .toList();
      threads.shutdown();
      assertThat(threads.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
      return attempts;
    } finally {
      threads.shutdownNow();
    }
  }

  private static void awaitQuietly(CyclicBarrier barrier) {
    try {
      barrier.await(10, TimeUnit.SECONDS);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static OrderToPay anOrder(UUID restaurant, UUID order) {
    return new OrderToPay(
        UUID.randomUUID(),
        restaurant,
        order,
        UUID.randomUUID(),
        UUID.randomUUID(),
        Money.of(1300, "EUR"));
  }

  private long processedTimes(UUID eventId) {
    return jdbc.queryForObject(
        "select count(*) from processed_event where event_id = ?", Long.class, eventId);
  }

  private boolean someoneWaitsForALock() {
    return jdbc.queryForObject(
            "select count(*) from pg_stat_activity where datname = current_database()"
                + " and wait_event_type = 'Lock'",
            Long.class)
        > 0;
  }

  private long paymentsOf(UUID orderId) {
    return jdbc.queryForObject(
        "select count(*) from payment where order_id = ?", Long.class, orderId);
  }
}
