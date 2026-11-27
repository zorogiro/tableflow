package com.tableflow.order.infrastructure.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.transaction.PlatformTransactionManager;

/** Partial failures within a batch, which a real broker will not produce on demand. */
class OutboxRelayTest {

  private static final Instant NOW = Instant.parse("2026-11-27T12:00:00Z");

  private final OutboxRows rows = mock(OutboxRows.class);
  private final OutboxPublisher publisher = mock(OutboxPublisher.class);
  private final OutboxRelay relay = relayWith(Duration.ofMillis(200));

  private final OutboxRows.Pending first = pending(1, "order.created", 0);
  private final OutboxRows.Pending second = pending(2, "order.created", 3);
  private final OutboxRows.Pending third = pending(3, "order.created", 0);

  @Test
  void publishBatch_oneEventNeverAcknowledged_marksTheOthersAndDefersIt() {
    claimed(first, second, third);
    acknowledges(first);
    when(publisher.publish(second)).thenAnswer(call -> new CompletableFuture<>());
    acknowledges(third);

    int sent = relay.publishBatch();

    assertThat(sent).isEqualTo(2);
    verify(rows).markSent(List.of(first, third), NOW);
    assertThat(deferred()).extracting(OutboxRows.Deferred::row).containsExactly(second);
    // The fourth failure waits about eight seconds.
    assertThat(deferred().getFirst().nextAttempt())
        .isBetween(NOW.plusMillis(6_400), NOW.plusMillis(9_600));
  }

  @Test
  void publishBatch_oldestEventRefusedAtOnce_stillPublishesTheOthers() {
    claimed(first, second, third);
    when(publisher.publish(first))
        .thenThrow(new KafkaException("Send failed", new RecordTooLargeException("too big")));
    acknowledges(second);
    acknowledges(third);

    int sent = relay.publishBatch();

    assertThat(sent).isEqualTo(2);
    verify(rows).markSent(List.of(second, third), NOW);
    assertThat(deferred()).extracting(OutboxRows.Deferred::row).containsExactly(first);
  }

  @Test
  void publishBatch_aTopicTimesOut_skipsItsOtherEventsButSendsOtherTopics() {
    var otherTopic = pending(4, "order.cancelled", 0);
    claimed(first, second, otherTopic);
    when(publisher.publish(first))
        .thenThrow(new KafkaException("Send failed", new TimeoutException("no metadata")));
    acknowledges(otherTopic);

    int sent = relay.publishBatch();

    assertThat(sent).isEqualTo(1);
    verify(publisher, never()).publish(second);
    // Not attempted, so not counted as failed.
    assertThat(deferred()).extracting(OutboxRows.Deferred::row).containsExactly(first);
  }

  @Test
  void publishBatch_aTopicSilent_claimsAgainWithoutItSoOthersAreNotCrowdedOut() {
    var beyondTheBatch = pending(4, "order.cancelled", 0);
    claimed(first, second, third);
    when(rows.claim(3, NOW, Set.of("order.created"))).thenReturn(List.of(beyondTheBatch));
    when(publisher.publish(first))
        .thenThrow(new KafkaException("Send failed", new TimeoutException("no metadata")));
    acknowledges(beyondTheBatch);

    int sent = relay.publishBatch();

    assertThat(sent).isEqualTo(1);
    verify(rows).markSent(List.of(beyondTheBatch), NOW);
    assertThat(deferred()).extracting(OutboxRows.Deferred::row).containsExactly(first);
  }

  @Test
  void publishBatch_brokerAnswersWithAnError_defersTheEvent() {
    claimed(first);
    when(publisher.publish(first))
        .thenAnswer(
            call -> CompletableFuture.failedFuture(new IllegalStateException("not authorised")));

    assertThat(relay.publishBatch()).isZero();
    assertThat(deferred()).extracting(OutboxRows.Deferred::row).containsExactly(first);
    verify(rows, never()).markSent(any(), any());
  }

  @Test
  void publishBatch_timeBudgetSpent_leavesTheRemainingRowsUntouched() {
    var hurried = relayWith(Duration.ofMillis(100));
    claimed(first, second);
    when(publisher.publish(first))
        .thenAnswer(
            call -> {
              // A send that blocks longer than the whole budget.
              new CompletableFuture<>()
                  .completeOnTimeout(null, 150, java.util.concurrent.TimeUnit.MILLISECONDS)
                  .join();
              return CompletableFuture.completedFuture(null);
            });

    int sent = hurried.publishBatch();

    assertThat(sent).isEqualTo(1);
    verify(publisher, never()).publish(second);
    verify(rows, never()).markFailed(any());
  }

  @Test
  void publishBatch_markingFails_sendsTheSameEventAgainNextTime() {
    claimed(first);
    acknowledges(first);
    doThrow(new IllegalStateException("database gone"))
        .doNothing()
        .when(rows)
        .markSent(any(), any());

    assertThatThrownBy(relay::publishBatch).isInstanceOf(IllegalStateException.class);
    assertThat(relay.publishBatch()).isEqualTo(1);

    verify(publisher, times(2)).publish(first);
  }

  @Test
  void publishBatch_anyPass_extendsTheIdleLimitBeyondItsBudget() {
    claimed();

    relay.publishBatch();

    verify(rows).allowIdleFor(Duration.ofMillis(200).plus(OutboxRelay.IDLE_MARGIN));
  }

  @Test
  void publishBatch_nothingWaiting_marksNothing() {
    claimed();

    assertThat(relay.publishBatch()).isZero();
    verify(rows, never()).markSent(any(), any());
    verify(rows, never()).markFailed(any());
  }

  @Test
  void publishBatch_interrupted_keepsTheInterruptAndDoesNotCountAFailure() {
    claimed(first);
    when(publisher.publish(first)).thenAnswer(call -> new CompletableFuture<>());
    Thread.currentThread().interrupt();

    int sent = relay.publishBatch();

    assertThat(Thread.interrupted()).isTrue();
    assertThat(sent).isZero();
    verify(rows, never()).markFailed(any());
  }

  @ParameterizedTest
  @CsvSource({
    "0, 800, 1200",
    "1, 1600, 2400",
    "5, 25600, 38400",
    "6, 48000, 72000",
    "1000, 48000, 72000"
  })
  void retryDelay_moreFailures_growsUpToAboutAMinute(int failures, long min, long max) {
    assertThat(OutboxRelay.retryDelay(failures).toMillis()).isBetween(min, max);
  }

  @Test
  void scheduler_fullBatches_drainsUntilOneIsNotFull() {
    var draining = mock(OutboxRelay.class);
    var scheduler = schedulerFor(draining, mock(KafkaAdmin.class));
    when(draining.publishBatch()).thenReturn(3, 3, 1);

    scheduler.publishPending();

    verify(draining, times(3)).publishBatch();
  }

  @Test
  void scheduler_shuttingDown_stopsDrainingAfterTheCurrentBatch() {
    var draining = mock(OutboxRelay.class);
    var scheduler = schedulerFor(draining, mock(KafkaAdmin.class));
    when(draining.publishBatch()).thenReturn(3);
    scheduler.stop();

    scheduler.publishPending();

    verify(draining, times(1)).publishBatch();
  }

  @Test
  void scheduler_declareTopics_asksForTheMissingOnesAgain() {
    var admin = mock(KafkaAdmin.class);

    schedulerFor(mock(OutboxRelay.class), admin).declareTopics();

    verify(admin).initialize();
  }

  @Test
  void scheduler_declareTopicsWhileKafkaIsDown_doesNotThrow() {
    var admin = mock(KafkaAdmin.class);
    when(admin.initialize()).thenThrow(new IllegalStateException("no broker"));
    var scheduler = schedulerFor(mock(OutboxRelay.class), admin);

    assertThatCode(scheduler::declareTopics).doesNotThrowAnyException();
  }

  @Test
  void properties_unsafeValues_stopStartup() {
    var week = Duration.ofDays(7);

    assertThatThrownBy(() -> properties(Duration.ofSeconds(31), week))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("send timeout");
    assertThatThrownBy(() -> properties(Duration.ofMillis(99), week))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> properties(Duration.ofSeconds(1), Duration.ofHours(3)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("retention");
  }

  @Test
  void properties_sendTimeoutNotAboveBlockPlusDelivery_stopsStartup() {
    var settings = properties(Duration.ofSeconds(7), Duration.ofDays(7));
    var block = Duration.ofSeconds(2);

    assertThatThrownBy(() -> settings.requireCompatibleProducer(Duration.ofSeconds(5), block))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("send timeout");
    assertThatCode(() -> settings.requireCompatibleProducer(Duration.ofSeconds(4), block))
        .doesNotThrowAnyException();
  }

  @Test
  void properties_producerBlockingAsLongAsTheIdleMargin_stopsStartup() {
    var settings = properties(Duration.ofSeconds(30), Duration.ofDays(7));

    assertThatThrownBy(
            () ->
                settings.requireCompatibleProducer(Duration.ofSeconds(5), OutboxRelay.IDLE_MARGIN))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("longest block");
  }

  private OutboxRelay relayWith(Duration sendTimeout) {
    return new OutboxRelay(
        rows,
        publisher,
        properties(sendTimeout, Duration.ofDays(7)),
        Clock.fixed(NOW, ZoneOffset.UTC),
        mock(PlatformTransactionManager.class));
  }

  private static OutboxScheduler schedulerFor(OutboxRelay relay, KafkaAdmin admin) {
    return new OutboxScheduler(relay, properties(Duration.ofSeconds(1), Duration.ofDays(7)), admin);
  }

  private void claimed(OutboxRows.Pending... pending) {
    when(rows.claim(3, NOW, Set.of())).thenReturn(List.of(pending));
  }

  private void acknowledges(OutboxRows.Pending row) {
    when(publisher.publish(row)).thenAnswer(call -> CompletableFuture.completedFuture(null));
  }

  @SuppressWarnings("unchecked")
  private List<OutboxRows.Deferred> deferred() {
    ArgumentCaptor<List<OutboxRows.Deferred>> captor = ArgumentCaptor.forClass(List.class);
    verify(rows).markFailed(captor.capture());
    return captor.getValue();
  }

  private static OutboxRows.Pending pending(long position, String type, int attempts) {
    return new OutboxRows.Pending(
        position, UUID.randomUUID(), UUID.randomUUID(), type, "{}", null, attempts);
  }

  private static OutboxProperties properties(Duration sendTimeout, Duration retention) {
    return new OutboxProperties(
        3, sendTimeout, retention, new OutboxProperties.Topics(1, (short) 1, Duration.ofDays(1)));
  }
}
