package com.tableflow.order.infrastructure.outbox;

import static com.tableflow.order.domain.Fixtures.aMenuItem;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static org.assertj.core.api.Assertions.assertThat;

import com.tableflow.order.application.DiningTableRepository;
import com.tableflow.order.application.MenuItemRepository;
import com.tableflow.order.application.NewOrder;
import com.tableflow.order.application.OrderService;
import com.tableflow.order.application.RestaurantRepository;
import com.tableflow.order.application.TableSessionRepository;
import com.tableflow.order.application.security.CustomerPrincipal;
import com.tableflow.order.domain.TableSession;
import com.tableflow.testsupport.PostgresTestConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Kafka unreachable, ordering between rows, competing relays and clean-up. The broker address
 * points at a closed port, so no shared broker is disturbed.
 */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
    properties = {
      "KAFKA_BOOTSTRAP_SERVERS=localhost:1",
      "KAFKA_MAX_BLOCK_MS=500",
      "KAFKA_REQUEST_TIMEOUT_MS=500",
      "KAFKA_DELIVERY_TIMEOUT_MS=1000",
      "OUTBOX_SEND_TIMEOUT=2s"
    })
@Import(PostgresTestConfiguration.class)
class OutboxFailureIT {

  @Autowired private OutboxRelay relay;
  @Autowired private OutboxRows rows;
  @Autowired private OutboxCleanup cleanup;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private MeterRegistry meters;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private OrderService orders;
  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private TableSessionRepository sessions;
  @Autowired private MenuItemRepository menu;

  private TransactionTemplate transaction;

  /** These tests need to know every unsent row, in a database that is reused between runs. */
  @BeforeEach
  void publishWhatEarlierTestsLeft() {
    jdbc.update("update outbox_event set sent_at = now() where sent_at is null");
    transaction = new TransactionTemplate(transactionManager);
  }

  @Test
  void publishBatch_brokerUnreachable_keepsTheRowsDefersThemAndReturnsInTime() {
    UUID first = insert(UUID.randomUUID(), Instant.now(), null);
    UUID second = insert(UUID.randomUUID(), Instant.now(), null);
    Instant before = Instant.now();
    long started = System.nanoTime();

    int sent = relay.publishBatch();

    assertThat(sent).isZero();
    assertThat(isSent(first)).isFalse();
    assertThat(isSent(second)).isFalse();
    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(6));
    // The first was tried and waits; the second was spared, as its topic did not answer.
    assertThat(attemptsOf(first)).isEqualTo(1);
    assertThat(attemptsOf(second)).isZero();
    assertThat(
            jdbc.queryForObject(
                "select next_attempt_at from outbox_event where id = ?", Timestamp.class, first))
        .satisfies(next -> assertThat(next.toInstant()).isAfter(before));
  }

  @Test
  void publishBatch_brokerUnreachable_logsOneSummaryWithoutTheEvent(CapturedOutput output) {
    UUID id = insert(UUID.randomUUID(), Instant.now(), null);
    jdbc.update(
        "update outbox_event set payload = cast(? as jsonb) where id = ?",
        "{\"secretTable\": 12}",
        id);

    relay.publishBatch();

    assertThat(output)
        .containsOnlyOnce("failed and will be retried")
        .contains(id.toString())
        .doesNotContain("secretTable", "attempt 1: {}");
  }

  @Test
  void claim_twoEventsOfOneOrder_takesOnlyTheOlderUntilItIsSent() {
    UUID order = UUID.randomUUID();
    UUID older = insert(order, Instant.now(), null);
    UUID newer = insert(order, Instant.now(), null);

    assertThat(claim(10)).containsExactly(older);

    transaction.executeWithoutResult(
        status -> rows.markSent(rows.claim(10, Instant.now(), Set.of()), Instant.now()));
    assertThat(claim(10)).containsExactly(newer);
  }

  @Test
  void claim_deferredRow_isLeftAloneAndHoldsBackItsOrderOnly() {
    UUID blocked = UUID.randomUUID();
    UUID failing = insert(blocked, Instant.now(), null);
    insert(blocked, Instant.now(), null);
    UUID other = insert(UUID.randomUUID(), Instant.now(), null);
    jdbc.update(
        "update outbox_event set next_attempt_at = now() + interval '1 hour' where id = ?",
        failing);

    assertThat(claim(10)).containsExactly(other);

    Instant afterTheWait = Instant.now().plus(2, ChronoUnit.HOURS);
    List<OutboxRows.Pending> later =
        transaction.execute(status -> rows.claim(10, afterTheWait, Set.of()));
    assertThat(later).extracting(OutboxRows.Pending::eventId).containsExactly(failing, other);
  }

  @Test
  void claim_whileAnotherRelayHoldsRows_skipsThemAndTheirOrders() {
    UUID busyOrder = UUID.randomUUID();
    UUID held = insert(busyOrder, Instant.now(), null);
    UUID free = insert(UUID.randomUUID(), Instant.now(), null);
    insert(busyOrder, Instant.now(), null);
    var second = new TransactionTemplate(transactionManager);
    second.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

    transaction.executeWithoutResult(
        status -> {
          var mine = rows.claim(1, Instant.now(), Set.of());
          assertThat(mine).extracting(OutboxRows.Pending::eventId).containsExactly(held);

          var theirs = second.execute(inner -> rows.claim(10, Instant.now(), Set.of()));

          // Not the held row, and not the later event of the same order either.
          assertThat(theirs).extracting(OutboxRows.Pending::eventId).containsExactly(free);
        });
  }

  @Test
  void claim_moreRowsThanTheLimit_takesTheOldestFirst() {
    UUID first = insert(UUID.randomUUID(), Instant.now(), null);
    UUID second = insert(UUID.randomUUID(), Instant.now(), null);
    insert(UUID.randomUUID(), Instant.now(), null);

    assertThat(claim(2)).containsExactly(first, second);
  }

  /** A backlog the planner has no statistics for, as after an outage. */
  @Test
  void claim_largeBacklog_staysFast() {
    transaction.executeWithoutResult(
        status -> {
          // Never committed: the database is reused between runs.
          status.setRollbackOnly();
          insertUnsentBacklog(20_000);
          long started = System.nanoTime();

          var claimed = rows.claim(100, Instant.now(), Set.of());

          assertThat(claimed).hasSize(100);
          assertThat(Duration.ofNanos(System.nanoTime() - started))
              .isLessThan(Duration.ofSeconds(2));
        });
  }

  /** The head of an order decides: while its topic is left out, the whole order waits. */
  @Test
  void claim_topicLeftOut_passesOverItsRowsAndTheOrdersTheyHead() {
    UUID blocked = UUID.randomUUID();
    insert(blocked, "order.cancelled", Instant.now(), null);
    insert(blocked, Instant.now(), null);
    insert(UUID.randomUUID(), "refund.completed", Instant.now(), null);
    UUID other = insert(UUID.randomUUID(), Instant.now(), null);

    List<OutboxRows.Pending> claimed =
        transaction.execute(
            status -> rows.claim(10, Instant.now(), Set.of("order.cancelled", "refund.completed")));

    assertThat(claimed).extracting(OutboxRows.Pending::eventId).containsExactly(other);
  }

  @Test
  void allowIdleFor_insideATransaction_appliesToItAlone() {
    String during =
        transaction.execute(
            status -> {
              rows.allowIdleFor(Duration.ofSeconds(42));
              return idleLimit();
            });

    assertThat(during).isEqualTo("42s");
    assertThat(idleLimit()).isNotEqualTo("42s");
  }

  @Test
  void metrics_eventsWaiting_reportTheirNumberAndTheOldestAge() {
    insert(UUID.randomUUID(), Instant.now().minus(90, ChronoUnit.SECONDS), null);
    insert(UUID.randomUUID(), Instant.now(), null);

    assertThat(meters.get("outbox.unsent.events").gauge().value()).isEqualTo(2);
    assertThat(meters.get("outbox.oldest.unsent.age").gauge().value()).isBetween(89.0, 200.0);
  }

  @Test
  void cleanup_oldRows_removesOnlyPublishedOnesPastRetention() {
    Instant longAgo = Instant.now().minus(8, ChronoUnit.DAYS);
    UUID publishedLongAgo = insert(UUID.randomUUID(), longAgo, longAgo);
    UUID publishedRecently = insert(UUID.randomUUID(), longAgo, Instant.now());
    UUID stillWaiting = insert(UUID.randomUUID(), longAgo, null);

    cleanup.removePublishedEvents();

    assertThat(exists(publishedLongAgo)).isFalse();
    assertThat(exists(publishedRecently)).isTrue();
    assertThat(exists(stillWaiting)).isTrue();
  }

  @Test
  void cleanup_moreThanOneBatch_removesAll() {
    Instant longAgo = Instant.now().minus(8, ChronoUnit.DAYS);
    UUID order = UUID.randomUUID();
    jdbc.update(
        """
        insert into outbox_event
            (id, restaurant_id, aggregate_id, event_type, event_version, payload,
             occurred_at, sent_at)
        select gen_random_uuid(), gen_random_uuid(), ?, 'order.created', 1, '{}'::jsonb, ?, ?
          from generate_series(1, ?)
        """,
        order,
        Timestamp.from(longAgo),
        Timestamp.from(longAgo),
        OutboxCleanup.BATCH + 5);

    cleanup.removePublishedEvents();

    assertThat(
            jdbc.queryForObject(
                "select count(*) from outbox_event where aggregate_id = ?", Long.class, order))
        .isZero();
  }

  /** A record removed too early would let a retried request create a second order. */
  @Test
  void cleanup_idempotencyRecords_removesOnlyThoseOlderThanTheRetention() {
    UUID expired = placeOrder("cleanup-expired-key");
    UUID recent = placeOrder("cleanup-recent-key");
    jdbc.update(
        "update order_idempotency set created_at = ? where order_id = ?",
        Timestamp.from(Instant.now().minus(8, ChronoUnit.DAYS)),
        expired);

    cleanup.removeIdempotencyRecords();

    assertThat(keysOf(expired)).isZero();
    assertThat(keysOf(recent)).isEqualTo(1);
  }

  private UUID placeOrder(String key) {
    var restaurant = restaurants.save(aRestaurant());
    var table = tables.save(aTable(restaurant));
    var session = sessions.save(TableSession.open(UUID.randomUUID(), table, Instant.now()));
    var item = menu.save(aMenuItem(restaurant).build());
    var customer = new CustomerPrincipal(restaurant.id(), table.id(), session.id());
    var request = new NewOrder(List.of(new NewOrder.Item(item.id(), 1)));
    return orders.place(customer, key, request, "req").id();
  }

  private long keysOf(UUID orderId) {
    return jdbc.queryForObject(
        "select count(*) from order_idempotency where order_id = ?", Long.class, orderId);
  }

  private List<UUID> claim(int limit) {
    return transaction.execute(status -> rows.claim(limit, Instant.now(), Set.of())).stream()
        .map(OutboxRows.Pending::eventId)
        .toList();
  }

  private String idleLimit() {
    return jdbc.queryForObject("show idle_in_transaction_session_timeout", String.class);
  }

  private UUID insert(UUID aggregate, Instant occurredAt, Instant sentAt) {
    return insert(aggregate, "order.created", occurredAt, sentAt);
  }

  private UUID insert(UUID aggregate, String type, Instant occurredAt, Instant sentAt) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        insert into outbox_event
            (id, restaurant_id, aggregate_id, event_type, event_version, payload,
             occurred_at, sent_at)
        values (?, ?, ?, ?, 1, '{}'::jsonb, ?, ?)
        """,
        id,
        UUID.randomUUID(),
        aggregate,
        type,
        Timestamp.from(occurredAt),
        sentAt == null ? null : Timestamp.from(sentAt));
    return id;
  }

  /** Many unsent rows at once, each of its own order. */
  private void insertUnsentBacklog(int count) {
    jdbc.update(
        """
        insert into outbox_event
            (id, restaurant_id, aggregate_id, event_type, event_version, payload, occurred_at)
        select gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), 'order.created', 1,
               '{}'::jsonb, now()
          from generate_series(1, ?)
        """,
        count);
  }

  private boolean isSent(UUID eventId) {
    return jdbc.queryForObject(
        "select sent_at is not null from outbox_event where id = ?", Boolean.class, eventId);
  }

  private int attemptsOf(UUID eventId) {
    return jdbc.queryForObject(
        "select attempts from outbox_event where id = ?", Integer.class, eventId);
  }

  private boolean exists(UUID eventId) {
    return jdbc.queryForObject(
        "select exists (select 1 from outbox_event where id = ?)", Boolean.class, eventId);
  }
}
