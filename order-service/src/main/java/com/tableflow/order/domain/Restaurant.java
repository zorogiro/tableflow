package com.tableflow.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;

/** The tenant. Its ID is the {@code restaurantId} carried by everything it owns. */
@Entity
@Table(name = "restaurant")
public class Restaurant {

  @Id private UUID id;

  @Column(nullable = false, length = 120)
  private String name;

  @Column(nullable = false, updatable = false, length = 3)
  private Currency currency;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Version private Long version;

  protected Restaurant() {}

  private Restaurant(UUID id, String name, Currency currency, Instant createdAt) {
    this.id = id;
    this.name = name;
    this.currency = currency;
    this.createdAt = createdAt;
  }

  public static Restaurant register(UUID id, String name, Currency currency, Instant now) {
    Objects.requireNonNull(id, "id");
    // Rejects currencies Money cannot represent.
    Money.zero(currency);
    return new Restaurant(id, Require.text(name, 120, "name"), currency, Require.time(now));
  }

  public UUID id() {
    return id;
  }

  public String name() {
    return name;
  }

  public Currency currency() {
    return currency;
  }

  public Instant createdAt() {
    return createdAt;
  }
}
