package com.tableflow.order.application;

import com.tableflow.order.domain.MenuItem;
import com.tableflow.order.domain.Money;
import com.tableflow.order.domain.Restaurant;
import com.tableflow.order.domain.Station;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The menu of a restaurant: read by its customers, managed by its staff. */
@Service
public class MenuService {

  /** A total order: while the menu is unchanged, pages neither overlap nor skip items. */
  private static final Sort MENU_ORDER = Sort.by("category", "name", "id");

  private final RestaurantRepository restaurants;
  private final MenuItemRepository menu;
  private final Clock clock;

  public MenuService(RestaurantRepository restaurants, MenuItemRepository menu, Clock clock) {
    this.restaurants = restaurants;
    this.menu = menu;
    this.clock = clock;
  }

  /** What staff type in. The currency is the restaurant's, so it is not part of this. */
  public record ItemCommand(
      String name, String description, String category, BigDecimal price, Station station) {}

  @Transactional(readOnly = true)
  public Page<MenuItem> list(UUID restaurantId, int page, int size) {
    return menu.findByRestaurantIdAndArchivedAtIsNull(
        restaurantId, PageRequest.of(page, size, MENU_ORDER));
  }

  @Transactional(readOnly = true)
  public MenuItem get(UUID restaurantId, UUID itemId) {
    return item(restaurantId, itemId);
  }

  @Transactional
  public MenuItem add(UUID restaurantId, ItemCommand command) {
    Restaurant restaurant = restaurant(restaurantId);
    return menu.save(MenuItem.of(UUID.randomUUID(), restaurant, details(restaurant, command)));
  }

  /**
   * Replaces an item.
   *
   * @param version the version the caller read; a later change makes this one fail
   */
  @Transactional
  public MenuItem update(UUID restaurantId, UUID itemId, long version, ItemCommand command) {
    MenuItem item = item(restaurantId, itemId);
    if (item.version() != version) {
      throw new StaleVersionException("Menu item", itemId);
    }
    Restaurant restaurant = restaurant(restaurantId);
    item.update(restaurant, details(restaurant, command));
    return item;
  }

  @Transactional
  public MenuItem setAvailability(UUID restaurantId, UUID itemId, boolean available) {
    MenuItem item = item(restaurantId, itemId);
    if (available) {
      item.markAvailable();
    } else {
      item.markSoldOut();
    }
    return item;
  }

  @Transactional
  public void archive(UUID restaurantId, UUID itemId) {
    item(restaurantId, itemId).archive(clock.instant());
  }

  private MenuItem item(UUID restaurantId, UUID itemId) {
    return menu.findByIdAndRestaurantIdAndArchivedAtIsNull(itemId, restaurantId)
        .orElseThrow(() -> new ResourceNotFoundException("Menu item", itemId));
  }

  private Restaurant restaurant(UUID restaurantId) {
    return restaurants
        .findById(restaurantId)
        .orElseThrow(() -> new ResourceNotFoundException("Restaurant", restaurantId));
  }

  private static MenuItem.Details details(Restaurant restaurant, ItemCommand command) {
    return new MenuItem.Details(
        command.name(),
        command.description(),
        command.category(),
        new Money(command.price(), restaurant.currency()),
        command.station());
  }
}
