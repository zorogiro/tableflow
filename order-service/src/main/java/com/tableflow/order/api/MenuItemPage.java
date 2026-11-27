package com.tableflow.order.api;

import com.tableflow.order.domain.MenuItem;
import java.util.List;
import org.springframework.data.domain.Page;

record MenuItemPage(
    List<MenuItemResponse> items, int page, int size, long totalItems, int totalPages) {

  static MenuItemPage of(Page<MenuItem> page) {
    return new MenuItemPage(
        page.getContent().stream().map(MenuItemResponse::of).toList(),
        page.getNumber(),
        page.getSize(),
        page.getTotalElements(),
        page.getTotalPages());
  }
}
