package com.tableflow.messaging.retry;

import com.tableflow.messaging.consumer.NonRetryableEventException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.retrytopic.RetryTopicConfiguration;
import org.springframework.kafka.retrytopic.RetryTopicConfigurationBuilder;
import org.springframework.kafka.retrytopic.SameIntervalTopicReuseStrategy;

/**
 * The retry policy of every consumer (docs/events.md). A failed record moves to a retry topic of
 * its consumer, so the partition it came from keeps flowing, and after the last retry to that
 * consumer's dead-letter topic. A {@link NonRetryableEventException} goes there at once. Nothing
 * listens to the dead-letter topic.
 *
 * <p>Retried records lose their order within the partition: a consumer must cope with events out of
 * order.
 */
class ConsumerRetries {

  private static final double JITTER = 0.2;

  private final KafkaOperations<?, ?> kafka;
  private final ConsumerRetryProperties properties;
  private final String consumer;

  ConsumerRetries(
      KafkaOperations<?, ?> kafka, ConsumerRetryProperties properties, String consumer) {
    this.kafka = kafka;
    this.properties = properties;
    this.consumer = consumer;
  }

  /** What Spring applies to the listeners of the consumed topics. */
  RetryTopicConfiguration policy(ConsumedTopics consumed) {
    return RetryTopicConfigurationBuilder.newInstance()
        .includeTopics(consumed.names())
        .maxAttempts(properties.attempts())
        // Spring's own random back-off can wait several times longer than asked.
        .exponentialBackoff(
            firstDelay(ThreadLocalRandom.current().nextDouble()).toMillis(),
            properties.multiplier(),
            properties.maxDelay().toMillis())
        .retryTopicSuffix(retrySuffix())
        .dltSuffix(deadLetterSuffix())
        .suffixTopicsWithIndexValues()
        // One topic per retry even when two waits are equal, so that the names never change.
        .sameIntervalTopicReuseStrategy(SameIntervalTopicReuseStrategy.MULTIPLE_TOPICS)
        // Spring would declare the consumed topic too, with settings that are not its producer's.
        .doNotAutoCreateRetryTopics()
        .autoStartDltHandler(false)
        .notRetryOn(NonRetryableEventException.class)
        .traversingCauses()
        .create(kafka);
  }

  /** The topics the policy sends to, named as Spring names them. */
  List<NewTopic> topics(ConsumedTopics consumed) {
    var topics = new ArrayList<NewTopic>();
    for (String source : consumed.names()) {
      for (int retry = 0; retry < properties.attempts() - 1; retry++) {
        topics.add(topic(source + retrySuffix() + "-" + retry));
      }
      topics.add(topic(source + deadLetterSuffix()));
    }
    return topics;
  }

  /**
   * The wait before the first retry, from which the later ones grow: the initial delay moved by up
   * to a fifth either way, so that instances do not retry in step. Kept below the longest delay, as
   * Spring requires.
   *
   * @param random between 0 and 1
   */
  Duration firstDelay(double random) {
    long jittered =
        Math.round(properties.initialDelay().toMillis() * (1 - JITTER + 2 * JITTER * random));
    return Duration.ofMillis(Math.min(jittered, properties.maxDelay().toMillis() - 1));
  }

  private NewTopic topic(String name) {
    return TopicBuilder.name(name)
        .partitions(properties.partitions())
        .replicas(properties.replicas())
        .config(TopicConfig.RETENTION_MS_CONFIG, String.valueOf(properties.retention().toMillis()))
        .config(
            TopicConfig.MAX_MESSAGE_BYTES_CONFIG,
            String.valueOf(properties.maxRecordSize().toBytes()))
        .build();
  }

  private String retrySuffix() {
    return "." + consumer + ".retry";
  }

  private String deadLetterSuffix() {
    return "." + consumer + ".dlt";
  }
}
