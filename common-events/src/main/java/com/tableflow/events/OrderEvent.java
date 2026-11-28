package com.tableflow.events;

import java.util.UUID;

/**
 * The payload of an event about an order. Its order ID is the event's {@code correlationId} and the
 * Kafka key.
 */
public interface OrderEvent {

  UUID orderId();
}
