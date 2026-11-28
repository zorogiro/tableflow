package com.tableflow.order.application;

import static com.tableflow.order.domain.Fixtures.aMenuItem;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.tableflow.messaging.outbox.Outbox;
import com.tableflow.order.application.security.CustomerPrincipal;
import com.tableflow.order.domain.TableSession;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The order, its key and its event are one unit: if the event cannot be written, nothing is. */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class OrderAtomicityIT {

  @MockitoBean private Outbox outbox;
  @Autowired private OrderService orders;
  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private TableSessionRepository sessions;
  @Autowired private MenuItemRepository menu;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void place_outboxFails_savesNeitherOrderNorKey() {
    var restaurant = restaurants.save(aRestaurant());
    var table = tables.save(aTable(restaurant));
    var session = sessions.save(TableSession.open(UUID.randomUUID(), table, Instant.now()));
    var item = menu.save(aMenuItem(restaurant).build());
    var customer = new CustomerPrincipal(restaurant.id(), table.id(), session.id());
    var request = new NewOrder(List.of(new NewOrder.Item(item.id(), 1)));
    var failure = new DataIntegrityViolationException("outbox refused the row");
    doThrow(failure).when(outbox).append(any(), any());

    assertThatThrownBy(() -> orders.place(customer, "key-outbox-failure", request, "req"))
        // Not mistaken for a repeated key.
        .isSameAs(failure);

    assertThat(count("orders", session.id())).isZero();
    assertThat(count("order_idempotency", session.id())).isZero();
  }

  private long count(String table, UUID sessionId) {
    return jdbc.queryForObject(
        "select count(*) from " + table + " where session_id = ?", Long.class, sessionId);
  }
}
