package com.tableflow.messaging.retry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Creates the declared topics that are missing. Spring does this once, at startup; without
 * repeating it, a service started while Kafka was down would have no retry topics to send to.
 */
class TopicDeclarer {

  private static final Logger log = LoggerFactory.getLogger(TopicDeclarer.class);

  private final KafkaAdmin admin;
  private final boolean enabled;

  /**
   * @param enabled false where topics are managed elsewhere ({@code
   *     spring.kafka.admin.auto-create})
   */
  TopicDeclarer(KafkaAdmin admin, boolean enabled) {
    this.admin = admin;
    this.enabled = enabled;
  }

  @Scheduled(
      initialDelayString = "${tableflow.messaging.topic-check-interval:PT30S}",
      fixedDelayString = "${tableflow.messaging.topic-check-interval:PT30S}")
  void declareTopics() {
    if (!enabled) {
      return;
    }
    try {
      admin.initialize();
    } catch (RuntimeException e) {
      log.warn("Cannot check the topics: {}", e.toString());
    }
  }
}
