package com.tableflow.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.tableflow.events.EventEnvelope;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** What is written to the table, and when it counts. */
@SpringBootTest(
    properties = {
      "spring.kafka.admin.auto-create=false",
      "spring.kafka.producer.properties.max.block.ms=2000",
      "spring.kafka.producer.properties.request.timeout.ms=3000",
      "spring.kafka.producer.properties.delivery.timeout.ms=5000"
    })
@Import({PostgresTestConfiguration.class, OutboxTestConfiguration.class})
class JdbcOutboxIT {

  @Autowired private Outbox outbox;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  void append_inATransaction_storesTheEnvelopeAndItsFacts() {
    var event = anEvent();

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(status -> outbox.append(event, "req-1"));

    var row =
        jdbc.queryForMap(
            "select *, payload::text as body from outbox_event where id = ?", event.eventId());
    assertThat(row)
        .containsEntry("restaurant_id", event.restaurantId())
        .containsEntry("aggregate_id", event.correlationId())
        .containsEntry("event_type", OutboxTestConfiguration.TOPIC)
        .containsEntry("event_version", 1)
        .containsEntry("request_id", "req-1")
        .containsEntry("occurred_at", Timestamp.from(event.occurredAt()))
        .containsEntry("sent_at", null)
        .containsEntry("attempts", 0);
    String body = (String) row.get("body");
    assertThat(JsonPath.<String>read(body, "$.occurredAt"))
        .isEqualTo(event.occurredAt().toString());
    assertThat(JsonPath.<Integer>read(body, "$.payload.quantity")).isEqualTo(2);
  }

  @Test
  void append_rolledBack_leavesNothing() {
    var event = anEvent();

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              outbox.append(event, null);
              status.setRollbackOnly();
            });

    assertThat(rowsOf(event.eventId())).isZero();
  }

  @Test
  void append_withoutATransaction_isRefused() {
    var event = anEvent();

    assertThatThrownBy(() -> outbox.append(event, null))
        .isInstanceOf(IllegalTransactionStateException.class);
    assertThat(rowsOf(event.eventId())).isZero();
  }

  /** Its topic would never be declared: the row would wait forever, holding back its order. */
  @Test
  void append_aTypeTheServiceDoesNotPublish_isRefused() {
    var event =
        new EventEnvelope<>(
            UUID.randomUUID(),
            "outbox.never-declared",
            1,
            Instant.now(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            new OutboxTestConfiguration.Sample("soup", 2));
    var transaction = new TransactionTemplate(transactionManager);

    assertThatThrownBy(() -> transaction.executeWithoutResult(status -> outbox.append(event, null)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("outbox.never-declared");
    assertThat(rowsOf(event.eventId())).isZero();
  }

  private long rowsOf(UUID eventId) {
    return jdbc.queryForObject(
        "select count(*) from outbox_event where id = ?", Long.class, eventId);
  }

  private static EventEnvelope<OutboxTestConfiguration.Sample> anEvent() {
    return new EventEnvelope<>(
        UUID.randomUUID(),
        OutboxTestConfiguration.TOPIC,
        1,
        Instant.now().truncatedTo(ChronoUnit.MICROS),
        UUID.randomUUID(),
        UUID.randomUUID(),
        new OutboxTestConfiguration.Sample("soup", 2));
  }
}
