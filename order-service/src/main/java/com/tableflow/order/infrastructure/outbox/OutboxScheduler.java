package com.tableflow.order.infrastructure.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the relay. Switched off in tests that drive it themselves. */
@Component
@ConditionalOnProperty(
    name = "tableflow.outbox.relay-enabled",
    havingValue = "true",
    matchIfMissing = true)
class OutboxScheduler {

  private static final Logger log = LoggerFactory.getLogger(OutboxScheduler.class);

  private final OutboxRelay relay;
  private final OutboxProperties properties;
  private final KafkaAdmin topics;
  private volatile boolean stopping;

  OutboxScheduler(OutboxRelay relay, OutboxProperties properties, KafkaAdmin topics) {
    this.relay = relay;
    this.properties = properties;
    this.topics = topics;
  }

  /**
   * Creates the declared topics that are missing. Spring does this once, at startup; without
   * repeating it, a service started while Kafka was down could never publish.
   */
  @Scheduled(
      initialDelayString = "${tableflow.outbox.topic-check-interval}",
      fixedDelayString = "${tableflow.outbox.topic-check-interval}")
  void declareTopics() {
    try {
      topics.initialize();
    } catch (RuntimeException e) {
      log.warn("Outbox: cannot check the topics: {}", OutboxRelay.rootCause(e).toString());
    }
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
