package com.tableflow.order.infrastructure.outbox;

import com.tableflow.events.OrderCreated;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.scheduling.annotation.EnableScheduling;

/** The outbox relay: its topics, its schedule and what to alert on. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(OutboxProperties.class)
class OutboxConfiguration {

  /** Kafka's own defaults, used when a property is not set. */
  private static final String DEFAULT_DELIVERY_TIMEOUT_MS = "120000";

  private static final String DEFAULT_MAX_BLOCK_MS = "60000";

  /** Declared here by the producer: automatic topic creation is off. */
  @Bean
  NewTopic orderCreatedTopic(OutboxProperties properties) {
    return TopicBuilder.name(OrderCreated.TYPE)
        .partitions(properties.topics().partitions())
        .replicas(properties.topics().replicas())
        .config(
            TopicConfig.RETENTION_MS_CONFIG,
            String.valueOf(properties.topics().retention().toMillis()))
        .build();
  }

  /**
   * Silent on purpose. The default listener logs the whole event for each failed send; the relay
   * reports failures itself, once per pass and without content.
   */
  @Bean
  ProducerListener<Object, Object> producerListener() {
    return new ProducerListener<>() {};
  }

  @Bean
  InitializingBean outboxTimeoutsAreConsistent(OutboxProperties outbox, KafkaProperties kafka) {
    return () ->
        outbox.requireCompatibleProducer(
            millis(kafka, ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, DEFAULT_DELIVERY_TIMEOUT_MS),
            millis(kafka, ProducerConfig.MAX_BLOCK_MS_CONFIG, DEFAULT_MAX_BLOCK_MS));
  }

  private static Duration millis(KafkaProperties kafka, String name, String fallback) {
    return Duration.ofMillis(
        Long.parseLong(kafka.getProducer().getProperties().getOrDefault(name, fallback)));
  }

  /**
   * The signals for alerting, as Kafka is not part of readiness: how many events wait, and for how
   * long the oldest has waited.
   */
  @Bean
  MeterBinder outboxLag(OutboxRows rows, Clock clock) {
    return registry -> {
      Gauge.builder("outbox.unsent.events", rows, OutboxRows::countUnsent)
          .description("Events waiting to be published")
          .register(registry);
      Gauge.builder(
              "outbox.oldest.unsent.age",
              rows,
              source ->
                  source
                      .oldestUnsent()
                      .map(since -> Duration.between(since, clock.instant()).toMillis() / 1000.0)
                      .orElse(0.0))
          .description("How long the oldest unpublished event has waited")
          .baseUnit("seconds")
          .register(registry);
    };
  }
}
