package com.tableflow.order.api;

import com.tableflow.order.domain.MenuItem;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;

/**
 * One page of the menu. Pages count items, so a category can continue on the next page.
 *
 * @param categories in menu order, each with the items of this page
 */
record MenuResponse(
    List<Category> categories, int page, int size, long totalItems, int totalPages) {

  record Category(String name, List<Item> items) {}

  record Item(UUID id, String name, String description, PriceResponse price, boolean available) {

    private static Item of(MenuItem item) {
      return new Item(
          item.id(),
          item.name(),
          item.description().orElse(null),
          PriceResponse.of(item.price()),
          item.isAvailable());
    }
  }

  static MenuResponse of(Page<MenuItem> page) {
    var categories =
        page.getContent().stream()
            // The page is already sorted; a linked map keeps that order.
            .collect(
                Collectors.groupingBy(
                    MenuItem::category,
                    LinkedHashMap::new,
                    Collectors.mapping(Item::of, Collectors.toList())))
            .entrySet()
            .stream()
            .map(entry -> new Category(entry.getKey(), entry.getValue()))
            .toList();
    return new MenuResponse(
        categories,
        page.getNumber(),
        page.getSize(),
        page.getTotalElements(),
        page.getTotalPages());
  }
}
