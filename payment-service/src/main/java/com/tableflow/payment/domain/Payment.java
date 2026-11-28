package com.tableflow.payment.domain;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * What one order owes, and whether it has been paid. There is one per order; the amount comes from
 * order-service and never from a customer. The status changes only through the methods below.
 */
@Entity
@Table(name = "payment")
public class Payment {

  @Id private UUID id;

  @Column(name = "restaurant_id", nullable = false, updatable = false)
  private UUID restaurantId;

  @Column(name = "order_id", nullable = false, updatable = false)
  private UUID orderId;

  @Column(name = "table_id", nullable = false, updatable = false)
  private UUID tableId;

  @Column(name = "session_id", nullable = false, updatable = false)
  private UUID sessionId;

  @Embedded
  @AttributeOverride(
      name = "minorUnits",
      column = @Column(name = "total_minor_units", nullable = false, updatable = false))
  @AttributeOverride(
      name = "currency",
      column = @Column(name = "currency", nullable = false, updatable = false, length = 3))
  private Money total;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private PaymentStatus status;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  @Version private Long version;

  protected Payment() {}

  private Payment(
      UUID id,
      UUID restaurantId,
      UUID orderId,
      UUID tableId,
      UUID sessionId,
      Money total,
      Instant now) {
    this.id = Objects.requireNonNull(id, "id");
    this.restaurantId = Objects.requireNonNull(restaurantId, "restaurantId");
    this.orderId = Objects.requireNonNull(orderId, "orderId");
    this.tableId = Objects.requireNonNull(tableId, "tableId");
    this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
    this.total = Objects.requireNonNull(total, "total");
    this.status = PaymentStatus.PENDING;
    this.createdAt = databaseTime(now);
    this.updatedAt = this.createdAt;
  }

  /** The payment an order awaits. */
  public static Payment open(
      UUID id,
      UUID restaurantId,
      UUID orderId,
      UUID tableId,
      UUID sessionId,
      Money total,
      Instant now) {
    if (total.minorUnits() == 0) {
      throw new BusinessRuleException("There is nothing to pay");
    }
    return new Payment(id, restaurantId, orderId, tableId, sessionId, total, now);
  }

  public void succeed(Instant now) {
    transitionTo(PaymentStatus.SUCCEEDED, now);
  }

  public void fail(Instant now) {
    transitionTo(PaymentStatus.FAILED, now);
  }

  public void expire(Instant now) {
    transitionTo(PaymentStatus.EXPIRED, now);
  }

  public void startRefund(Instant now) {
    transitionTo(PaymentStatus.REFUND_PENDING, now);
  }

  public void completeRefund(Instant now) {
    transitionTo(PaymentStatus.REFUNDED, now);
  }

  /**
   * What the processor's report of received money means. It changes nothing: the caller records the
   * report first, and calls {@link #succeed} only if it is news.
   */
  public SettlementOutcome assessSuccess(Money received) {
    if (status != PaymentStatus.PENDING) {
      return SettlementOutcome.NEEDS_REFUND;
    }
    return total.equals(received) ? SettlementOutcome.APPLIED : SettlementOutcome.AMOUNT_MISMATCH;
  }

  /**
   * What the processor's report of a cancelled charge means: the order fails only if the whole
   * amount was given up while still awaited. It changes nothing, like {@link #assessSuccess}.
   */
  public SettlementOutcome assessCancellation(Money cancelled) {
    return status == PaymentStatus.PENDING && total.equals(cancelled)
        ? SettlementOutcome.APPLIED
        : SettlementOutcome.NO_CHANGE;
  }

  /** Whether this payment was opened for exactly these facts of its order. */
  public boolean isFor(UUID table, UUID session, Money amount) {
    return tableId.equals(table) && sessionId.equals(session) && total.equals(amount);
  }

  private void transitionTo(PaymentStatus target, Instant now) {
    if (!status.canBecome(target)) {
      throw new IllegalStateTransitionException(
          "Payment", id, "cannot go from %s to %s".formatted(status, target));
    }
    updatedAt = databaseTime(now);
    status = target;
  }

  /** Cut to the microseconds the database keeps, so a value read back equals the one written. */
  private static Instant databaseTime(Instant time) {
    return Objects.requireNonNull(time, "time").truncatedTo(ChronoUnit.MICROS);
  }

  public UUID id() {
    return id;
  }

  public UUID restaurantId() {
    return restaurantId;
  }

  public UUID orderId() {
    return orderId;
  }

  public UUID tableId() {
    return tableId;
  }

  public UUID sessionId() {
    return sessionId;
  }

  public Money total() {
    return total;
  }

  public PaymentStatus status() {
    return status;
  }

  public Instant createdAt() {
    return createdAt;
  }

  public Instant updatedAt() {
    return updatedAt;
  }
}
