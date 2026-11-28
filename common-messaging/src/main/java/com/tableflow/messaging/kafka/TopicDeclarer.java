package com.tableflow.messaging.kafka;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Creates the declared topics that are missing. Spring does this once, at startup; without
 * repeating it, a service started while Kafka was down would have no topics to send to.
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
      // As text: a trailing exception would be logged with its whole stack trace.
      String cause = NestedExceptionUtils.getMostSpecificCause(e).toString();
      log.warn("Cannot check the topics: {}", cause);
    }
  }
}
