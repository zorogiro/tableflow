package com.tableflow.order.infrastructure.outbox;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes the outbox (ADR 0002). Delivery is at least once: a row is marked sent only after the
 * broker acknowledged it, in the transaction that holds its lock, so a crash in between sends it
 * again and consumers deduplicate on the event ID.
 *
 * <p>An event that cannot be published delays only its own order: the others are still sent, and
 * the failed one is retried with growing pauses. A topic that does not answer is left out of the
 * rest of the pass, so that its backlog cannot crowd out the other topics.
 */
@Component
class OutboxRelay {

  static final Duration FIRST_RETRY_DELAY = Duration.ofSeconds(1);
  static final Duration LONGEST_RETRY_DELAY = Duration.ofSeconds(60);

  /**
   * Idle time allowed beyond the send timeout, covering a send that blocks just before it. The
   * longest block of a send must therefore stay below it.
   */
  static final Duration IDLE_MARGIN = Duration.ofSeconds(10);

  private static final double JITTER = 0.2;
  private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

  private final OutboxRows rows;
  private final OutboxPublisher publisher;
  private final OutboxProperties properties;
  private final Clock clock;
  private final TransactionTemplate transaction;

  OutboxRelay(
      OutboxRows rows,
      OutboxPublisher publisher,
      OutboxProperties properties,
      Clock clock,
      PlatformTransactionManager transactionManager) {
    this.rows = rows;
    this.publisher = publisher;
    this.properties = properties;
    this.clock = clock;
    this.transaction = new TransactionTemplate(transactionManager);
  }

  /** Runs one pass and returns how many events the broker acknowledged. */
  int publishBatch() {
    Integer sent =
        transaction.execute(
            status -> {
              rows.allowIdleFor(properties.sendTimeout().plus(IDLE_MARGIN));
              return pass(System.nanoTime() + properties.sendTimeout().toNanos());
            });
    return sent == null ? 0 : sent;
  }

  private record Failure(OutboxRows.Pending row, Throwable cause) {}

  private record Outcome(List<OutboxRows.Pending> acknowledged, List<Failure> failed) {}

  /**
   * Publishes one batch. Whenever a topic turns out not to answer, claims again without it, as long
   * as the time budget lasts.
   */
  private int pass(long deadline) {
    var silentTopics = new HashSet<String>();
    var failed = new ArrayList<Failure>();
    int published = 0;
    int silentBefore;
    do {
      silentBefore = silentTopics.size();
      var claimed = rows.claim(properties.batchSize(), clock.instant(), Set.copyOf(silentTopics));
      var outcome = send(claimed, deadline, silentTopics);
      if (!outcome.acknowledged().isEmpty()) {
        rows.markSent(outcome.acknowledged(), clock.instant());
        published += outcome.acknowledged().size();
      }
      if (!outcome.failed().isEmpty()) {
        defer(outcome.failed());
        failed.addAll(outcome.failed());
      }
    } while (silentTopics.size() > silentBefore && System.nanoTime() < deadline);
    if (!failed.isEmpty()) {
      report(published, failed);
    }
    return published;
  }

  /**
   * Sends what the time budget allows and waits for the answers within it.
   *
   * @param silentTopics collects the topics found not to answer
   */
  private Outcome send(List<OutboxRows.Pending> claimed, long deadline, Set<String> silentTopics) {
    var inFlight = new LinkedHashMap<OutboxRows.Pending, CompletableFuture<?>>();
    var failed = new ArrayList<Failure>();
    for (var row : claimed) {
      // Unsent rows that are left out here are simply claimed again.
      if (System.nanoTime() >= deadline) {
        break;
      }
      if (silentTopics.contains(row.eventType())) {
        continue;
      }
      try {
        inFlight.put(row, publisher.publish(row));
      } catch (RuntimeException e) {
        failed.add(new Failure(row, e));
        // The topic cannot be reached: each further send to it could block just as long.
        if (timedOut(e)) {
          silentTopics.add(row.eventType());
        }
      }
    }

    var acknowledged = new ArrayList<OutboxRows.Pending>();
    for (var entry : inFlight.entrySet()) {
      long remaining = Math.max(deadline - System.nanoTime(), 0);
      try {
        entry.getValue().get(remaining, TimeUnit.NANOSECONDS);
        acknowledged.add(entry.getKey());
      } catch (ExecutionException e) {
        failed.add(new Failure(entry.getKey(), e.getCause()));
      } catch (TimeoutException e) {
        failed.add(new Failure(entry.getKey(), e));
      } catch (InterruptedException e) {
        // Shutting down: the event did not fail, it is sent again at the next start.
        Thread.currentThread().interrupt();
      }
    }
    return new Outcome(acknowledged, failed);
  }

  private void defer(List<Failure> failed) {
    Instant now = clock.instant();
    rows.markFailed(
        failed.stream()
            .map(
                failure ->
                    new OutboxRows.Deferred(
                        failure.row(), now.plus(retryDelay(failure.row().attempts()))))
            .toList());
  }

  /** Reports the failures of a pass in one line, without the content of any event. */
  private void report(int published, List<Failure> failed) {
    var first = failed.getFirst();
    log.warn(
        "Outbox: {} events published, {} failed and will be retried. First failure: event {} to {},"
            + " attempt {}: {}",
        published,
        failed.size(),
        first.row().eventId(),
        first.row().eventType(),
        first.row().attempts() + 1,
        // As text: a trailing exception would be taken for the log's own, with its stack trace.
        rootCause(first.cause()).toString());
  }

  /** Doubles from one second up to a minute, varied so that relays do not retry in step. */
  static Duration retryDelay(int earlierFailures) {
    long base =
        Math.min(
            FIRST_RETRY_DELAY.toMillis() << Math.min(earlierFailures, 16),
            LONGEST_RETRY_DELAY.toMillis());
    double factor = 1 - JITTER + ThreadLocalRandom.current().nextDouble(2 * JITTER);
    return Duration.ofMillis(Math.round(base * factor));
  }

  private static boolean timedOut(Throwable error) {
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof org.apache.kafka.common.errors.TimeoutException) {
        return true;
      }
    }
    return false;
  }

  static Throwable rootCause(Throwable error) {
    Throwable cause = error;
    while (cause.getCause() != null && cause.getCause() != cause) {
      cause = cause.getCause();
    }
    return cause;
  }
}
