package com.tableflow.order.domain;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * One item of an order, with the name, price and station copied from the menu when the order was
 * placed. Later menu changes do not alter it.
 */
@Entity
@Table(name = "order_line")
public class OrderLine {

  @Id private UUID id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "order_id", nullable = false, updatable = false)
  private Order order;

  @Column(name = "restaurant_id", nullable = false, updatable = false)
  private UUID restaurantId;

  @Column(name = "line_number", nullable = false, updatable = false)
  private int lineNumber;

  @Column(name = "menu_item_id", nullable = false, updatable = false)
  private UUID menuItemId;

  @Column(name = "item_name", nullable = false, updatable = false, length = 120)
  private String itemName;

  @Embedded
  @AttributeOverride(
      name = "amount",
      column =
          @Column(
              name = "unit_price_amount",
              nullable = false,
              updatable = false,
              precision = 12,
              scale = 2))
  @AttributeOverride(
      name = "currency",
      column =
          @Column(name = "unit_price_currency", nullable = false, updatable = false, length = 3))
  private Money unitPrice;

  @Column(nullable = false, updatable = false)
  private int quantity;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, updatable = false, length = 20)
  private Station station;

  protected OrderLine() {}

  OrderLine(Order order, int lineNumber, RequestedItem requested) {
    MenuItem item = requested.menuItem();
    this.id = UUID.randomUUID();
    this.order = order;
    this.restaurantId = order.restaurantId();
    this.lineNumber = lineNumber;
    this.menuItemId = item.id();
    this.itemName = item.name();
    this.unitPrice = item.price();
    this.quantity = requested.quantity();
    this.station = item.station();
  }

  public Money subtotal() {
    return unitPrice.times(quantity);
  }

  public UUID id() {
    return id;
  }

  public int lineNumber() {
    return lineNumber;
  }

  public UUID menuItemId() {
    return menuItemId;
  }

  public String itemName() {
    return itemName;
  }

  public Money unitPrice() {
    return unitPrice;
  }

  public int quantity() {
    return quantity;
  }

  public Station station() {
    return station;
  }
}
