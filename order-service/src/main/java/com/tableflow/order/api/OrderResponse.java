package com.tableflow.order.api;

import com.tableflow.order.application.OrderView;
import com.tableflow.order.domain.OrderStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

record OrderResponse(
    UUID id, OrderStatus status, PriceResponse total, List<Line> lines, Instant createdAt) {

  record Line(
      UUID menuItemId,
      String name,
      int quantity,
      PriceResponse unitPrice,
      PriceResponse subtotal) {}

  static OrderResponse of(OrderView order) {
    var lines =
        order.lines().stream()
            .map(
                line ->
                    new Line(
                        line.menuItemId(),
                        line.name(),
                        line.quantity(),
                        PriceResponse.of(line.unitPrice()),
                        PriceResponse.of(line.subtotal())))
            .toList();
    return new OrderResponse(
        order.id(), order.status(), PriceResponse.of(order.total()), lines, order.createdAt());
  }
}
