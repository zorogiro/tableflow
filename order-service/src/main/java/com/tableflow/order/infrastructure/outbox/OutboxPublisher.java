package com.tableflow.order.infrastructure.outbox;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * The only code in the service that sends to Kafka, and deliberately visible to this package alone.
 */
@Component
class OutboxPublisher {

  static final String CORRELATION_ID_HEADER = "correlationId";
  static final String EVENT_ID_HEADER = "eventId";
  static final String EVENT_TYPE_HEADER = "eventType";
  static final String REQUEST_ID_HEADER = "requestId";

  private final KafkaTemplate<String, String> kafka;

  OutboxPublisher(KafkaTemplate<String, String> kafka) {
    this.kafka = kafka;
  }

  /**
   * Sends one event to the topic named after its type, keyed by its order. The future completes
   * when the broker has acknowledged it.
   */
  CompletableFuture<?> publish(OutboxRows.Pending event) {
    var record =
        new ProducerRecord<>(event.eventType(), event.aggregateId().toString(), event.payload());
    header(record, CORRELATION_ID_HEADER, event.aggregateId().toString());
    header(record, EVENT_ID_HEADER, event.eventId().toString());
    header(record, EVENT_TYPE_HEADER, event.eventType());
    if (event.requestId() != null) {
      header(record, REQUEST_ID_HEADER, event.requestId());
    }
    return kafka.send(record);
  }

  private static void header(ProducerRecord<String, String> record, String name, String value) {
    record.headers().add(name, value.getBytes(StandardCharsets.UTF_8));
  }
}
