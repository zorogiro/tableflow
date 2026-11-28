package com.tableflow.messaging.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tableflow.messaging.kafka.KafkaPlumbingConfiguration;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * {@link Outbox} and its relay, for a service that publishes events. Import it, declare the
 * service's {@link PublishedTopics} and {@link PendingChanges} as beans, set {@code
 * tableflow.outbox.*}, and create the table {@code outbox_event} and its indexes in the service's
 * own migrations.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(OutboxProperties.class)
@Import(KafkaPlumbingConfiguration.class)
public class OutboxConfiguration {

  /** Kafka's own defaults, used when a property is not set. */
  private static final String DEFAULT_DELIVERY_TIMEOUT_MS = "120000";

  private static final String DEFAULT_MAX_BLOCK_MS = "60000";

  @Bean
  JdbcOutbox outbox(
      JdbcTemplate jdbc,
      ObjectMapper objectMapper,
      PendingChanges pendingChanges,
      PublishedTopics published) {
    return new JdbcOutbox(jdbc, objectMapper, pendingChanges, published);
  }

  @Bean
  OutboxRows outboxRows(JdbcTemplate jdbc) {
    return new OutboxRows(jdbc);
  }

  @Bean
  OutboxPublisher outboxPublisher(KafkaTemplate<String, String> kafka) {
    return new OutboxPublisher(kafka);
  }

  @Bean
  OutboxRelay outboxRelay(
      OutboxRows rows,
      OutboxPublisher publisher,
      OutboxProperties properties,
      ObjectProvider<Clock> clock,
      PlatformTransactionManager transactionManager) {
    return new OutboxRelay(
        rows, publisher, properties, clock.getIfAvailable(Clock::systemUTC), transactionManager);
  }

  @Bean
  @ConditionalOnProperty(
      name = "tableflow.outbox.relay-enabled",
      havingValue = "true",
      matchIfMissing = true)
  OutboxScheduler outboxScheduler(OutboxRelay relay, OutboxProperties properties) {
    return new OutboxScheduler(relay, properties);
  }

  @Bean
  OutboxCleanup outboxCleanup(
      OutboxRows rows, OutboxProperties properties, ObjectProvider<Clock> clock) {
    return new OutboxCleanup(rows, properties, clock.getIfAvailable(Clock::systemUTC));
  }

  /** Declared here by the producer: automatic topic creation is off. */
  @Bean
  KafkaAdmin.NewTopics outboxTopics(PublishedTopics published, OutboxProperties properties) {
    return new KafkaAdmin.NewTopics(
        published.names().stream()
            .map(name -> topic(name, properties.topics()))
            .toArray(NewTopic[]::new));
  }

  @Bean
  InitializingBean outboxTimeoutsAreConsistent(OutboxProperties outbox, KafkaProperties kafka) {
    return () ->
        outbox.requireCompatibleProducer(
            millis(kafka, ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, DEFAULT_DELIVERY_TIMEOUT_MS),
            millis(kafka, ProducerConfig.MAX_BLOCK_MS_CONFIG, DEFAULT_MAX_BLOCK_MS));
  }

  /**
   * The signals for alerting, as Kafka is not part of readiness: how many events wait, and for how
   * long the oldest has waited.
   */
  @Bean
  MeterBinder outboxLag(OutboxRows rows, ObjectProvider<Clock> clocks) {
    Clock clock = clocks.getIfAvailable(Clock::systemUTC);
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

  private static NewTopic topic(String name, OutboxProperties.Topics settings) {
    return TopicBuilder.name(name)
        .partitions(settings.partitions())
        .replicas(settings.replicas())
        .config(TopicConfig.RETENTION_MS_CONFIG, String.valueOf(settings.retention().toMillis()))
        .build();
  }

  private static Duration millis(KafkaProperties kafka, String name, String fallback) {
    return Duration.ofMillis(
        Long.parseLong(kafka.getProducer().getProperties().getOrDefault(name, fallback)));
  }
}
