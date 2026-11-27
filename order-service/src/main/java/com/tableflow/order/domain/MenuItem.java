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
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Something a restaurant sells, prepared at one station. */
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

  @Version private Long version;

  protected MenuItem() {}

  private MenuItem(UUID id, UUID restaurantId, Details details) {
    this.id = id;
    this.restaurantId = restaurantId;
    this.name = Require.text(details.name(), 120, "name");
    this.description =
        details.description() == null || details.description().isBlank()
            ? null
            : Require.text(details.description(), 500, "description");
    this.category = Require.text(details.category(), 60, "category");
    this.price = Objects.requireNonNull(details.price(), "price");
    this.station = Objects.requireNonNull(details.station(), "station");
    this.available = true;
  }

  /** What staff enter for a menu item. The description is optional. */
  public record Details(
      String name, String description, String category, Money price, Station station) {}

  public static MenuItem of(UUID id, Restaurant restaurant, Details details) {
    Objects.requireNonNull(id, "id");
    if (!restaurant.currency().equals(details.price().currency())) {
      throw new BusinessRuleException("The price must be in " + restaurant.currency());
    }
    return new MenuItem(id, restaurant.id(), details);
  }

  public void markSoldOut() {
    available = false;
  }

  public void markAvailable() {
    available = true;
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
}
