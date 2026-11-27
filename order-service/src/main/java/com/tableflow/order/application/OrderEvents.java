package com.tableflow.order.application;

import com.tableflow.events.EventEnvelope;
import com.tableflow.events.OrderCreated;
import com.tableflow.order.domain.Order;
import java.util.UUID;

/** Translates the domain into the event contract of the other services. */
final class OrderEvents {

  private OrderEvents() {}

  static EventEnvelope<OrderCreated> created(Order order, String tableLabel) {
    var lines =
        order.lines().stream()
            .map(
                line ->
                    new OrderCreated.Line(
                        line.lineNumber(),
                        line.menuItemId(),
                        line.itemName(),
                        line.unitPrice().minorUnits(),
                        line.quantity(),
                        line.station().name()))
            .toList();
    var payload =
        new OrderCreated(
            order.id(),
            order.tableId(),
            tableLabel,
            order.sessionId(),
            order.total().minorUnits(),
            order.total().currency().getCurrencyCode(),
            lines);
    return new EventEnvelope<>(
        UUID.randomUUID(),
        OrderCreated.TYPE,
        OrderCreated.VERSION,
        order.createdAt(),
        order.restaurantId(),
        order.id(),
        payload);
  }
}
