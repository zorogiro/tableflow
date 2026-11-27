package com.tableflow.order.application;

import com.tableflow.order.domain.Money;
import com.tableflow.order.domain.Order;
import com.tableflow.order.domain.OrderStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** An order as read inside a transaction, safe to use outside it. */
public record OrderView(
    UUID id, OrderStatus status, Money total, List<Line> lines, Instant createdAt) {

  public record Line(UUID menuItemId, String name, int quantity, Money unitPrice, Money subtotal) {}

  static OrderView current(Order order) {
    return of(order, order.status());
  }

  /**
   * The order as it was when created. Everything else in it never changes, so the first response to
   * an idempotent request can be rebuilt exactly.
   */
  static OrderView asCreated(Order order) {
    return of(order, OrderStatus.AWAITING_PAYMENT);
  }

  private static OrderView of(Order order, OrderStatus status) {
    var lines =
        order.lines().stream()
            .map(
                line ->
                    new Line(
                        line.menuItemId(),
                        line.itemName(),
                        line.quantity(),
                        line.unitPrice(),
                        line.subtotal()))
            .toList();
    return new OrderView(order.id(), status, order.total(), lines, order.createdAt());
  }
}
