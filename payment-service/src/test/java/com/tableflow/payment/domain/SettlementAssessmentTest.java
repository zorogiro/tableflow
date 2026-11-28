package com.tableflow.payment.domain;

import static com.tableflow.payment.domain.SettlementOutcome.AMOUNT_MISMATCH;
import static com.tableflow.payment.domain.SettlementOutcome.APPLIED;
import static com.tableflow.payment.domain.SettlementOutcome.NEEDS_REFUND;
import static com.tableflow.payment.domain.SettlementOutcome.NO_CHANGE;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/** What news from the card processor means for a payment. Assessing changes nothing. */
class SettlementAssessmentTest {

  private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");
  private static final Money TOTAL = Money.of(1300, "EUR");

  @Test
  void assessSuccess_pendingAndTheFullAmount_applies() {
    var payment = aPayment();

    assertThat(payment.assessSuccess(TOTAL)).isEqualTo(APPLIED);
    assertThat(payment.status()).isEqualTo(PaymentStatus.PENDING);
  }

  @ParameterizedTest
  @CsvSource({"1299, EUR", "1301, EUR", "0, EUR", "1300, GBP"})
  void assessSuccess_anotherAmountOrCurrency_isAMismatch(long amount, String currency) {
    assertThat(aPayment().assessSuccess(Money.of(amount, currency))).isEqualTo(AMOUNT_MISMATCH);
  }

  static Stream<Consumer<Payment>> notPendingAnyMore() {
    return Stream.of(
        payment -> payment.succeed(NOW),
        payment -> payment.fail(NOW),
        payment -> payment.expire(NOW),
        payment -> {
          payment.succeed(NOW);
          payment.startRefund(NOW);
        },
        payment -> {
          payment.succeed(NOW);
          payment.startRefund(NOW);
          payment.completeRefund(NOW);
        });
  }

  /** Money that arrives for a settled payment has to go back, whatever its amount. */
  @ParameterizedTest
  @MethodSource("notPendingAnyMore")
  void assessSuccess_notPending_needsARefund(Consumer<Payment> settle) {
    var payment = aPayment();
    settle.accept(payment);

    assertThat(payment.assessSuccess(TOTAL)).isEqualTo(NEEDS_REFUND);
    assertThat(payment.assessSuccess(Money.of(1, "EUR"))).isEqualTo(NEEDS_REFUND);
  }

  @Test
  void assessCancellation_pendingAndTheFullAmount_applies() {
    var payment = aPayment();

    assertThat(payment.assessCancellation(TOTAL)).isEqualTo(APPLIED);
    assertThat(payment.status()).isEqualTo(PaymentStatus.PENDING);
  }

  /** Giving up part of the amount does not give up the order. */
  @ParameterizedTest
  @CsvSource({"500, EUR", "1300, GBP"})
  void assessCancellation_anotherAmount_changesNothing(long amount, String currency) {
    assertThat(aPayment().assessCancellation(Money.of(amount, currency))).isEqualTo(NO_CHANGE);
  }

  @ParameterizedTest
  @MethodSource("notPendingAnyMore")
  void assessCancellation_notPending_changesNothing(Consumer<Payment> settle) {
    var payment = aPayment();
    settle.accept(payment);

    assertThat(payment.assessCancellation(TOTAL)).isEqualTo(NO_CHANGE);
  }

  private static Payment aPayment() {
    return Payment.open(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        TOTAL,
        NOW);
  }
}
