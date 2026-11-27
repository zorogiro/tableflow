package com.tableflow.order.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

/**
 * Test data builders (docs/testing.md). Identifiers are random, so tests do not collide in a reused
 * database; time is fixed.
 */
public final class Fixtures {

  public static final Instant NOW = Instant.parse("2026-11-27T12:00:00Z");
  public static final Currency EUR = Currency.getInstance("EUR");

  private Fixtures() {}

  public static Restaurant aRestaurant() {
    return Restaurant.register(UUID.randomUUID(), "Chez Test", EUR, NOW);
  }

  public static DiningTable aTable(Restaurant restaurant) {
    return DiningTable.of(UUID.randomUUID(), restaurant, "T-" + UUID.randomUUID());
  }

  public static TableSession anOpenSession(DiningTable table) {
    return TableSession.open(UUID.randomUUID(), table, NOW);
  }

  public static MenuItemBuilder aMenuItem(Restaurant restaurant) {
    return new MenuItemBuilder(restaurant);
  }

  public static OrderBuilder anOrder(TableSession session) {
    return new OrderBuilder(session);
  }

  public static final class MenuItemBuilder {

    private final Restaurant restaurant;
    private String name = "Soup";
    private String description = "Of the day";
    private String category = "Starters";
    private String price = "6.50";
    private Station station = Station.KITCHEN;

    private MenuItemBuilder(Restaurant restaurant) {
      this.restaurant = restaurant;
    }

    public MenuItemBuilder withName(String value) {
      name = value;
      return this;
    }

    public MenuItemBuilder withDescription(String value) {
      description = value;
      return this;
    }

    public MenuItemBuilder withCategory(String value) {
      category = value;
      return this;
    }

    public MenuItemBuilder withPrice(String value) {
      price = value;
      return this;
    }

    public MenuItemBuilder withStation(Station value) {
      station = value;
      return this;
    }

    public MenuItem build() {
      var details =
          new MenuItem.Details(
              name, description, category, Money.of(price, restaurant.currency()), station);
      return MenuItem.of(UUID.randomUUID(), restaurant, details);
    }
  }

  public static final class OrderBuilder {

    private final TableSession session;
    private final List<RequestedItem> items = new ArrayList<>();

    private OrderBuilder(TableSession session) {
      this.session = session;
    }

    public OrderBuilder withItem(MenuItem item, int quantity) {
      items.add(new RequestedItem(item, quantity));
      return this;
    }

    public Order build() {
      return Order.place(UUID.randomUUID(), session, items, NOW);
    }
  }
}
