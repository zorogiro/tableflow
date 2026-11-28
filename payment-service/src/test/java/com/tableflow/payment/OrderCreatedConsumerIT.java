package com.tableflow.payment;

import static com.tableflow.payment.OrderCreatedEvents.anOrderCreated;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tableflow.events.EventEnvelope;
import com.tableflow.events.OrderCreated;
import com.tableflow.payment.application.OrderToPay;
import com.tableflow.payment.application.PaymentOpening;
import com.tableflow.payment.application.PaymentRepository;
import com.tableflow.payment.domain.Money;
import com.tableflow.payment.domain.Payment;
import com.tableflow.payment.domain.PaymentStatus;
import com.tableflow.testsupport.KafkaTestConfiguration;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.kafka.KafkaConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** {@code order.created} from a real broker to the payment table. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
    properties = {
      "spring.kafka.admin.auto-create=true",
      "spring.kafka.listener.auto-startup=true",
      // The broker is shared and reused: this run reads only what it writes.
      "spring.kafka.consumer.auto-offset-reset=latest",
      "tableflow.messaging.retry.initial-delay=200ms",
      "tableflow.messaging.retry.multiplier=2",
      "tableflow.messaging.retry.max-delay=1s"
    })
@Import({
  PostgresTestConfiguration.class,
  KafkaTestConfiguration.class,
  OrderCreatedConsumerIT.ProducersTopic.class
})
class OrderCreatedConsumerIT {

  private static final String TOPIC = "order.created";
  private static final String DEAD_LETTERS = TOPIC + ".payment-service.dlt";
  private static final Duration LIMIT = Duration.ofSeconds(30);

  @Autowired private KafkaTemplate<String, String> kafka;
  @Autowired private KafkaListenerEndpointRegistry listeners;
  @Autowired private KafkaConnectionDetails connection;
  @Autowired private ObjectMapper json;
  @Autowired private PaymentRepository payments;
  @Autowired private JdbcTemplate jdbc;
  @MockitoSpyBean private PaymentOpening opening;

  /** order-service declares the topic; here the test stands in for it. */
  @TestConfiguration(proxyBeanMethods = false)
  static class ProducersTopic {

    @Bean
    org.apache.kafka.clients.admin.NewTopic orderCreatedTopic() {
      return TopicBuilder.name(TOPIC).partitions(3).replicas(1).build();
    }
  }

  @DynamicPropertySource
  static void useANewConsumerGroup(DynamicPropertyRegistry registry) {
    String group = "payment-it-" + UUID.randomUUID();
    registry.add("spring.kafka.consumer.group-id", () -> group);
  }

  @BeforeEach
  void awaitEveryListener() {
    listeners.getListenerContainers().stream()
        .filter(container -> container.isRunning())
        .forEach(container -> ContainerTestUtils.waitForAssignment(container, 3));
  }

  @Test
  void orderCreated_newOrder_opensAPendingPayment() {
    var event = anOrderCreated().withTotal(2450).build();

    publish(event);

    var payment = awaitPaymentOf(event);
    assertThat(payment.status()).isEqualTo(PaymentStatus.PENDING);
    assertThat(payment.total()).isEqualTo(Money.of(2450, "EUR"));
    assertThat(payment.tableId()).isEqualTo(event.payload().tableId());
    assertThat(payment.sessionId()).isEqualTo(event.payload().sessionId());
    assertThat(processedTimes(event.eventId())).isEqualTo(1);
  }

  @Test
  void orderCreated_sameEventTwice_changesNothingTheSecondTime() {
    var event = anOrderCreated().build();

    publish(event);
    publish(event);

    verify(opening, timeout(LIMIT.toMillis()).times(2)).open(forEvent(event.eventId()));
    awaitPaymentOf(event);
    assertThat(paymentsOf(event.correlationId())).isEqualTo(1);
    assertThat(processedTimes(event.eventId())).isEqualTo(1);
  }

  @Test
  void orderCreated_sameOrderUnderANewEventId_opensNoSecondPayment() {
    var order = anOrderCreated();
    var first = order.build();
    var second = order.again().build();

    publish(first);
    publish(second);

    await().atMost(LIMIT).until(() -> processedTimes(second.eventId()) == 1);
    assertThat(paymentsOf(first.correlationId())).isEqualTo(1);
  }

  /** A second announcement with another amount is never applied, and kept for a person. */
  @Test
  void orderCreated_contradictingAnEarlierOne_isDeadLetteredAndChangesNothing() {
    var order = anOrderCreated().withTotal(1000);
    var first = order.build();
    var contradiction = order.again().withTotal(1).build();

    publish(first);
    publish(contradiction);

    awaitDeadLetter(write(contradiction));
    // At once: no retry could settle which announcement is right.
    verify(opening, times(1)).open(forEvent(contradiction.eventId()));
    assertThat(awaitPaymentOf(first).total()).isEqualTo(Money.of(1000, "EUR"));
    assertThat(processedTimes(contradiction.eventId())).isZero();
  }

  @Test
  void orderCreated_unreadable_isDeadLetteredAndThePartitionKeepsFlowing(CapturedOutput output) {
    var next = anOrderCreated().build();
    String key = next.correlationId().toString();
    String poison = "not an event " + UUID.randomUUID();

    kafka.send(TOPIC, key, poison).join();
    publish(next);

    awaitDeadLetter(poison);
    awaitPaymentOf(next);
    assertThat(output).doesNotContain(poison);
  }

  /** Near the largest record a topic takes, and growing when its bytes are not text. */
  @Test
  void orderCreated_unreadableAndVeryLarge_isStillDeadLettered() {
    var next = anOrderCreated().build();
    String key = next.correlationId().toString();
    String huge = UUID.randomUUID() + "x".repeat(1_000_000);

    kafka.send(TOPIC, key, huge).join();
    publish(next);

    awaitDeadLetter(huge);
    awaitPaymentOf(next);
  }

  @Test
  void orderCreated_unknownCurrency_isDeadLettered() {
    var event = anOrderCreated().withCurrency("ZZZ").build();

    publish(event);

    awaitDeadLetter(write(event));
    assertThat(paymentsOf(event.correlationId())).isZero();
  }

  @Test
  void orderCreated_failingOnce_isRetriedAndApplied() {
    var event = anOrderCreated().build();
    doThrow(new TransientDataAccessResourceException("database away"))
        .doCallRealMethod()
        .when(opening)
        .open(forEvent(event.eventId()));

    publish(event);

    awaitPaymentOf(event);
    verify(opening, timeout(LIMIT.toMillis()).times(2)).open(forEvent(event.eventId()));
    assertThat(processedTimes(event.eventId())).isEqualTo(1);
  }

  private void publish(EventEnvelope<OrderCreated> event) {
    kafka.send(new ProducerRecord<>(TOPIC, event.correlationId().toString(), write(event))).join();
  }

  private String write(EventEnvelope<OrderCreated> event) {
    try {
      return json.writeValueAsString(event);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  private static OrderToPay forEvent(UUID eventId) {
    return argThat(order -> order != null && order.eventId().equals(eventId));
  }

  private Payment awaitPaymentOf(EventEnvelope<OrderCreated> event) {
    await()
        .atMost(LIMIT)
        .until(() -> payments.findByOrder(event.restaurantId(), event.correlationId()).isPresent());
    return payments.findByOrder(event.restaurantId(), event.correlationId()).orElseThrow();
  }

  private long paymentsOf(UUID orderId) {
    return jdbc.queryForObject(
        "select count(*) from payment where order_id = ?", Long.class, orderId);
  }

  private long processedTimes(UUID eventId) {
    return jdbc.queryForObject(
        "select count(*) from processed_event where event_id = ?", Long.class, eventId);
  }

  private void awaitDeadLetter(String value) {
    try (var consumer =
        new KafkaConsumer<>(
            Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                String.join(",", connection.getConsumerBootstrapServers()),
                ConsumerConfig.GROUP_ID_CONFIG,
                "dead-letters-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new StringDeserializer())) {
      consumer.subscribe(List.of(DEAD_LETTERS));
      var found = new ArrayList<ConsumerRecord<String, String>>();
      await()
          .atMost(LIMIT)
          .until(
              () -> {
                consumer
                    .poll(Duration.ofMillis(200))
                    .forEach(
                        record -> {
                          if (record.value().equals(value)) {
                            found.add(record);
                          }
                        });
                return !found.isEmpty();
              });
    }
  }
}
