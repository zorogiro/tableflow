package com.tableflow.order.domain;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Something a restaurant sells, prepared at one station. An item is never deleted: archiving
 * removes it from the menu while past orders keep referring to it.
 */
@Entity
@Table(name = "menu_item")
public class MenuItem {

  @Id private UUID id;

  @Column(name = "restaurant_id", nullable = false, updatable = false)
  private UUID restaurantId;

  @Column(nullable = false, length = 120)
  private String name;

  @Column(length = 500)
  private String description;

  @Column(nullable = false, length = 60)
  private String category;

  @Embedded
  @AttributeOverride(
      name = "amount",
      column = @Column(name = "price_amount", nullable = false, precision = 12, scale = 2))
  @AttributeOverride(
      name = "currency",
      column = @Column(name = "price_currency", nullable = false, length = 3))
  private Money price;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private Station station;

  @Column(nullable = false)
  private boolean available;

  @Column(name = "archived_at")
  private Instant archivedAt;

  @Version private Long version;

  protected MenuItem() {}

  private MenuItem(UUID id, UUID restaurantId, Details details) {
    this.id = id;
    this.restaurantId = restaurantId;
    this.available = true;
    apply(details);
  }

  /** What staff enter for a menu item. The description is optional. */
  public record Details(
      String name, String description, String category, Money price, Station station) {}

  public static MenuItem of(UUID id, Restaurant restaurant, Details details) {
    Objects.requireNonNull(id, "id");
    requireCurrency(restaurant, details);
    return new MenuItem(id, restaurant.id(), details);
  }

  /** Replaces what staff entered. Orders already placed keep the earlier name and price. */
  public void update(Restaurant restaurant, Details details) {
    requireNotArchived();
    if (!restaurant.id().equals(restaurantId)) {
      throw new BusinessRuleException("The item belongs to another restaurant");
    }
    requireCurrency(restaurant, details);
    apply(details);
  }

  public void markSoldOut() {
    requireNotArchived();
    available = false;
  }

  public void markAvailable() {
    requireNotArchived();
    available = true;
  }

  /** Takes the item off the menu for good. */
  public void archive(Instant now) {
    requireNotArchived();
    archivedAt = Require.time(now);
    available = false;
  }

  private void apply(Details details) {
    // Everything is checked before anything changes.
    String newName = Require.text(details.name(), 120, "name");
    String newDescription =
        details.description() == null || details.description().isBlank()
            ? null
            : Require.text(details.description(), 500, "description");
    String newCategory = Require.text(details.category(), 60, "category");
    Money newPrice = Objects.requireNonNull(details.price(), "price");
    Station newStation = Objects.requireNonNull(details.station(), "station");
    name = newName;
    description = newDescription;
    category = newCategory;
    price = newPrice;
    station = newStation;
  }

  private static void requireCurrency(Restaurant restaurant, Details details) {
    if (!restaurant.currency().equals(details.price().currency())) {
      throw new BusinessRuleException("The price must be in " + restaurant.currency());
    }
  }

  private void requireNotArchived() {
    if (archivedAt != null) {
      throw new IllegalStateTransitionException("Menu item", id, "archived");
    }
  }

  public UUID id() {
    return id;
  }

  public UUID restaurantId() {
    return restaurantId;
  }

  public String name() {
    return name;
  }

  public Optional<String> description() {
    return Optional.ofNullable(description);
  }

  public String category() {
    return category;
  }

  public Money price() {
    return price;
  }

  public Station station() {
    return station;
  }

  public boolean isAvailable() {
    return available;
  }

  public Optional<Instant> archivedAt() {
    return Optional.ofNullable(archivedAt);
  }

  /** Changes with every saved modification. Null until the item is first saved. */
  public Long version() {
    return version;
  }
}
