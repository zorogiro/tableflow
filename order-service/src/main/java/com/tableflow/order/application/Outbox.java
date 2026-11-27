package com.tableflow.order.application;

import com.tableflow.events.EventEnvelope;

/**
 * Where events go instead of Kafka: a table written in the caller's transaction, so an event exists
 * exactly when the change it reports was committed (ADR 0002).
 */
public interface Outbox {

  /**
   * @param requestId the HTTP request that caused the event, or null
   */
  void append(EventEnvelope<?> event, String requestId);
}
