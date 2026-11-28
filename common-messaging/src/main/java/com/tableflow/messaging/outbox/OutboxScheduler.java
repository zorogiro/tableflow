package com.tableflow.messaging.outbox;

import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

/** Runs the relay. Switched off in tests that drive it themselves. */
class OutboxScheduler {

  private final OutboxRelay relay;
  private final OutboxProperties properties;
  private volatile boolean stopping;

  OutboxScheduler(OutboxRelay relay, OutboxProperties properties) {
    this.relay = relay;
    this.properties = properties;
  }

  /** Drains while batches come back full, then waits for the next poll. */
  @Scheduled(fixedDelayString = "${tableflow.outbox.poll-interval}")
  void publishPending() {
    int sent;
    do {
      sent = relay.publishBatch();
    } while (sent >= properties.batchSize()
        && !stopping
        && !Thread.currentThread().isInterrupted());
  }

  /** Ends a long drain, so that shutting down does not wait for a whole backlog. */
  @EventListener(ContextClosedEvent.class)
  void stop() {
    stopping = true;
  }
}
