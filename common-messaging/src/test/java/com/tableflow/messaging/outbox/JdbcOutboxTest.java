package com.tableflow.messaging.outbox;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

import com.tableflow.events.EventEnvelope;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class JdbcOutboxTest {

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final PendingChanges pendingChanges = mock(PendingChanges.class);

  /** The change takes its row lock first, so the positions follow the order of transactions. */
  @Test
  void append_anEvent_writesPendingChangesBeforeTheRow() {
    var outbox =
        new JdbcOutbox(
            jdbc,
            new OutboxTestConfiguration().objectMapper(),
            pendingChanges,
            new OutboxTestConfiguration().publishedTopics());
    var event =
        new EventEnvelope<>(
            UUID.randomUUID(),
            OutboxTestConfiguration.TOPIC,
            1,
            Instant.EPOCH,
            UUID.randomUUID(),
            UUID.randomUUID(),
            new OutboxTestConfiguration.Sample("soup", 2));

    outbox.append(event, "req");

    var order = inOrder(pendingChanges, jdbc);
    order.verify(pendingChanges).flush();
    order.verify(jdbc).update(anyString(), any(Object[].class));
  }
}
