package com.tableflow.order.api;

import com.tableflow.order.application.MenuService;
import com.tableflow.order.application.security.StaffPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Menu management for staff. */
@RestController
@RequestMapping("/api/v1/menu/items")
class MenuItemController {

  private final MenuService menu;

  MenuItemController(MenuService menu) {
    this.menu = menu;
  }

  @GetMapping
  @Operation(summary = "Staff: the menu items, one page at a time")
  @ApiResponse(responseCode = "200", description = "A page of items")
  @ApiResponse(responseCode = "400", description = "Invalid page or size")
  @ApiResponse(responseCode = "401", description = "Not signed in")
  @ApiResponse(responseCode = "403", description = "Not staff")
  MenuItemPage list(
      @AuthenticationPrincipal StaffPrincipal staff,
      @RequestParam(defaultValue = "0") @Min(0) @Max(Paging.MAXIMUM_PAGE) int page,
      @RequestParam(defaultValue = Paging.DEFAULT_SIZE) @Min(1) @Max(Paging.MAXIMUM_SIZE)
          int size) {
    return MenuItemPage.of(menu.list(staff.restaurantId(), page, size));
  }

  @GetMapping("/{itemId}")
  @Operation(summary = "Staff: one menu item")
  @ApiResponse(responseCode = "200", description = "The item and its version")
  @ApiResponse(responseCode = "401", description = "Not signed in")
  @ApiResponse(responseCode = "403", description = "Not staff")
  @ApiResponse(responseCode = "404", description = "No such item on your menu")
  MenuItemResponse get(@AuthenticationPrincipal StaffPrincipal staff, @PathVariable UUID itemId) {
    return MenuItemResponse.of(menu.get(staff.restaurantId(), itemId));
  }

  @PostMapping
  @Operation(summary = "Admin: add an item to the menu")
  @ApiResponse(responseCode = "201", description = "Added")
  @ApiResponse(responseCode = "400", description = "Invalid request")
  @ApiResponse(responseCode = "401", description = "Not signed in")
  @ApiResponse(responseCode = "403", description = "Not an administrator")
  @ApiResponse(responseCode = "422", description = "The item breaks a menu rule")
  ResponseEntity<MenuItemResponse> add(
      @AuthenticationPrincipal StaffPrincipal staff,
      @Valid @RequestBody NewMenuItemRequest request) {
    var item = MenuItemResponse.of(menu.add(staff.restaurantId(), request.toCommand()));
    return ResponseEntity.created(URI.create("/api/v1/menu/items/" + item.id())).body(item);
  }

  @PutMapping("/{itemId}")
  @Operation(summary = "Admin: replace a menu item")
  @ApiResponse(responseCode = "200", description = "Updated")
  @ApiResponse(responseCode = "400", description = "Invalid request")
  @ApiResponse(responseCode = "401", description = "Not signed in")
  @ApiResponse(responseCode = "403", description = "Not an administrator")
  @ApiResponse(responseCode = "404", description = "No such item on your menu")
  @ApiResponse(responseCode = "409", description = "Someone changed the item since you read it")
  @ApiResponse(responseCode = "422", description = "The item breaks a menu rule")
  MenuItemResponse update(
      @AuthenticationPrincipal StaffPrincipal staff,
      @PathVariable UUID itemId,
      @Valid @RequestBody UpdateMenuItemRequest request) {
    return MenuItemResponse.of(
        menu.update(staff.restaurantId(), itemId, request.version(), request.toCommand()));
  }

  @PutMapping("/{itemId}/availability")
  @Operation(summary = "Admin or kitchen: mark an item sold out or available again")
  @ApiResponse(responseCode = "200", description = "Updated")
  @ApiResponse(responseCode = "400", description = "Invalid request")
  @ApiResponse(responseCode = "401", description = "Not signed in")
  @ApiResponse(responseCode = "403", description = "Not allowed for your role")
  @ApiResponse(responseCode = "404", description = "No such item on your menu")
  @ApiResponse(responseCode = "409", description = "The item changed at the same moment")
  MenuItemResponse setAvailability(
      @AuthenticationPrincipal StaffPrincipal staff,
      @PathVariable UUID itemId,
      @Valid @RequestBody AvailabilityRequest request) {
    return MenuItemResponse.of(
        menu.setAvailability(staff.restaurantId(), itemId, request.available()));
  }

  @DeleteMapping("/{itemId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @Operation(summary = "Admin: take an item off the menu")
  @ApiResponse(responseCode = "204", description = "Removed")
  @ApiResponse(responseCode = "401", description = "Not signed in")
  @ApiResponse(responseCode = "403", description = "Not an administrator")
  @ApiResponse(responseCode = "404", description = "No such item on your menu")
  @ApiResponse(responseCode = "409", description = "The item changed at the same moment")
  void remove(@AuthenticationPrincipal StaffPrincipal staff, @PathVariable UUID itemId) {
    menu.archive(staff.restaurantId(), itemId);
  }
}
