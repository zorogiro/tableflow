package com.tableflow.order.application;

import static com.tableflow.order.domain.Fixtures.aMenuItem;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tableflow.order.application.security.CustomerPrincipal;
import com.tableflow.order.domain.BusinessRuleException;
import com.tableflow.order.domain.MenuItem;
import com.tableflow.order.domain.Restaurant;
import com.tableflow.order.domain.TableSession;
import com.tableflow.testsupport.PostgresTestConfiguration;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The transaction of placing an order, with the real outbox and database. */
@SpringBootTest(properties = "ORDERS_DB_LOCK_TIMEOUT_MS=500")
@Import(PostgresTestConfiguration.class)
class OrderPlacementIT {

  @Autowired private OrderService orders;
  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private TableSessionRepository sessions;
  @Autowired private MenuItemRepository menu;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;
  @Autowired private PlatformTransactionManager transactionManager;

  private Restaurant restaurant;
  private TableSession session;
  private MenuItem item;
  private CustomerPrincipal customer;
  private NewOrder request;
  private TransactionTemplate transaction;

  @BeforeEach
  void aCustomerAtAnOpenTable() {
    restaurant = restaurants.save(aRestaurant());
    var table = tables.save(aTable(restaurant));
    session = sessions.save(TableSession.open(UUID.randomUUID(), table, Instant.now()));
    item = menu.save(aMenuItem(restaurant).build());
    customer = new CustomerPrincipal(restaurant.id(), table.id(), session.id());
    request = new NewOrder(List.of(new NewOrder.Item(item.id(), 1)));
    transaction = new TransactionTemplate(transactionManager);
  }

  @Test
  void place_surroundingTransactionRollsBack_leavesNoOrderKeyOrEvent() {
    // The order service joins this transaction; so must the outbox row.
    var placed =
        transaction.execute(
            status -> {
              var view = orders.place(customer, "key-rolled-back", request, "req");
              status.setRollbackOnly();
              return view;
            });

    assertThat(countBySession("orders")).isZero();
    assertThat(countBySession("order_idempotency")).isZero();
    assertThat(eventsOf(placed.id())).isZero();
  }

  @Test
  void place_committed_writesExactlyOneEvent() {
    var placed = orders.place(customer, "key-committed", request, "req");

    assertThat(eventsOf(placed.id())).isEqualTo(1);
  }

  /** The filter lets a request in; the table can close before the transaction reads it. */
  @Test
  void place_sessionClosedSinceAuthentication_isRefused() {
    transaction.executeWithoutResult(
        status ->
            sessions
                .findByIdAndRestaurantId(session.id(), restaurant.id())
                .orElseThrow()
                .close(Instant.now()));

    assertThatThrownBy(() -> orders.place(customer, "key-closed", request, "req"))
        .isInstanceOf(BusinessRuleException.class)
        .hasMessageContaining("closed");
    assertThat(countBySession("orders")).isZero();
  }

  @Test
  void place_itemBeingChanged_doesNotOrderFromTheOldState() {
    transaction.executeWithoutResult(
        status -> {
          menu.findByIdAndRestaurantId(item.id(), restaurant.id()).orElseThrow().markSoldOut();
          // Writes the change now, so this uncommitted transaction holds the row.
          entityManager.flush();

          var other =
              CompletableFuture.supplyAsync(
                  () -> orders.place(customer, "key-blocked", request, "req"));

          assertThatThrownBy(other::join)
              .hasCauseInstanceOf(PessimisticLockingFailureException.class);
        });

    assertThat(countBySession("orders")).isZero();
  }

  private long countBySession(String table) {
    return jdbc.queryForObject(
        "select count(*) from " + table + " where session_id = ?", Long.class, session.id());
  }

  private long eventsOf(UUID orderId) {
    return jdbc.queryForObject(
        "select count(*) from outbox_event where aggregate_id = ?", Long.class, orderId);
  }
}
