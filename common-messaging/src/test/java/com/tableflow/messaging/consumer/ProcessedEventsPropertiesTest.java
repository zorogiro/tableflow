package com.tableflow.messaging.consumer;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class ProcessedEventsPropertiesTest {

  @Test
  void properties_retentionNotBeyondWhatATopicHolds_stopsStartup() {
    var interval = Duration.ofHours(1);

    assertThatThrownBy(() -> new ProcessedEventsProperties(Duration.ofDays(21), interval))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("retention");
    assertThatCode(() -> new ProcessedEventsProperties(Duration.ofDays(22), interval))
        .doesNotThrowAnyException();
  }
}
