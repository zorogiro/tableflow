package com.tableflow.payment.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import com.tableflow.events.EventEnvelope;
import com.tableflow.events.OrderEvent;
import com.tableflow.events.PaymentCompleted;
import com.tableflow.events.PaymentFailed;
import com.tableflow.messaging.outbox.Outbox;
import com.tableflow.testsupport.KafkaTestConfiguration;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.kafka.KafkaConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The payment events on this service's own schema: published after the commit, and only then. */
@SpringBootTest(
    properties = {"tableflow.outbox.relay-enabled=true", "spring.kafka.admin.auto-create=true"})
@Import({PostgresTestConfiguration.class, KafkaTestConfiguration.class})
// Otherwise the cached context keeps relaying, and takes rows that later tests look at.
@DirtiesContext
class PaymentOutboxIT {

  private static final Duration LIMIT = Duration.ofSeconds(30);

  @Autowired private Outbox outbox;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private KafkaConnectionDetails kafka;
  @Autowired private ApplicationContext context;

  private final List<ConsumerRecord<String, String>> received = new ArrayList<>();
  private Consumer<String, String> consumer;

  @BeforeEach
  void subscribe() {
    consumer =
        new KafkaConsumer<>(
            Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                String.join(",", kafka.getProducerBootstrapServers()),
                // The broker is shared and reused: a new group per test.
                ConsumerConfig.GROUP_ID_CONFIG,
                "payment-outbox-it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new StringDeserializer());
    consumer.subscribe(List.of(PaymentCompleted.TYPE, PaymentFailed.TYPE));
  }

  @AfterEach
  void closeTheConsumer() {
    consumer.close();
  }

  @Test
  void append_paymentCompleted_publishesItKeyedByTheOrderWithItsDocumentedFields() {
    UUID order = UUID.randomUUID();
    UUID payment = UUID.randomUUID();

    append(PaymentCompleted.TYPE, new PaymentCompleted(order, payment, 2450, "EUR"));

    var record = awaitRecordOf(order);
    assertThat(record.topic()).isEqualTo("payment.completed");
    assertThat(JsonPath.<Map<String, Object>>read(record.value(), "$.payload"))
        .containsOnlyKeys("orderId", "paymentId", "totalMinorUnits", "currency")
        .containsEntry("orderId", order.toString())
        .containsEntry("paymentId", payment.toString())
        .containsEntry("totalMinorUnits", 2450)
        .containsEntry("currency", "EUR");
    assertThat(new String(record.headers().lastHeader("requestId").value(), StandardCharsets.UTF_8))
        .isEqualTo("req-outbox");
    await()
        .atMost(LIMIT)
        .until(
            () ->
                jdbc.queryForObject(
                    "select sent_at is not null from outbox_event where aggregate_id = ?",
                    Boolean.class,
                    order));
  }

  @Test
  void append_paymentFailed_publishesItsDocumentedFields() {
    UUID order = UUID.randomUUID();

    append(
        PaymentFailed.TYPE,
        new PaymentFailed(order, UUID.randomUUID(), PaymentFailed.CANCELLED_AT_PROVIDER));

    var record = awaitRecordOf(order);
    assertThat(record.topic()).isEqualTo("payment.failed");
    assertThat(JsonPath.<Map<String, Object>>read(record.value(), "$.payload"))
        .containsOnlyKeys("orderId", "paymentId", "reason")
        .containsEntry("reason", "CANCELLED_AT_PROVIDER");
  }

  @Test
  void append_rolledBack_publishesNothing() {
    UUID rolledBack = UUID.randomUUID();
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              append(
                  PaymentCompleted.TYPE,
                  new PaymentCompleted(rolledBack, UUID.randomUUID(), 900, "EUR"));
              status.setRollbackOnly();
            });
    // A later event proves the relay has run past the point where the first would have appeared.
    UUID later = UUID.randomUUID();
    append(PaymentCompleted.TYPE, new PaymentCompleted(later, UUID.randomUUID(), 900, "EUR"));

    awaitRecordOf(later);

    assertThat(received).extracting(ConsumerRecord::key).doesNotContain(rolledBack.toString());
    assertThat(
            jdbc.queryForObject(
                "select count(*) from outbox_event where aggregate_id = ?", Long.class, rolledBack))
        .isZero();
  }

  /** This service both consumes and publishes: still one listener, and a silent one. */
  @Test
  void application_hasOneSilentProducerListener() {
    assertThat(context.getBeansOfType(ProducerListener.class).values())
        .singleElement()
        .isNotInstanceOf(LoggingProducerListener.class);
  }

  private void append(String type, OrderEvent payload) {
    var event =
        new EventEnvelope<>(
            UUID.randomUUID(),
            type,
            1,
            Instant.now(),
            UUID.randomUUID(),
            payload.orderId(),
            payload);
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(status -> outbox.append(event, "req-outbox"));
  }

  private ConsumerRecord<String, String> awaitRecordOf(UUID order) {
    String key = order.toString();
    await()
        .atMost(LIMIT)
        .until(
            () -> {
              consumer.poll(Duration.ofMillis(200)).forEach(received::add);
              return received.stream().anyMatch(record -> record.key().equals(key));
            });
    return received.stream().filter(record -> record.key().equals(key)).findFirst().orElseThrow();
  }
}
