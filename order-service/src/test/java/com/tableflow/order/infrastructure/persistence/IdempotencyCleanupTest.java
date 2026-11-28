package com.tableflow.order.infrastructure.persistence;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class IdempotencyCleanupTest {

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

  @Test
  void removeExpired_aFullBatch_carriesOnUntilOneIsNotFull() {
    when(jdbc.update(anyString(), any(Object[].class)))
        .thenReturn(IdempotencyCleanup.BATCH, IdempotencyCleanup.BATCH, 5);
    var cleanup =
        new IdempotencyCleanup(
            jdbc, new IdempotencyProperties(Duration.ofDays(7)), Clock.systemUTC());

    cleanup.removeExpired();

    verify(jdbc, times(3)).update(anyString(), any(Object[].class));
  }
}
