package com.tableflow.order.domain;

import java.util.Objects;

/** A menu item and how many of it a customer wants. */
public record RequestedItem(MenuItem menuItem, int quantity) {

  static final int MAX_QUANTITY = 99;

  public RequestedItem {
    Objects.requireNonNull(menuItem, "menuItem");
    if (quantity < 1 || quantity > MAX_QUANTITY) {
      throw new BusinessRuleException("The quantity must be between 1 and " + MAX_QUANTITY);
    }
  }
}
