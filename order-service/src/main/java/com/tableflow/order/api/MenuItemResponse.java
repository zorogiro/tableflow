package com.tableflow.order.api;

import com.tableflow.order.domain.MenuItem;
import com.tableflow.order.domain.Station;
import java.util.UUID;

/** A menu item as staff see it. Send {@code version} back with an update. */
record MenuItemResponse(
    UUID id,
    String name,
    String description,
    String category,
    PriceResponse price,
    Station station,
    boolean available,
    long version) {

  static MenuItemResponse of(MenuItem item) {
    return new MenuItemResponse(
        item.id(),
        item.name(),
        item.description().orElse(null),
        item.category(),
        PriceResponse.of(item.price()),
        item.station(),
        item.isAvailable(),
        item.version());
  }
}
