package com.tableflow.order.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class IdempotencyPropertiesTest {

  @Test
  void retention_shorterThanADayOrMissing_stopsStartup() {
    assertThatThrownBy(() -> new IdempotencyProperties(Duration.ofHours(3)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("retention");
    assertThatThrownBy(() -> new IdempotencyProperties(null))
        .isInstanceOf(IllegalStateException.class);
  }
}
