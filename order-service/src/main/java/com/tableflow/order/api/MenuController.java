package com.tableflow.order.api;

import com.tableflow.order.application.MenuService;
import com.tableflow.order.application.security.CustomerPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The menu as customers see it. */
@RestController
@RequestMapping("/api/v1/menu")
class MenuController {

  private final MenuService menu;

  MenuController(MenuService menu) {
    this.menu = menu;
  }

  @GetMapping
  @Operation(summary = "Customer: the menu, grouped by category, one page of items at a time")
  @ApiResponse(responseCode = "200", description = "Items by category; sold-out ones are marked")
  @ApiResponse(responseCode = "400", description = "Invalid page or size")
  @ApiResponse(responseCode = "401", description = "Missing, invalid, expired or closed token")
  @ApiResponse(responseCode = "403", description = "Not a customer")
  MenuResponse menu(
      @AuthenticationPrincipal CustomerPrincipal customer,
      @RequestParam(defaultValue = "0") @Min(0) @Max(Paging.MAXIMUM_PAGE) int page,
      @RequestParam(defaultValue = Paging.DEFAULT_SIZE) @Min(1) @Max(Paging.MAXIMUM_SIZE)
          int size) {
    return MenuResponse.of(menu.list(customer.restaurantId(), page, size));
  }
}
