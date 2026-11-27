package com.tableflow.order.domain;

import static com.tableflow.order.domain.Fixtures.EUR;
import static com.tableflow.order.domain.Fixtures.NOW;
import static com.tableflow.order.domain.Fixtures.aMenuItem;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static com.tableflow.order.domain.Fixtures.anOpenSession;
import static com.tableflow.order.domain.Fixtures.anOrder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OrderTest {

  private final Restaurant restaurant = aRestaurant();
  private final TableSession session = anOpenSession(aTable(restaurant));
  private final MenuItem soup = aMenuItem(restaurant).withPrice("6.50").build();
  private final MenuItem beer =
      aMenuItem(restaurant).withName("Beer").withPrice("4.35").withStation(Station.BAR).build();

  @Test
  void place_openSession_computesTheTotalFromMenuPrices() {
    var order = anOrder(session).withItem(soup, 2).withItem(beer, 3).build();

    assertThat(order.total()).isEqualTo(Money.of("26.05", EUR));
    assertThat(order.status()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
    assertThat(order.cancellationReason()).isEmpty();
    assertThat(order.restaurantId()).isEqualTo(restaurant.id());
    assertThat(order.tableId()).isEqualTo(session.tableId());
    assertThat(order.sessionId()).isEqualTo(session.id());
    assertThat(order.createdAt()).isEqualTo(NOW);
    assertThat(order.updatedAt()).isEqualTo(NOW);
  }

  @Test
  void place_items_copiesNamePriceAndStationOntoNumberedLines() {
    var order = anOrder(session).withItem(soup, 2).withItem(beer, 1).build();

    assertThat(order.lines()).extracting(OrderLine::lineNumber).containsExactly(1, 2);
    assertThat(order.lines().get(1))
        .satisfies(
            line -> {
              assertThat(line.id()).isNotNull();
              assertThat(line.menuItemId()).isEqualTo(beer.id());
              assertThat(line.itemName()).isEqualTo("Beer");
              assertThat(line.unitPrice()).isEqualTo(Money.of("4.35", EUR));
              assertThat(line.quantity()).isEqualTo(1);
              assertThat(line.station()).isEqualTo(Station.BAR);
              assertThat(line.subtotal()).isEqualTo(Money.of("4.35", EUR));
            });
  }

  @Test
  void lines_returnedList_cannotBeModified() {
    var order = anOrder(session).withItem(soup, 1).build();

    assertThatThrownBy(() -> order.lines().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void place_closedSession_isRejected() {
    session.close(NOW);
    var builder = anOrder(session).withItem(soup, 1);

    assertThatThrownBy(builder::build)
        .isInstanceOf(BusinessRuleException.class)
        .hasMessageContaining("closed");
  }

  @Test
  void place_noItems_isRejected() {
    var builder = anOrder(session);

    assertThatThrownBy(builder::build).isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void place_moreThanFiftyLines_isRejected() {
    var items = distinctItems(51);

    assertThatThrownBy(() -> Order.place(UUID.randomUUID(), session, items, NOW))
        .isInstanceOf(BusinessRuleException.class)
        .hasMessageContaining("50");
  }

  @Test
  void place_fiftyLines_isAccepted() {
    var order = Order.place(UUID.randomUUID(), session, distinctItems(50), NOW);

    assertThat(order.lines()).hasSize(50);
  }

  @Test
  void place_sameItemListedTwice_isRejected() {
    var builder = anOrder(session).withItem(soup, 1).withItem(soup, 2);

    assertThatThrownBy(builder::build)
        .isInstanceOf(BusinessRuleException.class)
        .hasMessageContaining("once");
  }

  @Test
  void place_onlyFreeItems_isRejected() {
    var water = aMenuItem(restaurant).withPrice("0").build();
    var builder = anOrder(session).withItem(water, 2);

    assertThatThrownBy(builder::build)
        .isInstanceOf(BusinessRuleException.class)
        .hasMessageContaining("more than zero");
  }

  @Test
  void place_freeItemWithAPaidOne_isAccepted() {
    var water = aMenuItem(restaurant).withPrice("0").build();

    var order = anOrder(session).withItem(water, 1).withItem(soup, 1).build();

    assertThat(order.total()).isEqualTo(Money.of("6.50", EUR));
  }

  @Test
  void place_timeFinerThanMicroseconds_isTruncatedAsTheDatabaseWouldStoreIt() {
    var order =
        Order.place(
            UUID.randomUUID(),
            session,
            List.of(new RequestedItem(soup, 1)),
            NOW.plusNanos(1_234_567));

    assertThat(order.createdAt()).isEqualTo(NOW.plusNanos(1_234_000));
  }

  @Test
  void place_itemOfAnotherRestaurant_isRejected() {
    var foreign = aMenuItem(aRestaurant()).build();
    var builder = anOrder(session).withItem(foreign, 1);

    assertThatThrownBy(builder::build)
        .isInstanceOf(BusinessRuleException.class)
        .hasMessageStartingWith("Unknown menu item");
  }

  @Test
  void place_soldOutItem_isRejected() {
    soup.markSoldOut();
    var builder = anOrder(session).withItem(soup, 1);

    assertThatThrownBy(builder::build)
        .isInstanceOf(BusinessRuleException.class)
        .hasMessageContaining("not available");
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1, 100})
  void requestedItem_quantityOutOfRange_isRejected(int quantity) {
    assertThatThrownBy(() -> new RequestedItem(soup, quantity))
        .isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void requestedItem_largestQuantity_isAccepted() {
    var order = Order.place(UUID.randomUUID(), session, List.of(new RequestedItem(soup, 99)), NOW);

    assertThat(order.total()).isEqualTo(Money.of("643.50", EUR));
  }

  private List<RequestedItem> distinctItems(int count) {
    return Stream.generate(() -> new RequestedItem(aMenuItem(restaurant).build(), 1))
        .limit(count)
        .toList();
  }
}
