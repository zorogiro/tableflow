package com.tableflow.order.infrastructure.messaging;

import static com.tableflow.order.domain.Fixtures.aMenuItem;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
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
import com.tableflow.order.domain.TableSession;
import com.tableflow.testsupport.KafkaTestConfiguration;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** An order's event on this service's own schema: published after the commit, and only then. */
@SpringBootTest(
    properties = {"tableflow.outbox.relay-enabled=true", "spring.kafka.admin.auto-create=true"})
@Import({PostgresTestConfiguration.class, KafkaTestConfiguration.class})
// Otherwise the cached context keeps relaying, and takes rows that later tests look at.
@DirtiesContext
class OrderOutboxIT {

  private static final Duration LIMIT = Duration.ofSeconds(30);

  @Autowired private OrderService orders;
  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private TableSessionRepository sessions;
  @Autowired private MenuItemRepository menu;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private KafkaConnectionDetails kafka;
  @Autowired private ApplicationContext context;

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
                "order-outbox-it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new StringDeserializer());
    consumer.subscribe(List.of("order.created"));

    var restaurant = restaurants.save(aRestaurant());
    var table = tables.save(aTable(restaurant));
    var session = sessions.save(TableSession.open(UUID.randomUUID(), table, Instant.now()));
    var item = menu.save(aMenuItem(restaurant).build());
    customer = new CustomerPrincipal(restaurant.id(), table.id(), session.id());
    request = new NewOrder(List.of(new NewOrder.Item(item.id(), 2)));
  }

  @AfterEach
  void closeTheConsumer() {
    consumer.close();
  }

  @Test
  void place_committed_publishesOrderCreatedKeyedByTheOrder() {
    var order = place("committed");

    var record = awaitRecordOf(order);

    assertThat(JsonPath.<String>read(record.value(), "$.eventType")).isEqualTo("order.created");
    assertThat(JsonPath.<String>read(record.value(), "$.payload.orderId"))
        .isEqualTo(order.id().toString());
    assertThat(new String(record.headers().lastHeader("requestId").value(), StandardCharsets.UTF_8))
        .isEqualTo("req-committed");
    await()
        .atMost(LIMIT)
        .until(
            () ->
                jdbc.queryForObject(
                    "select sent_at is not null from outbox_event where aggregate_id = ?",
                    Boolean.class,
                    order.id()));
  }

  @Test
  void place_rolledBack_publishesNothing() {
    OrderView rolledBack =
        new TransactionTemplate(transactionManager)
            .execute(
                status -> {
                  var view = place("rolled-back");
                  status.setRollbackOnly();
                  return view;
                });
    // A later order proves the relay has run past the point where the first would have appeared.
    var later = place("after-rollback");

    awaitRecordOf(later);

    assertThat(received).extracting(ConsumerRecord::key).doesNotContain(rolledBack.id().toString());
    assertThat(
            jdbc.queryForObject(
                "select count(*) from outbox_event where aggregate_id = ?",
                Long.class,
                rolledBack.id()))
        .isZero();
  }

  /** A second, default listener would log each event that cannot be sent. */
  @Test
  void application_hasOneSilentProducerListener() {
    assertThat(context.getBeansOfType(ProducerListener.class).values())
        .singleElement()
        .isNotInstanceOf(LoggingProducerListener.class);
  }

  private OrderView place(String name) {
    return orders.place(customer, "outbox-" + name + "-key", request, "req-" + name);
  }

  private ConsumerRecord<String, String> awaitRecordOf(OrderView order) {
    String key = order.id().toString();
    await()
        .atMost(LIMIT)
        .until(
            () -> {
              consumer.poll(Duration.ofMillis(200)).forEach(received::add);
              return received.stream().anyMatch(record -> record.key().equals(key));
            });
    return received.stream().filter(record -> record.key().equals(key)).findFirst().orElseThrow();
  }
}
