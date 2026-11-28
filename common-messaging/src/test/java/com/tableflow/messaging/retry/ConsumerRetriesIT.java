package com.tableflow.messaging.retry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.tableflow.messaging.MessagingTestApplication;
import com.tableflow.messaging.consumer.UnreadableEventException;
import com.tableflow.testsupport.KafkaTestConfiguration;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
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
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The retry policy against a real broker, with a listener that fails on demand. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
    classes = MessagingTestApplication.class,
    properties = {
      "spring.kafka.consumer.auto-offset-reset=latest",
      "spring.kafka.listener.ack-mode=manual_immediate",
      "tableflow.messaging.retry.initial-delay=200ms",
      "tableflow.messaging.retry.multiplier=2",
      "tableflow.messaging.retry.max-delay=1s",
      "tableflow.messaging.retry.partitions=1"
    })
@Import({
  PostgresTestConfiguration.class,
  KafkaTestConfiguration.class,
  ConsumerRetryConfiguration.class,
  ConsumerRetriesIT.FailingConsumer.class
})
class ConsumerRetriesIT {

  private static final String TOPIC = "messaging-it";
  private static final String DEAD_LETTERS = TOPIC + ".common-messaging.dlt";
  private static final Duration LIMIT = Duration.ofSeconds(30);

  @Autowired private KafkaTemplate<String, String> kafka;
  @Autowired private KafkaListenerEndpointRegistry listeners;
  @Autowired private KafkaConnectionDetails connection;
  @Autowired private FailingListener listener;

  @DynamicPropertySource
  static void useANewConsumerGroup(DynamicPropertyRegistry registry) {
    String group = "messaging-it-" + UUID.randomUUID();
    // The broker is shared and reused: a new group starts at the end of each topic.
    registry.add("spring.kafka.consumer.group-id", () -> group);
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class FailingConsumer {

    @Bean
    NewTopic testedTopic() {
      return TopicBuilder.name(TOPIC).partitions(1).replicas(1).build();
    }

    @Bean
    ConsumedTopics consumedTopics() {
      return ConsumedTopics.of(TOPIC);
    }

    @Bean
    FailingListener failingListener() {
      return new FailingListener();
    }
  }

  /** Fails according to the start of the value. */
  static class FailingListener {

    private final Map<String, Integer> deliveries = new ConcurrentHashMap<>();
    private final Set<String> processed = ConcurrentHashMap.newKeySet();

    @KafkaListener(topics = TOPIC)
    void on(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
      String value = record.value();
      int delivery = deliveries.merge(value, 1, Integer::sum);
      if (value.startsWith("unreadable")) {
        throw new UnreadableEventException("Nothing can read this");
      }
      if (value.startsWith("broken") || (value.startsWith("flaky") && delivery <= 2)) {
        throw new IllegalStateException("Not now");
      }
      processed.add(value);
      acknowledgment.acknowledge();
    }
  }

  @BeforeEach
  void awaitEveryListener() {
    listeners.getListenerContainers().stream()
        .filter(container -> container.isRunning())
        .forEach(container -> ContainerTestUtils.waitForAssignment(container, 1));
  }

  @Test
  void listener_failingTwice_succeedsOnTheSecondRetry() {
    String value = send("flaky");

    await().atMost(LIMIT).until(() -> listener.processed.contains(value));
    assertThat(listener.deliveries).containsEntry(value, 3);
  }

  @Test
  void listener_alwaysFailing_deadLettersAfterThreeRetries() {
    String value = send("broken");

    var dead = awaitDeadLetter(value);

    assertThat(listener.deliveries).containsEntry(value, 4);
    assertThat(dead.key()).isEqualTo("key");
  }

  @Test
  void listener_errorThatCannotPass_deadLettersAtOnceWithoutLoggingTheValue(CapturedOutput output) {
    String value = send("unreadable");

    awaitDeadLetter(value);

    assertThat(listener.deliveries).containsEntry(value, 1);
    assertThat(output).doesNotContain(value);
  }

  @Test
  void listener_afterARecordThatFails_goesOnWithThePartition() {
    String failing = send("broken");
    String following = send("fine");

    await().atMost(LIMIT).until(() -> listener.processed.contains(following));

    // It did not wait for the failing record to use up its retries.
    assertThat(listener.deliveries.getOrDefault(failing, 0)).isLessThan(4);
    awaitDeadLetter(failing);
  }

  /** What the library declares must be what Spring sends to and listens on. */
  @Test
  void topics_declaredByTheLibrary_areTheOnesTheListenersUse() {
    var listenedTo =
        listeners.getListenerContainers().stream()
            .flatMap(container -> Arrays.stream(container.getContainerProperties().getTopics()))
            .toList();

    assertThat(listenedTo)
        .containsExactlyInAnyOrder(
            TOPIC,
            TOPIC + ".common-messaging.retry-0",
            TOPIC + ".common-messaging.retry-1",
            TOPIC + ".common-messaging.retry-2",
            DEAD_LETTERS);
  }

  @Test
  void topics_aConsumerWithRetries_areNamedAfterIt() throws Exception {
    try (var admin =
        AdminClient.create(
            Map.<String, Object>of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,
                String.join(",", connection.getAdminBootstrapServers())))) {
      assertThat(admin.listTopics().names().get())
          .contains(
              TOPIC + ".common-messaging.retry-0",
              TOPIC + ".common-messaging.retry-1",
              TOPIC + ".common-messaging.retry-2",
              DEAD_LETTERS)
          .doesNotContain(TOPIC + ".common-messaging.retry-3");
    }
  }

  private String send(String behaviour) {
    String value = behaviour + ":" + UUID.randomUUID();
    kafka.send(TOPIC, "key", value).join();
    return value;
  }

  private ConsumerRecord<String, String> awaitDeadLetter(String value) {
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
      return found.getFirst();
    }
  }
}
