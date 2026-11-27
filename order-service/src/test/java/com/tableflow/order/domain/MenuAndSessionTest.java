package com.tableflow.order.domain;

import static com.tableflow.order.domain.Fixtures.EUR;
import static com.tableflow.order.domain.Fixtures.NOW;
import static com.tableflow.order.domain.Fixtures.aMenuItem;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static com.tableflow.order.domain.Fixtures.anOpenSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MenuAndSessionTest {

  private final Restaurant restaurant = aRestaurant();

  @Test
  void register_validRestaurant_keepsItsData() {
    var id = UUID.randomUUID();

    var registered = Restaurant.register(id, "  Le Bar  ", EUR, NOW);

    assertThat(registered.id()).isEqualTo(id);
    assertThat(registered.name()).isEqualTo("Le Bar");
    assertThat(registered.currency()).isEqualTo(EUR);
    assertThat(registered.createdAt()).isEqualTo(NOW);
  }

  @Test
  void register_unsupportedCurrency_isRejected() {
    var yen = Currency.getInstance("JPY");

    assertThatThrownBy(() -> Restaurant.register(UUID.randomUUID(), "Bar", yen, NOW))
        .isInstanceOf(BusinessRuleException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "   "})
  void table_blankLabel_isRejected(String label) {
    assertThatThrownBy(() -> DiningTable.of(UUID.randomUUID(), restaurant, label))
        .isInstanceOf(BusinessRuleException.class)
        .hasMessageContaining("label");
  }

  @Test
  void table_labelWithANulCharacter_isRejected() {
    assertThatThrownBy(() -> DiningTable.of(UUID.randomUUID(), restaurant, "a\0b"))
        .isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void table_tooLongLabel_isRejected() {
    var label = "x".repeat(41);

    assertThatThrownBy(() -> DiningTable.of(UUID.randomUUID(), restaurant, label))
        .isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void table_created_belongsToItsRestaurant() {
    var table = DiningTable.of(UUID.randomUUID(), restaurant, "12");

    assertThat(table.restaurantId()).isEqualTo(restaurant.id());
    assertThat(table.label()).isEqualTo("12");
  }

  @Test
  void menuItem_created_isAvailableAndBelongsToItsRestaurant() {
    var item = aMenuItem(restaurant).withStation(Station.BAR).build();

    assertThat(item.isAvailable()).isTrue();
    assertThat(item.restaurantId()).isEqualTo(restaurant.id());
    assertThat(item.name()).isEqualTo("Soup");
    assertThat(item.category()).isEqualTo("Starters");
    assertThat(item.description()).contains("Of the day");
    assertThat(item.station()).isEqualTo(Station.BAR);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "  "})
  void menuItem_blankDescription_isStoredAsAbsent(String description) {
    assertThat(aMenuItem(restaurant).withDescription(description).build().description()).isEmpty();
  }

  @Test
  void menuItem_noDescription_isAccepted() {
    assertThat(aMenuItem(restaurant).withDescription(null).build().description()).isEmpty();
  }

  @Test
  void menuItem_priceInAnotherCurrency_isRejected() {
    var price = Money.of("5", Currency.getInstance("USD"));
    var details = new MenuItem.Details("Tea", null, "Drinks", price, Station.BAR);

    assertThatThrownBy(() -> MenuItem.of(UUID.randomUUID(), restaurant, details))
        .isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void menuItem_soldOutThenRestocked_changesAvailability() {
    var item = aMenuItem(restaurant).build();

    item.markSoldOut();
    assertThat(item.isAvailable()).isFalse();

    item.markAvailable();
    assertThat(item.isAvailable()).isTrue();
  }

  @Test
  void update_newDetails_replacesEverythingStaffEntered() {
    var item = aMenuItem(restaurant).build();

    item.update(
        restaurant,
        new MenuItem.Details("Tart", null, "Desserts", Money.of("5", EUR), Station.PASTRY));

    assertThat(item.name()).isEqualTo("Tart");
    assertThat(item.description()).isEmpty();
    assertThat(item.category()).isEqualTo("Desserts");
    assertThat(item.price()).isEqualTo(Money.of("5", EUR));
    assertThat(item.station()).isEqualTo(Station.PASTRY);
  }

  @Test
  void update_oneInvalidField_changesNothing() {
    var item = aMenuItem(restaurant).build();
    var invalid = new MenuItem.Details("Tart", null, " ", Money.of("5", EUR), Station.PASTRY);

    assertThatThrownBy(() -> item.update(restaurant, invalid))
        .isInstanceOf(BusinessRuleException.class);
    assertThat(item.name()).isEqualTo("Soup");
  }

  @Test
  void update_throughAnotherRestaurantOrCurrency_isRejected() {
    var item = aMenuItem(restaurant).build();
    var euros = new MenuItem.Details("Tart", null, "D", Money.of("5", EUR), Station.PASTRY);
    var dollars =
        new MenuItem.Details(
            "Tart", null, "D", Money.of("5", Currency.getInstance("USD")), Station.PASTRY);
    var stranger = aRestaurant();

    assertThatThrownBy(() -> item.update(stranger, euros))
        .isInstanceOf(BusinessRuleException.class);
    assertThatThrownBy(() -> item.update(restaurant, dollars))
        .isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void archive_item_takesItOffTheMenuForGood() {
    var item = aMenuItem(restaurant).build();
    assertThat(item.archivedAt()).isEmpty();

    item.archive(NOW);

    assertThat(item.archivedAt()).contains(NOW);
    assertThat(item.isAvailable()).isFalse();
    var details = new MenuItem.Details("Tart", null, "D", Money.of("5", EUR), Station.PASTRY);
    assertThatThrownBy(item::markAvailable).isInstanceOf(IllegalStateTransitionException.class);
    assertThatThrownBy(item::markSoldOut).isInstanceOf(IllegalStateTransitionException.class);
    assertThatThrownBy(() -> item.archive(NOW)).isInstanceOf(IllegalStateTransitionException.class);
    assertThatThrownBy(() -> item.update(restaurant, details))
        .isInstanceOf(IllegalStateTransitionException.class);
  }

  @Test
  void open_table_createsAnOpenSessionOfThatTable() {
    var table = aTable(restaurant);

    var session = anOpenSession(table);

    assertThat(session.isOpen()).isTrue();
    assertThat(session.tableId()).isEqualTo(table.id());
    assertThat(session.restaurantId()).isEqualTo(restaurant.id());
    assertThat(session.openedAt()).isEqualTo(NOW);
    assertThat(session.closedAt()).isEmpty();
  }

  @Test
  void close_openSession_recordsTheTime() {
    var session = anOpenSession(aTable(restaurant));

    session.close(NOW.plusSeconds(60));

    assertThat(session.isOpen()).isFalse();
    assertThat(session.closedAt()).contains(NOW.plusSeconds(60));
  }

  @Test
  void close_beforeTheSessionOpened_isRejected() {
    var session = anOpenSession(aTable(restaurant));

    assertThatThrownBy(() -> session.close(NOW.minusSeconds(1)))
        .isInstanceOf(BusinessRuleException.class);
    assertThat(session.isOpen()).isTrue();
  }

  @Test
  void close_closedSession_isAnIllegalTransition() {
    var session = anOpenSession(aTable(restaurant));
    session.close(NOW);

    assertThatThrownBy(() -> session.close(NOW.plusSeconds(1)))
        .isInstanceOf(IllegalStateTransitionException.class);
    assertThat(session.closedAt()).contains(NOW);
  }
}
