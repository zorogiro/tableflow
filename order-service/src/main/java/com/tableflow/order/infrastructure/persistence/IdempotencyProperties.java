package com.tableflow.order.infrastructure.persistence;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How long the Idempotency-Key records of created orders are kept.
 *
 * @param retention at least a day: a record removed while its session token still works would let a
 *     repeated request create a second order
 */
@ConfigurationProperties("tableflow.idempotency")
record IdempotencyProperties(Duration retention) {

  static final Duration SHORTEST_RETENTION = Duration.ofDays(1);

  IdempotencyProperties {
    if (retention == null || retention.compareTo(SHORTEST_RETENTION) < 0) {
      throw new IllegalStateException("The idempotency retention must be at least one day");
    }
  }
}
