package com.tableflow.order.infrastructure.persistence;

import static com.tableflow.order.domain.Fixtures.NOW;
import static com.tableflow.order.domain.Fixtures.aMenuItem;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static com.tableflow.order.domain.Fixtures.anOpenSession;
import static com.tableflow.order.domain.Fixtures.anOrder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tableflow.order.application.DiningTableRepository;
import com.tableflow.order.application.MenuItemRepository;
import com.tableflow.order.application.OrderRepository;
import com.tableflow.order.application.RestaurantRepository;
import com.tableflow.order.application.TableSessionRepository;
import com.tableflow.order.domain.CancellationReason;
import com.tableflow.order.domain.DiningTable;
import com.tableflow.order.domain.MenuItem;
import com.tableflow.order.domain.Order;
import com.tableflow.order.domain.OrderStatus;
import com.tableflow.order.domain.Restaurant;
import com.tableflow.order.domain.Station;
import com.tableflow.order.domain.TableSession;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase.Replace;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** Mapping, tenant-scoped queries and the rules the database enforces itself. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
@Import(PostgresTestConfiguration.class)
class OrderPersistenceIT {

  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private MenuItemRepository menu;
  @Autowired private TableSessionRepository sessions;
  @Autowired private OrderRepository orders;
  @Autowired private TestEntityManager entities;
  @Autowired private JdbcTemplate jdbc;

  private Restaurant restaurant;
  private DiningTable table;
  private TableSession session;
  private MenuItem soup;
  private MenuItem beer;

  @BeforeEach
  void openATableWithAMenu() {
    restaurant = restaurants.save(aRestaurant());
    table = tables.save(aTable(restaurant));
    session = sessions.save(anOpenSession(table));
    soup = menu.save(aMenuItem(restaurant).withPrice("6.50").build());
    beer = menu.save(aMenuItem(restaurant).withName("Beer").withStation(Station.BAR).build());
  }

  @Test
  void save_newOrder_isReadBackWithItsLinesInOrder() {
    var saved = orders.save(anOrder(session).withItem(soup, 2).withItem(beer, 1).build());
    reload();

    var found = orders.findByIdAndRestaurantId(saved.id(), restaurant.id()).orElseThrow();

    // Asked before any call to lines(), which would load them.
    var persistence =
        entities.getEntityManager().getEntityManagerFactory().getPersistenceUnitUtil();
    assertThat(persistence.isLoaded(found, "lines")).isTrue();
    assertThat(found)
        .usingRecursiveComparison()
        .ignoringFields("lines", "version")
        .isEqualTo(saved);
    assertThat(found.lines())
        .usingRecursiveFieldByFieldElementComparatorIgnoringFields("order")
        .containsExactlyElementsOf(saved.lines());
  }

  @Test
  void save_cancelledOrder_keepsStatusAndReason() {
    var order = orders.save(anOrder(session).withItem(soup, 1).build());
    order.cancelUnpaid(CancellationReason.PAYMENT_FAILED, NOW.plusSeconds(5));
    reload();

    var found = orders.findByIdAndRestaurantId(order.id(), restaurant.id()).orElseThrow();

    assertThat(found.status()).isEqualTo(OrderStatus.CANCELLED);
    assertThat(found.cancellationReason()).contains(CancellationReason.PAYMENT_FAILED);
  }

  @Test
  void findByIdAndRestaurantId_everyAggregateAskedByAnotherRestaurant_findsNothing() {
    var order = orders.save(anOrder(session).withItem(soup, 1).build());
    var other = restaurants.save(aRestaurant());
    reload();

    assertThat(orders.findByIdAndRestaurantId(order.id(), other.id())).isEmpty();
    assertThat(tables.findByIdAndRestaurantId(table.id(), other.id())).isEmpty();
    assertThat(menu.findByIdAndRestaurantId(soup.id(), other.id())).isEmpty();
    assertThat(sessions.findByIdAndRestaurantId(session.id(), other.id())).isEmpty();
    assertThat(sessions.findByRestaurantIdAndTableIdAndClosedAtIsNull(other.id(), table.id()))
        .isEmpty();
    assertThat(menu.findByRestaurantIdAndIdIn(other.id(), List.of(soup.id()))).isEmpty();
  }

  @Test
  void findByIdAndRestaurantId_ownAggregates_findsThem() {
    reload();

    assertThat(restaurants.findById(restaurant.id())).isPresent();
    assertThat(tables.findByIdAndRestaurantId(table.id(), restaurant.id())).isPresent();
    assertThat(menu.findByIdAndRestaurantId(soup.id(), restaurant.id()))
        .get()
        .usingRecursiveComparison()
        .ignoringFields("version")
        .isEqualTo(soup);
    assertThat(sessions.findByIdAndRestaurantId(session.id(), restaurant.id())).isPresent();
  }

  @Test
  void findByRestaurantIdAndIdIn_mixOfKnownAndUnknownIds_returnsTheKnownOnes() {
    reload();

    var found =
        menu.findByRestaurantIdAndIdIn(
            restaurant.id(), List.of(soup.id(), beer.id(), UUID.randomUUID()));

    assertThat(found).extracting(MenuItem::id).containsExactlyInAnyOrder(soup.id(), beer.id());
  }

  @Test
  void findOpenSession_afterClosing_findsNothingAndAllowsANewOne() {
    session.close(NOW.plusSeconds(60));
    entities.flush();

    assertThat(sessions.findByRestaurantIdAndTableIdAndClosedAtIsNull(restaurant.id(), table.id()))
        .isEmpty();

    var next = sessions.save(anOpenSession(table));
    reload();
    assertThat(sessions.findByRestaurantIdAndTableIdAndClosedAtIsNull(restaurant.id(), table.id()))
        .get()
        .extracting(TableSession::id)
        .isEqualTo(next.id());
  }

  @Test
  void save_secondOpenSessionForATable_violatesTheUniqueIndex() {
    sessions.save(anOpenSession(table));

    assertThatThrownBy(entities::flush).hasStackTraceContaining("table_session_one_open_per_table");
  }

  @Test
  void save_duplicateTableLabel_violatesTheUniqueConstraint() {
    tables.save(DiningTable.of(UUID.randomUUID(), restaurant, table.label()));

    assertThatThrownBy(entities::flush).hasStackTraceContaining("dining_table_label_unique");
  }

  @Test
  void insert_orderLineForAnotherRestaurantsMenuItem_violatesTheForeignKey() {
    Order order = orders.save(anOrder(session).withItem(soup, 1).build());
    var other = restaurants.save(aRestaurant());
    var foreignItem = menu.save(aMenuItem(other).build());
    entities.flush();

    assertThatThrownBy(
            () ->
                jdbc.update(
                    "update order_line set menu_item_id = ? where order_id = ?",
                    foreignItem.id(),
                    order.id()))
        .hasMessageContaining("order_line_menu_item_fk");
  }

  @Test
  void insert_sessionPointingAtAnotherRestaurantsTable_violatesTheForeignKey() {
    var other = restaurants.save(aRestaurant());
    entities.flush();

    assertThatThrownBy(
            () ->
                jdbc.update(
                    "update table_session set restaurant_id = ? where id = ?",
                    other.id(),
                    session.id()))
        .hasMessageContaining("table_session_table_fk");
  }

  /** Catches an enum value that a check constraint does not list. */
  @ParameterizedTest
  @EnumSource(OrderStatus.class)
  void save_orderInEveryStatus_isReadBack(OrderStatus status) {
    var order = orders.save(anOrder(session).withItem(soup, 1).build());
    moveTo(order, status);
    reload();

    var found = orders.findByIdAndRestaurantId(order.id(), restaurant.id()).orElseThrow();

    assertThat(found.status()).isEqualTo(status);
    assertThat(found.cancellationReason()).isEqualTo(order.cancellationReason());
  }

  @ParameterizedTest
  @EnumSource(CancellationReason.class)
  void save_everyCancellationReason_isAccepted(CancellationReason reason) {
    var order = orders.save(anOrder(session).withItem(soup, 1).build());
    if (reason == CancellationReason.REJECTED_AND_REFUNDED) {
      order.markPaid(NOW);
      order.reject(NOW);
      order.completeRefund(NOW);
    } else {
      order.cancelUnpaid(reason, NOW);
    }
    reload();

    assertThat(orders.findByIdAndRestaurantId(order.id(), restaurant.id()))
        .get()
        .extracting(found -> found.cancellationReason().orElseThrow())
        .isEqualTo(reason);
  }

  @ParameterizedTest
  @EnumSource(Station.class)
  void save_everyStation_isAccepted(Station station) {
    var item = menu.save(aMenuItem(restaurant).withStation(station).build());
    orders.save(anOrder(session).withItem(item, 1).build());

    entities.flush();
  }

  @ParameterizedTest(name = "{1}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          update restaurant set name = ' ' where id = :restaurant | restaurant_name_not_blank
          update restaurant set currency = 'USD' where id = :restaurant | restaurant_fk
          update dining_table set label = '' where restaurant_id = :restaurant | dining_table_label_not_blank
          update menu_item set price_currency = 'USD' where id = :item | menu_item_restaurant_fk
          update menu_item set price_amount = -1 where id = :item | menu_item_price_not_negative
          update menu_item set station = 'ROOF' where id = :item | menu_item_station_known
          update menu_item set name = ' ' where id = :item | menu_item_name_not_blank
          update menu_item set category = ' ' where id = :item | menu_item_category_not_blank
          update table_session set closed_at = opened_at - interval '1 second' where id = :session | table_session_closed_after_opened
          update orders set status = 'CANCELLED' where id = :order | orders_reason_exactly_when_cancelled
          update orders set cancellation_reason = 'PAYMENT_FAILED' where id = :order | orders_reason_exactly_when_cancelled
          update orders set status = 'LOST' where id = :order | orders_status_known
          update orders set total_amount = 0 where id = :order | orders_total_positive
          update orders set total_currency = 'USD' where id = :order | _fk
          update orders set session_id = gen_random_uuid() where id = :order | orders_session_fk
          update order_line set order_id = gen_random_uuid() where order_id = :order | order_line_order_fk
          update order_line set unit_price_currency = 'USD' where order_id = :order | order_line_order_fk
          update order_line set line_number = 1 where order_id = :order | order_line_number_unique
          update order_line set line_number = 51 where order_id = :order and line_number = 1 | order_line_number_in_range
          update order_line set quantity = 100 where order_id = :order | order_line_quantity_in_range
          update order_line set unit_price_amount = -1 where order_id = :order | order_line_price_not_negative
          update order_line set item_name = ' ' where order_id = :order | order_line_item_name_not_blank
          update order_line set station = 'ROOF' where order_id = :order | order_line_station_known
          """)
  void update_rowBreakingARule_isRefusedByTheDatabase(String sql, String constraint) {
    var order = orders.save(anOrder(session).withItem(soup, 1).withItem(beer, 1).build());
    entities.flush();
    var parameters =
        Map.of(
            "restaurant", restaurant.id(),
            "item", soup.id(),
            "session", session.id(),
            "order", order.id());

    assertThatThrownBy(() -> new NamedParameterJdbcTemplate(jdbc).update(sql, parameters))
        .hasMessageContaining(constraint);
  }

  private static void moveTo(Order order, OrderStatus status) {
    switch (status) {
      case AWAITING_PAYMENT -> {}
      case PAID -> order.markPaid(NOW);
      case ACCEPTED -> {
        order.markPaid(NOW);
        order.accept(NOW);
      }
      case READY -> {
        order.markPaid(NOW);
        order.accept(NOW);
        order.markReady(NOW);
      }
      case REJECTED -> {
        order.markPaid(NOW);
        order.reject(NOW);
      }
      case CANCELLED -> order.cancelUnpaid(CancellationReason.PAYMENT_FAILED, NOW);
    }
  }

  /** Writes pending changes and empties the cache, so that reads come from the database. */
  private void reload() {
    entities.flush();
    entities.clear();
  }
}
