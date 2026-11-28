package com.tableflow.payment.domain;

import static com.tableflow.payment.domain.PaymentStatus.EXPIRED;
import static com.tableflow.payment.domain.PaymentStatus.FAILED;
import static com.tableflow.payment.domain.PaymentStatus.PENDING;
import static com.tableflow.payment.domain.PaymentStatus.REFUNDED;
import static com.tableflow.payment.domain.PaymentStatus.REFUND_PENDING;
import static com.tableflow.payment.domain.PaymentStatus.SUCCEEDED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class PaymentTest {

  private static final Instant OPENED = Instant.parse("2026-11-28T12:00:00Z");
  private static final Instant LATER = OPENED.plusSeconds(60);
  private static final Money TOTAL = Money.of(1300, "EUR");

  /** Each move of the state machine, under the status it leads to. */
  private static final Map<PaymentStatus, BiConsumer<Payment, Instant>> MOVES =
      Map.of(
          SUCCEEDED, Payment::succeed,
          FAILED, Payment::fail,
          EXPIRED, Payment::expire,
          REFUND_PENDING, Payment::startRefund,
          REFUNDED, Payment::completeRefund);

  private static final Map<PaymentStatus, List<PaymentStatus>> ALLOWED =
      Map.of(
          PENDING, List.of(SUCCEEDED, FAILED, EXPIRED),
          SUCCEEDED, List.of(REFUND_PENDING),
          FAILED, List.of(),
          EXPIRED, List.of(),
          REFUND_PENDING, List.of(REFUNDED),
          REFUNDED, List.of());

  @Test
  void open_anOrder_awaitsPayment() {
    UUID restaurant = UUID.randomUUID();
    UUID order = UUID.randomUUID();

    var payment =
        Payment.open(
            UUID.randomUUID(),
            restaurant,
            order,
            UUID.randomUUID(),
            UUID.randomUUID(),
            TOTAL,
            OPENED.plusNanos(1));

    assertThat(payment.status()).isEqualTo(PENDING);
    assertThat(payment.restaurantId()).isEqualTo(restaurant);
    assertThat(payment.orderId()).isEqualTo(order);
    assertThat(payment.total()).isEqualTo(TOTAL);
    // Cut to what the database keeps.
    assertThat(payment.createdAt()).isEqualTo(OPENED);
    assertThat(payment.updatedAt()).isEqualTo(OPENED);
  }

  @Test
  void open_nothingToPay_isRefused() {
    var free = Money.of(0, "EUR");

    assertThatThrownBy(
            () ->
                Payment.open(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    free,
                    OPENED))
        .isInstanceOf(BusinessRuleException.class);
  }

  static Stream<Arguments> everyMove() {
    return Arrays.stream(PaymentStatus.values())
        .flatMap(from -> MOVES.keySet().stream().map(to -> Arguments.of(from, to)));
  }

  @ParameterizedTest(name = "{0} to {1}")
  @MethodSource("everyMove")
  void move_fromAStatus_isMadeOnlyIfAllowed(PaymentStatus from, PaymentStatus to) {
    var payment = paymentIn(from);

    if (ALLOWED.get(from).contains(to)) {
      MOVES.get(to).accept(payment, LATER);

      assertThat(payment.status()).isEqualTo(to);
      assertThat(payment.updatedAt()).isEqualTo(LATER);
    } else {
      assertThatThrownBy(() -> MOVES.get(to).accept(payment, LATER))
          .isInstanceOf(IllegalStateTransitionException.class)
          .hasMessageContaining(from.name());
      assertThat(payment.status()).isEqualTo(from);
      assertThat(payment.updatedAt()).isEqualTo(OPENED);
    }
  }

  @Test
  void isFor_theSameFacts_isTrueAndOtherwiseFalse() {
    UUID table = UUID.randomUUID();
    UUID session = UUID.randomUUID();
    var payment =
        Payment.open(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), table, session, TOTAL, OPENED);

    assertThat(payment.isFor(table, session, TOTAL)).isTrue();
    assertThat(payment.isFor(UUID.randomUUID(), session, TOTAL)).isFalse();
    assertThat(payment.isFor(table, UUID.randomUUID(), TOTAL)).isFalse();
    assertThat(payment.isFor(table, session, Money.of(1301, "EUR"))).isFalse();
    assertThat(payment.isFor(table, session, Money.of(1300, "USD"))).isFalse();
  }

  /** Reached through the real moves, so that no test builds an impossible payment. */
  private static Payment paymentIn(PaymentStatus status) {
    var payment =
        Payment.open(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            TOTAL,
            OPENED);
    switch (status) {
      case PENDING -> {}
      case SUCCEEDED -> payment.succeed(OPENED);
      case FAILED -> payment.fail(OPENED);
      case EXPIRED -> payment.expire(OPENED);
      case REFUND_PENDING -> {
        payment.succeed(OPENED);
        payment.startRefund(OPENED);
      }
      case REFUNDED -> {
        payment.succeed(OPENED);
        payment.startRefund(OPENED);
        payment.completeRefund(OPENED);
      }
    }
    return payment;
  }
}
