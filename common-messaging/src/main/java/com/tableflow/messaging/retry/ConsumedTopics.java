package com.tableflow.messaging.retry;

import java.util.List;

/**
 * The topics a service consumes. Declare one as a bean: each gets this service's retry and
 * dead-letter topics. The topics themselves are declared by their producer, not by a consumer.
 */
public record ConsumedTopics(List<String> names) {

  public ConsumedTopics {
    names = List.copyOf(names);
    if (names.isEmpty()) {
      throw new IllegalStateException("A consumer names at least one topic");
    }
  }

  public static ConsumedTopics of(String... names) {
    return new ConsumedTopics(List.of(names));
  }
}
