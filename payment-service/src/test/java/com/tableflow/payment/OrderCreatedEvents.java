package com.tableflow.payment;

import com.tableflow.events.EventEnvelope;
import com.tableflow.events.OrderCreated;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Builds {@code order.created} events as order-service writes them. */
final class OrderCreatedEvents {

  private UUID eventId = UUID.randomUUID();
  private UUID restaurantId = UUID.randomUUID();
  private UUID orderId = UUID.randomUUID();
  private UUID tableId = UUID.randomUUID();
  private UUID sessionId = UUID.randomUUID();
  private long totalMinorUnits = 1300;
  private String currency = "EUR";

  private OrderCreatedEvents() {}

  static OrderCreatedEvents anOrderCreated() {
    return new OrderCreatedEvents();
  }

  /** The same order announced again, as an independent builder. */
  OrderCreatedEvents again() {
    var copy = new OrderCreatedEvents();
    copy.restaurantId = restaurantId;
    copy.orderId = orderId;
    copy.tableId = tableId;
    copy.sessionId = sessionId;
    copy.totalMinorUnits = totalMinorUnits;
    copy.currency = currency;
    return copy;
  }

  OrderCreatedEvents withTotal(long minorUnits) {
    totalMinorUnits = minorUnits;
    return this;
  }

  OrderCreatedEvents withCurrency(String code) {
    currency = code;
    return this;
  }

  EventEnvelope<OrderCreated> build() {
    var line = new OrderCreated.Line(1, UUID.randomUUID(), "Soup", totalMinorUnits, 1, "KITCHEN");
    return new EventEnvelope<>(
        eventId,
        OrderCreated.TYPE,
        OrderCreated.VERSION,
        Instant.parse("2026-11-28T12:00:00Z"),
        restaurantId,
        orderId,
        new OrderCreated(
            orderId, tableId, "7", sessionId, totalMinorUnits, currency, List.of(line)));
  }
}
