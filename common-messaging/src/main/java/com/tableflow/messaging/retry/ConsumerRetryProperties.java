package com.tableflow.messaging.retry;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * How a failed record is retried before it is dead-lettered.
 *
 * @param attempts deliveries in all: the first and one per retry topic
 * @param initialDelay wait before the first retry, varied by up to a fifth either way
 * @param multiplier growth of the wait from one retry to the next
 * @param maxDelay longest wait
 * @param partitions partitions of the retry and dead-letter topics; at least those of the source
 *     topic, as a record keeps its partition
 * @param replicas replicas of those topics
 * @param retention how long those topics keep a record: a retry waits there while the service is
 *     down, and a dead letter waits for someone to look at it
 * @param maxRecordSize largest record they accept. Larger than a source topic accepts, as a copy
 *     carries the failure in its headers; the service's producer must allow the same size ({@code
 *     max.request.size})
 */
@ConfigurationProperties("tableflow.messaging.retry")
public record ConsumerRetryProperties(
    @DefaultValue("4") int attempts,
    @DefaultValue("2s") Duration initialDelay,
    @DefaultValue("5") double multiplier,
    @DefaultValue("60s") Duration maxDelay,
    @DefaultValue("3") int partitions,
    @DefaultValue("1") short replicas,
    @DefaultValue("14d") Duration retention,
    @DefaultValue("4MB") DataSize maxRecordSize) {

  public ConsumerRetryProperties {
    if (attempts < 2) {
      throw new IllegalStateException(
          "A consumer retries at least once: attempts must be 2 or more");
    }
    if (initialDelay.toMillis() < 1 || maxDelay.compareTo(initialDelay) <= 0 || multiplier <= 1) {
      throw new IllegalStateException(
          "Retry delays must grow: the longest delay above the initial one, the multiplier"
              + " above 1");
    }
    if (partitions < 1 || replicas < 1) {
      throw new IllegalStateException("A topic needs at least one partition and one replica");
    }
  }
}
