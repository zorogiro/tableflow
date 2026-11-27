package com.tableflow.order.infrastructure.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import com.tableflow.order.application.DiningTableRepository;
import com.tableflow.order.application.MenuItemRepository;
import com.tableflow.order.application.NewOrder;
import com.tableflow.order.application.OrderService;
import com.tableflow.order.application.OrderView;
import com.tableflow.order.application.RestaurantRepository;
import com.tableflow.order.application.TableSessionRepository;
import com.tableflow.order.application.security.CustomerPrincipal;
import com.tableflow.order.domain.DiningTable;
import com.tableflow.order.domain.MenuItem;
import com.tableflow.order.domain.Money;
import com.tableflow.order.domain.Restaurant;
import com.tableflow.order.domain.Station;
import com.tableflow.order.domain.TableSession;
import com.tableflow.testsupport.KafkaTestConfiguration;
import com.tableflow.testsupport.PostgresTestConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.kafka.KafkaConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The scheduled relay against a real broker: what is published, and what never is. */
@SpringBootTest(
    properties = {"tableflow.outbox.relay-enabled=true", "spring.kafka.admin.auto-create=true"})
@Import({PostgresTestConfiguration.class, KafkaTestConfiguration.class})
// Otherwise the cached context keeps relaying, and takes rows that later tests look at.
@DirtiesContext
class OutboxRelayIT {

  private static final Duration LIMIT = Duration.ofSeconds(30);

  @Autowired private OrderService orders;
  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private TableSessionRepository sessions;
  @Autowired private MenuItemRepository menu;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private KafkaConnectionDetails kafka;
  @Autowired private MeterRegistry meters;

  private final List<ConsumerRecord<String, String>> received = new ArrayList<>();
  private Consumer<String, String> consumer;
  private CustomerPrincipal customer;
  private NewOrder request;

  @BeforeEach
  void subscribeAndSeatACustomer() {
    consumer =
        new KafkaConsumer<>(
            Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                String.join(",", kafka.getProducerBootstrapServers()),
                // The broker is shared and reused: a new group per test.
                ConsumerConfig.GROUP_ID_CONFIG,
                "relay-it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new StringDeserializer());
    consumer.subscribe(List.of("order.created"));

    var currency = Currency.getInstance("EUR");
    var restaurant =
        restaurants.save(
            Restaurant.register(UUID.randomUUID(), "Chez Relay", currency, Instant.now()));
    var table =
        tables.save(DiningTable.of(UUID.randomUUID(), restaurant, "R-" + UUID.randomUUID()));
    var session = sessions.save(TableSession.open(UUID.randomUUID(), table, Instant.now()));
    var item =
        menu.save(
            MenuItem.of(
                UUID.randomUUID(),
                restaurant,
                new MenuItem.Details(
                    "Soup", null, "Mains", Money.of("6.50", currency), Station.KITCHEN)));
    customer = new CustomerPrincipal(restaurant.id(), table.id(), session.id());
    request = new NewOrder(List.of(new NewOrder.Item(item.id(), 2)));
  }

  @AfterEach
  void closeTheConsumer() {
    consumer.close();
  }

  @Test
  void relay_committedOrder_publishesItsEventWithKeyAndHeaders() {
    var order = place("committed");

    var records = awaitRecordsOf(order);

    assertThat(records).singleElement();
    var record = records.getFirst();
    var row = rowOf(order);
    assertThat(record.key()).isEqualTo(order.id().toString());
    assertThat(record.value()).isEqualTo(row.get("payload"));
    assertThat(JsonPath.<String>read(record.value(), "$.eventType")).isEqualTo("order.created");
    assertThat(JsonPath.<Integer>read(record.value(), "$.payload.totalMinorUnits")).isEqualTo(1300);
    assertThat(header(record, "eventId")).isEqualTo(row.get("id").toString());
    assertThat(header(record, "eventType")).isEqualTo("order.created");
    assertThat(header(record, "correlationId")).isEqualTo(order.id().toString());
    assertThat(header(record, "requestId")).isEqualTo("req-committed");
    await().atMost(LIMIT).until(() -> rowOf(order).get("sent_at") != null);
  }

  @Test
  void relay_rolledBackOrder_publishesNothing() {
    var transaction = new TransactionTemplate(transactionManager);
    OrderView rolledBack =
        transaction.execute(
            status -> {
              var view = place("rolled-back");
              status.setRollbackOnly();
              return view;
            });
    // A later order proves the relay has run past the point where the first would have appeared.
    var later = place("after-rollback");

    awaitRecordsOf(later);

    assertThat(received).extracting(ConsumerRecord::key).doesNotContain(rolledBack.id().toString());
    assertThat(
            jdbc.queryForObject(
                "select count(*) from outbox_event where aggregate_id = ?",
                Long.class,
                rolledBack.id()))
        .isZero();
  }

  /**
   * Events that can never be sent, written first and more than a batch of them, must not hold up
   * other orders.
   */
  @Test
  void relay_unsendableBacklogLargerThanABatch_doesNotStopOtherTopics() {
    UUID restaurant = UUID.randomUUID();
    jdbc.update(
        """
        insert into outbox_event
            (id, restaurant_id, aggregate_id, event_type, event_version, payload, occurred_at)
        select gen_random_uuid(), ?, gen_random_uuid(), 'undeclared.topic', 1, '{}'::jsonb, now()
          from generate_series(1, 150)
        """,
        restaurant);
    try {
      awaitRecordsOf(place("after-poison"));

      await()
          .atMost(LIMIT)
          .until(
              () ->
                  jdbc.queryForObject(
                          "select max(attempts) from outbox_event where restaurant_id = ?",
                          Integer.class,
                          restaurant)
                      > 0);
    } finally {
      // Left behind, they would be counted as waiting by every later run. The relay may hold them
      // longer than the lock timeout, hence the repeats.
      await()
          .atMost(LIMIT)
          .ignoreExceptions()
          .untilAsserted(
              () -> jdbc.update("delete from outbox_event where restaurant_id = ?", restaurant));
    }
  }

  @Test
  void relay_publishedEvent_isNotSentAgain() {
    var first = place("once");
    awaitRecordsOf(first);
    await().atMost(LIMIT).until(() -> rowOf(first).get("sent_at") != null);

    // Further passes of the relay publish the next order, never the first one again.
    awaitRecordsOf(place("second"));
    awaitRecordsOf(place("third"));

    assertThat(received)
        .filteredOn(record -> record.key().equals(first.id().toString()))
        .hasSize(1);
  }

  @Test
  void metrics_afterPublishing_reportNothingWaiting() {
    awaitRecordsOf(place("metrics"));

    await()
        .atMost(LIMIT)
        .untilAsserted(
            () -> {
              assertThat(meters.get("outbox.unsent.events").gauge().value()).isZero();
              assertThat(meters.get("outbox.oldest.unsent.age").gauge().value()).isZero();
            });
  }

  private OrderView place(String name) {
    return orders.place(customer, "relay-" + name + "-key", request, "req-" + name);
  }

  private List<ConsumerRecord<String, String>> awaitRecordsOf(OrderView order) {
    String key = order.id().toString();
    await()
        .atMost(LIMIT)
        .until(
            () -> {
              consumer.poll(Duration.ofMillis(200)).forEach(received::add);
              return received.stream().anyMatch(record -> record.key().equals(key));
            });
    return received.stream().filter(record -> record.key().equals(key)).toList();
  }

  private Map<String, Object> rowOf(OrderView order) {
    return jdbc.queryForMap(
        "select id, payload::text as payload, sent_at from outbox_event where aggregate_id = ?",
        order.id());
  }

  private static String header(ConsumerRecord<String, String> record, String name) {
    return new String(record.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
  }
}
