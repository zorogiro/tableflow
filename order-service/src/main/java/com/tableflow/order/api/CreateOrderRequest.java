package com.tableflow.order.api;

import com.tableflow.order.application.NewOrder;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** What to order. Anything else a client sends, such as a price, is ignored. */
record CreateOrderRequest(@NotEmpty @Size(max = 50) List<@NotNull @Valid Item> items) {

  record Item(@NotNull UUID menuItemId, @NotNull @Min(1) @Max(99) Integer quantity) {}

  NewOrder toNewOrder() {
    return new NewOrder(
        items.stream().map(item -> new NewOrder.Item(item.menuItemId(), item.quantity())).toList());
  }
}
