package com.tableflow.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class PublishedTopicsTest {

  @Test
  void publishedTopics_none_isRefused() {
    assertThatThrownBy(() -> new PublishedTopics(List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
