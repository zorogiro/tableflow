package com.tableflow.messaging.outbox;

import java.util.List;

/**
 * The topics a service publishes to, named after its event types. The outbox declares them, as
 * automatic topic creation is off.
 */
public record PublishedTopics(List<String> names) {

  public PublishedTopics {
    names = List.copyOf(names);
    if (names.isEmpty()) {
      throw new IllegalArgumentException("A service with an outbox publishes at least one topic");
    }
  }
}
