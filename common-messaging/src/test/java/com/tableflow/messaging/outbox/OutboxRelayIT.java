package com.tableflow.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import com.tableflow.events.EventEnvelope;
import com.tableflow.testsupport.KafkaTestConfiguration;
import com.tableflow.testsupport.PostgresTestConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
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
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The scheduled relay against a real broker: what is published, and what never is. */
@SpringBootTest(
    properties = {
      "tableflow.outbox.relay-enabled=true",
      "spring.kafka.admin.auto-create=true",
      "spring.kafka.producer.properties.max.block.ms=2000",
      "spring.kafka.producer.properties.request.timeout.ms=3000",
      "spring.kafka.producer.properties.delivery.timeout.ms=5000"
    })
@Import({
  PostgresTestConfiguration.class,
  KafkaTestConfiguration.class,
  OutboxTestConfiguration.class
})
// Otherwise the cached context keeps relaying, and takes rows that later tests look at.
@DirtiesContext
class OutboxRelayIT {

  private static final Duration LIMIT = Duration.ofSeconds(30);

  @Autowired private Outbox outbox;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private KafkaConnectionDetails kafka;
  @Autowired private MeterRegistry meters;

  private final List<ConsumerRecord<String, String>> received = new ArrayList<>();
  private Consumer<String, String> consumer;

  @BeforeEach
  void subscribe() {
    // Rows an interrupted earlier run left behind would be counted as waiting.
    jdbc.update("delete from outbox_event where sent_at is null");
    consumer =
        new KafkaConsumer<>(
            Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                String.join(",", kafka.getProducerBootstrapServers()),
                // The broker is shared and reused: a new group per test.
                ConsumerConfig.GROUP_ID_CONFIG,
                "relay-it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new StringDeserializer());
    consumer.subscribe(List.of(OutboxTestConfiguration.TOPIC));
  }

  @AfterEach
  void closeTheConsumer() {
    consumer.close();
  }

  @Test
  void relay_committedEvent_isPublishedWithKeyAndHeaders() {
    var event = append("committed");

    var records = awaitRecordsOf(event);

    assertThat(records).singleElement();
    var record = records.getFirst();
    var row = rowOf(event);
    assertThat(record.key()).isEqualTo(event.correlationId().toString());
    assertThat(record.value()).isEqualTo(row.get("payload"));
    assertThat(JsonPath.<String>read(record.value(), "$.eventType"))
        .isEqualTo(OutboxTestConfiguration.TOPIC);
    assertThat(JsonPath.<Integer>read(record.value(), "$.payload.quantity")).isEqualTo(2);
    assertThat(header(record, "eventId")).isEqualTo(event.eventId().toString());
    assertThat(header(record, "eventType")).isEqualTo(OutboxTestConfiguration.TOPIC);
    assertThat(header(record, "correlationId")).isEqualTo(event.correlationId().toString());
    assertThat(header(record, "requestId")).isEqualTo("req-committed");
    await().atMost(LIMIT).until(() -> rowOf(event).get("sent_at") != null);
  }

  @Test
  void relay_rolledBackEvent_isNeverPublished() {
    var rolledBack = anEvent();
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              outbox.append(rolledBack, "req-rolled-back");
              status.setRollbackOnly();
            });
    // A later event proves the relay has run past the point where the first would have appeared.
    var later = append("after-rollback");

    awaitRecordsOf(later);

    assertThat(received)
        .extracting(ConsumerRecord::key)
        .doesNotContain(rolledBack.correlationId().toString());
  }

  /**
   * Events that can never be sent, written first and more than a batch of them, must not hold up
   * other events.
   */
  @Test
  void relay_unsendableBacklogLargerThanABatch_doesNotStopOtherTopics() {
    UUID restaurant = UUID.randomUUID();
    jdbc.update(
        """
        insert into outbox_event
            (id, restaurant_id, aggregate_id, event_type, event_version, payload, occurred_at)
        select gen_random_uuid(), ?, gen_random_uuid(), 'undeclared.topic', 1, '{}'::jsonb, now()
          from generate_series(1, 150)
        """,
        restaurant);
    try {
      awaitRecordsOf(append("after-poison"));

      await()
          .atMost(LIMIT)
          .until(
              () ->
                  jdbc.queryForObject(
                          "select max(attempts) from outbox_event where restaurant_id = ?",
                          Integer.class,
                          restaurant)
                      > 0);
    } finally {
      // Left behind, they would be counted as waiting by every later run. The relay may hold them
      // longer than the lock timeout, hence the repeats.
      await()
          .atMost(LIMIT)
          .ignoreExceptions()
          .untilAsserted(
              () -> jdbc.update("delete from outbox_event where restaurant_id = ?", restaurant));
    }
  }

  @Test
  void relay_publishedEvent_isNotSentAgain() {
    var first = append("once");
    awaitRecordsOf(first);
    await().atMost(LIMIT).until(() -> rowOf(first).get("sent_at") != null);

    // Further passes of the relay publish the next event, never the first one again.
    awaitRecordsOf(append("second"));
    awaitRecordsOf(append("third"));

    assertThat(received)
        .filteredOn(record -> record.key().equals(first.correlationId().toString()))
        .hasSize(1);
  }

  @Test
  void metrics_afterPublishing_reportNothingWaiting() {
    awaitRecordsOf(append("metrics"));

    await()
        .atMost(LIMIT)
        .untilAsserted(
            () -> {
              assertThat(meters.get("outbox.unsent.events").gauge().value()).isZero();
              assertThat(meters.get("outbox.oldest.unsent.age").gauge().value()).isZero();
            });
  }

  private EventEnvelope<OutboxTestConfiguration.Sample> append(String name) {
    var event = anEvent();
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(status -> outbox.append(event, "req-" + name));
    return event;
  }

  private static EventEnvelope<OutboxTestConfiguration.Sample> anEvent() {
    return new EventEnvelope<>(
        UUID.randomUUID(),
        OutboxTestConfiguration.TOPIC,
        1,
        Instant.now(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        new OutboxTestConfiguration.Sample("soup", 2));
  }

  private List<ConsumerRecord<String, String>> awaitRecordsOf(EventEnvelope<?> event) {
    String key = event.correlationId().toString();
    await()
        .atMost(LIMIT)
        .until(
            () -> {
              consumer.poll(Duration.ofMillis(200)).forEach(received::add);
              return received.stream().anyMatch(record -> record.key().equals(key));
            });
    return received.stream().filter(record -> record.key().equals(key)).toList();
  }

  private Map<String, Object> rowOf(EventEnvelope<?> event) {
    return jdbc.queryForMap(
        "select payload::text as payload, sent_at from outbox_event where id = ?", event.eventId());
  }

  private static String header(ConsumerRecord<String, String> record, String name) {
    return new String(record.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
  }
}
