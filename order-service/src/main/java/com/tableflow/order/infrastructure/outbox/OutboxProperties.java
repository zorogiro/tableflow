package com.tableflow.order.infrastructure.outbox;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of the outbox relay and its clean-up.
 *
 * @param batchSize rows published per pass
 * @param sendTimeout time budget of a pass for sending and awaiting acknowledgements; longer than
 *     the producer's longest block plus its delivery timeout, so that an event sent after one slow
 *     send is normally not still in flight, and sent again, when the budget ends
 * @param retention how long published rows and idempotency records are kept
 * @param topics settings of the topics this service declares
 */
@Validated
@ConfigurationProperties("tableflow.outbox")
public record OutboxProperties(
    @Min(1) @Max(1000) int batchSize,
    @NotNull Duration sendTimeout,
    @NotNull Duration retention,
    @NotNull Topics topics) {

  /** A pass holds a database connection and row locks for at least this long at worst. */
  static final Duration LONGEST_SEND_TIMEOUT = Duration.ofSeconds(30);

  static final Duration SHORTEST_SEND_TIMEOUT = Duration.ofMillis(100);

  /** Idempotency records must outlive the longest session token. */
  static final Duration SHORTEST_RETENTION = Duration.ofDays(1);

  public OutboxProperties {
    if (sendTimeout != null
        && (sendTimeout.compareTo(SHORTEST_SEND_TIMEOUT) < 0
            || sendTimeout.compareTo(LONGEST_SEND_TIMEOUT) > 0)) {
      throw new IllegalStateException(
          "The outbox send timeout must be between %s and %s"
              .formatted(SHORTEST_SEND_TIMEOUT, LONGEST_SEND_TIMEOUT));
    }
    if (retention != null && retention.compareTo(SHORTEST_RETENTION) < 0) {
      throw new IllegalStateException("The outbox retention must be at least one day");
    }
  }

  /** Rejects producer timeouts that the relay's own limits cannot cover. */
  void requireCompatibleProducer(Duration deliveryTimeout, Duration maxBlock) {
    if (sendTimeout.compareTo(deliveryTimeout.plus(maxBlock)) <= 0) {
      var message =
          "The outbox send timeout (%s) must exceed the producer delivery timeout (%s)"
              + " plus its longest block (%s)";
      throw new IllegalStateException(message.formatted(sendTimeout, deliveryTimeout, maxBlock));
    }
    if (maxBlock.compareTo(OutboxRelay.IDLE_MARGIN) >= 0) {
      throw new IllegalStateException(
          "The producer's longest block (%s) must be shorter than %s"
              .formatted(maxBlock, OutboxRelay.IDLE_MARGIN));
    }
  }

  public record Topics(
      @Min(1) int partitions, @Min(1) short replicas, @NotNull Duration retention) {}
}
