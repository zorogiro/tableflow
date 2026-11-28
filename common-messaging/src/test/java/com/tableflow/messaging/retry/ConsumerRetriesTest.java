package com.tableflow.messaging.retry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.util.unit.DataSize;

class ConsumerRetriesTest {

  private static final ConsumedTopics ORDERS = ConsumedTopics.of("order.created");

  private final ConsumerRetries retries = retries(properties(3, 1_000, 5, 60_000));

  @Test
  void topics_aConsumedTopic_declaresItsRetryAndDeadLetterTopicsButNotItself() {
    var topics = retries(sized(3, 6, (short) 2)).topics(ORDERS);

    assertThat(topics)
        .extracting(NewTopic::name)
        .containsExactly(
            "order.created.billing.retry-0",
            "order.created.billing.retry-1",
            "order.created.billing.dlt");
    assertThat(topics)
        .allSatisfy(
            topic -> {
              assertThat(topic.numPartitions()).isEqualTo(6);
              assertThat(topic.replicationFactor()).isEqualTo((short) 2);
            });
  }

  /** A record waits there while the service is down, and a copy is larger than its original. */
  @Test
  void topics_retryAndDeadLetterTopics_keepRecordsLongAndAcceptLargeOnes() {
    var topics = retries.topics(ORDERS);

    assertThat(topics)
        .allSatisfy(
            topic ->
                assertThat(topic.configs())
                    .containsEntry("retention.ms", String.valueOf(Duration.ofDays(14).toMillis()))
                    .containsEntry("max.message.bytes", "4194304"));
  }

  /**
   * Spring decides the names it sends to; the declared ones must be the same, also when waits are
   * equal because they reached the longest allowed.
   */
  @ParameterizedTest(name = "{0} attempts, {1} ms times {2}, at most {3} ms")
  @CsvSource({
    "4, 2000, 5, 60000",
    "5, 2000, 5, 60000",
    "7, 2000, 5, 3000",
    "4, 2000, 5, 2001",
    "4, 500, 1.1, 60000",
    "2, 2000, 5, 60000"
  })
  void topics_anySettings_areTheOnesSpringSendsTo(
      int attempts, long initial, double multiplier, long max) {
    var configured = retries(properties(attempts, initial, multiplier, max));

    var usedBySpring =
        configured.policy(ORDERS).getDestinationTopicProperties().stream()
            .map(destination -> "order.created" + destination.suffix());

    assertThat(usedBySpring)
        .containsExactlyInAnyOrderElementsOf(
            Stream.concat(
                    Stream.of("order.created"),
                    configured.topics(ORDERS).stream().map(NewTopic::name))
                .toList());
  }

  @ParameterizedTest
  @CsvSource({
    "0.0, 60000, 1600",
    "0.5, 60000, 2000",
    "1.0, 60000, 2400",
    // Never reaching the longest delay.
    "1.0, 2100, 2099"
  })
  void firstDelay_anyRandomValue_staysWithinAFifthAndBelowTheLongest(
      double random, long max, long expected) {
    assertThat(retries(properties(4, 2_000, 5, max)).firstDelay(random))
        .isEqualTo(Duration.ofMillis(expected));
  }

  @ParameterizedTest
  @CsvSource({"0, 5, 1000", "2000, 5, 2000", "2000, 1, 60000"})
  void properties_delaysThatCannotGrow_stopStartup(long initial, double multiplier, long max) {
    assertThatThrownBy(() -> properties(4, initial, multiplier, max))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("delays");
  }

  @Test
  void consumedTopics_none_stopsStartup() {
    assertThatThrownBy(ConsumedTopics::of).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void properties_noRetryOrNoPartition_stopStartup() {
    assertThatThrownBy(() -> sized(1, 3, (short) 1))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("attempts");
    assertThatThrownBy(() -> sized(2, 0, (short) 1)).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> sized(2, 1, (short) 0)).isInstanceOf(IllegalStateException.class);
  }

  private static ConsumerRetries retries(ConsumerRetryProperties properties) {
    return new ConsumerRetries(mock(KafkaOperations.class), properties, "billing");
  }

  private static ConsumerRetryProperties properties(
      int attempts, long initial, double multiplier, long max) {
    return new ConsumerRetryProperties(
        attempts,
        Duration.ofMillis(initial),
        multiplier,
        Duration.ofMillis(max),
        3,
        (short) 1,
        Duration.ofDays(14),
        DataSize.ofMegabytes(4));
  }

  private static ConsumerRetryProperties sized(int attempts, int partitions, short replicas) {
    return new ConsumerRetryProperties(
        attempts,
        Duration.ofSeconds(1),
        2,
        Duration.ofSeconds(2),
        partitions,
        replicas,
        Duration.ofDays(14),
        DataSize.ofMegabytes(4));
  }
}
