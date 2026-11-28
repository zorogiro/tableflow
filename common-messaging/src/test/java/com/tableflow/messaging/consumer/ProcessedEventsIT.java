package com.tableflow.messaging.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.tableflow.messaging.MessagingTestApplication;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes = MessagingTestApplication.class)
@Import({PostgresTestConfiguration.class, ProcessedEventsConfiguration.class})
class ProcessedEventsIT {

  @Autowired private ProcessedEvents processed;
  @Autowired private ProcessedEventCleanup cleanup;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;

  private TransactionTemplate transaction;

  @BeforeEach
  void prepareTransactions() {
    transaction = new TransactionTemplate(transactionManager);
  }

  @Test
  void markProcessed_firstAndSecondTime_saysWhichItIs() {
    UUID event = UUID.randomUUID();

    assertThat(mark(event)).isTrue();
    assertThat(mark(event)).isFalse();
  }

  @Test
  void markProcessed_outsideATransaction_isRefused() {
    assertThatThrownBy(() -> processed.markProcessed(UUID.randomUUID(), "order.created"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("transaction");
  }

  @Test
  void markProcessed_sideEffectsRolledBack_leavesNoMark() {
    UUID event = UUID.randomUUID();

    transaction.executeWithoutResult(
        status -> {
          assertThat(processed.markProcessed(event, "order.created")).isTrue();
          status.setRollbackOnly();
        });

    assertThat(mark(event)).isTrue();
  }

  /** The same event delivered to two consumers at once: only one may apply its effects. */
  @Test
  void markProcessed_whileAnotherTransactionHoldsTheEvent_waitsAndThenSaysSeen() throws Exception {
    UUID event = UUID.randomUUID();
    var firstHasMarked = new CountDownLatch(1);
    var firstMayCommit = new CountDownLatch(1);
    var first =
        CompletableFuture.supplyAsync(
            () ->
                transaction.execute(
                    status -> {
                      boolean fresh = processed.markProcessed(event, "order.created");
                      firstHasMarked.countDown();
                      awaitQuietly(firstMayCommit);
                      return fresh;
                    }));
    assertThat(firstHasMarked.await(10, TimeUnit.SECONDS)).isTrue();

    var second = CompletableFuture.supplyAsync(() -> mark(event));
    await()
        .atMost(Duration.ofSeconds(10))
        .until(
            () ->
                jdbc.queryForObject(
                        "select count(*) from pg_stat_activity where datname = current_database()"
                            + " and wait_event_type = 'Lock'",
                        Long.class)
                    > 0);
    assertThat(second).isNotDone();
    firstMayCommit.countDown();

    assertThat(first.get(10, TimeUnit.SECONDS)).isTrue();
    assertThat(second.get(10, TimeUnit.SECONDS)).isFalse();
  }

  @Test
  void cleanup_oldRecords_removesOnlyThosePastTheRetention() {
    UUID expired = insert(Instant.now().minus(31, ChronoUnit.DAYS));
    UUID recent = insert(Instant.now().minus(29, ChronoUnit.DAYS));

    cleanup.removeExpired();

    assertThat(exists(expired)).isFalse();
    assertThat(exists(recent)).isTrue();
  }

  @Test
  void cleanup_moreThanOneBatch_removesAll() {
    String type = "cleanup-" + UUID.randomUUID();
    jdbc.update(
        """
        insert into processed_event (event_id, event_type, processed_at)
        select gen_random_uuid(), ?, ? from generate_series(1, ?)
        """,
        type,
        Timestamp.from(Instant.now().minus(31, ChronoUnit.DAYS)),
        ProcessedEventCleanup.BATCH + 5);

    cleanup.removeExpired();

    assertThat(
            jdbc.queryForObject(
                "select count(*) from processed_event where event_type = ?", Long.class, type))
        .isZero();
  }

  private boolean mark(UUID event) {
    return transaction.execute(status -> processed.markProcessed(event, "order.created"));
  }

  private UUID insert(Instant processedAt) {
    UUID event = UUID.randomUUID();
    jdbc.update(
        "insert into processed_event (event_id, event_type, processed_at) values (?, 'x', ?)",
        event,
        Timestamp.from(processedAt));
    return event;
  }

  private boolean exists(UUID event) {
    return jdbc.queryForObject(
        "select exists (select 1 from processed_event where event_id = ?)", Boolean.class, event);
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      if (!latch.await(20, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Never released");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}
