package com.tableflow.order.infrastructure.persistence;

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
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
class IdempotencyCleanupIT {

  @Autowired private IdempotencyCleanup cleanup;
  @Autowired private OrderService orders;
  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private TableSessionRepository sessions;
  @Autowired private MenuItemRepository menu;
  @Autowired private JdbcTemplate jdbc;

  /** A record removed too early would let a retried request create a second order. */
  @Test
  void removeExpired_onlyRecordsOlderThanTheRetention() {
    UUID expired = placeOrder("cleanup-expired-key");
    UUID recent = placeOrder("cleanup-recent-key");
    jdbc.update(
        "update order_idempotency set created_at = ? where order_id = ?",
        Timestamp.from(Instant.now().minus(8, ChronoUnit.DAYS)),
        expired);

    cleanup.removeExpired();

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
}
