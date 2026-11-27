package com.tableflow.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.Objects;
import java.util.UUID;

/** A table in a restaurant, identified to staff by its label. */
@Entity
@Table(name = "dining_table")
public class DiningTable {

  @Id private UUID id;

  @Column(name = "restaurant_id", nullable = false, updatable = false)
  private UUID restaurantId;

  @Column(nullable = false, length = 40)
  private String label;

  @Version private Long version;

  protected DiningTable() {}

  private DiningTable(UUID id, UUID restaurantId, String label) {
    this.id = id;
    this.restaurantId = restaurantId;
    this.label = label;
  }

  public static DiningTable of(UUID id, Restaurant restaurant, String label) {
    Objects.requireNonNull(id, "id");
    return new DiningTable(id, restaurant.id(), Require.text(label, 40, "label"));
  }

  public UUID id() {
    return id;
  }

  public UUID restaurantId() {
    return restaurantId;
  }

  public String label() {
    return label;
  }
}
