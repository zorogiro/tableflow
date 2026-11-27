package com.tableflow.order.domain;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * What one customer submits from a table. Prices and the total are computed here from the menu,
 * never taken from the client. The status changes only through the methods below.
 */
@Entity
@Table(name = "orders")
public class Order {

  static final int MAX_LINES = 50;

  @Id private UUID id;

  @Column(name = "restaurant_id", nullable = false, updatable = false)
  private UUID restaurantId;

  @Column(name = "table_id", nullable = false, updatable = false)
  private UUID tableId;

  @Column(name = "session_id", nullable = false, updatable = false)
  private UUID sessionId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private OrderStatus status;

  @Enumerated(EnumType.STRING)
  @Column(name = "cancellation_reason", length = 30)
  private CancellationReason cancellationReason;

  @Embedded
  @AttributeOverride(
      name = "amount",
      column =
          @Column(
              name = "total_amount",
              nullable = false,
              updatable = false,
              precision = 12,
              scale = 2))
  @AttributeOverride(
      name = "currency",
      column = @Column(name = "total_currency", nullable = false, updatable = false, length = 3))
  private Money total;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  @Version private Long version;

  @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
  @OrderBy("lineNumber")
  private List<OrderLine> lines = new ArrayList<>();

  protected Order() {}

  private Order(UUID id, TableSession session, Instant now) {
    this.id = id;
    this.restaurantId = session.restaurantId();
    this.tableId = session.tableId();
    this.sessionId = session.id();
    this.status = OrderStatus.AWAITING_PAYMENT;
    this.createdAt = now;
    this.updatedAt = now;
  }

  /** Creates an order awaiting payment, for an open session and items of the same restaurant. */
  public static Order place(UUID id, TableSession session, List<RequestedItem> items, Instant now) {
    Objects.requireNonNull(id, "id");
    if (!session.isOpen()) {
      throw new BusinessRuleException("The table session is closed");
    }
    if (items.isEmpty() || items.size() > MAX_LINES) {
      throw new BusinessRuleException("An order has 1 to " + MAX_LINES + " lines");
    }
    long distinctItems = items.stream().map(item -> item.menuItem().id()).distinct().count();
    if (distinctItems != items.size()) {
      throw new BusinessRuleException("List each menu item once, with its quantity");
    }
    var order = new Order(id, session, Require.time(now));
    items.forEach(order::addLine);
    order.total =
        order.lines.stream()
            .map(OrderLine::subtotal)
            .reduce(Money::plus)
            .orElseThrow(() -> new IllegalStateException("An order has lines"));
    // Nothing could ever pay it, so it would wait for payment forever.
    if (order.total.amount().signum() == 0) {
      throw new BusinessRuleException("The total of an order must be more than zero");
    }
    return order;
  }

  private void addLine(RequestedItem requested) {
    MenuItem item = requested.menuItem();
    // The same message as for a missing item: nothing is revealed about other restaurants.
    if (!item.restaurantId().equals(restaurantId)) {
      throw new BusinessRuleException("Unknown menu item " + item.id());
    }
    if (!item.isAvailable()) {
      throw new BusinessRuleException("Menu item " + item.id() + " is not available");
    }
    lines.add(new OrderLine(this, lines.size() + 1, requested));
  }

  public void markPaid(Instant now) {
    transitionTo(OrderStatus.PAID, now);
  }

  public void accept(Instant now) {
    transitionTo(OrderStatus.ACCEPTED, now);
  }

  public void markReady(Instant now) {
    transitionTo(OrderStatus.READY, now);
  }

  /** The kitchen cannot prepare a paid order: a refund must follow. */
  public void reject(Instant now) {
    transitionTo(OrderStatus.REJECTED, now);
  }

  /**
   * Cancels an order that is not fully paid. A fully paid order is only cancelled after a refund.
   * Shares already paid on a split bill must be refunded by payment-service (phase 0 review).
   */
  public void cancelUnpaid(CancellationReason reason, Instant now) {
    if (reason == CancellationReason.REJECTED_AND_REFUNDED) {
      throw new BusinessRuleException("An unpaid order has nothing to refund");
    }
    cancelFrom(OrderStatus.AWAITING_PAYMENT, reason, now);
  }

  /** Every payment of a rejected order has been returned. */
  public void completeRefund(Instant now) {
    cancelFrom(OrderStatus.REJECTED, CancellationReason.REJECTED_AND_REFUNDED, now);
  }

  private void cancelFrom(OrderStatus required, CancellationReason reason, Instant now) {
    Objects.requireNonNull(reason, "reason");
    if (status != required) {
      throw illegalMoveTo(OrderStatus.CANCELLED);
    }
    transitionTo(OrderStatus.CANCELLED, now);
    cancellationReason = reason;
  }

  private void transitionTo(OrderStatus target, Instant now) {
    Instant time = Require.time(now);
    if (!status.canBecome(target)) {
      throw illegalMoveTo(target);
    }
    status = target;
    updatedAt = time;
  }

  private IllegalStateTransitionException illegalMoveTo(OrderStatus target) {
    return new IllegalStateTransitionException(
        "Order", id, "cannot go from %s to %s".formatted(status, target));
  }

  public UUID id() {
    return id;
  }

  public UUID restaurantId() {
    return restaurantId;
  }

  public UUID tableId() {
    return tableId;
  }

  public UUID sessionId() {
    return sessionId;
  }

  public OrderStatus status() {
    return status;
  }

  public Optional<CancellationReason> cancellationReason() {
    return Optional.ofNullable(cancellationReason);
  }

  public Money total() {
    return total;
  }

  public Instant createdAt() {
    return createdAt;
  }

  public Instant updatedAt() {
    return updatedAt;
  }

  public List<OrderLine> lines() {
    return List.copyOf(lines);
  }
}
