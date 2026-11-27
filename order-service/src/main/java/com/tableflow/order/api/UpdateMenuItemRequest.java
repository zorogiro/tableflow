package com.tableflow.order.api;

import com.tableflow.order.application.MenuService;
import com.tableflow.order.domain.Station;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/** The whole item, plus the version it was read at. */
record UpdateMenuItemRequest(
    @NotNull @PositiveOrZero Long version,
    @NotBlank @Size(max = 120) @Pattern(regexp = TextRules.LINE) String name,
    @Size(max = 500) @Pattern(regexp = TextRules.TEXT) String description,
    @NotBlank @Size(max = 60) @Pattern(regexp = TextRules.LINE) String category,
    @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal price,
    @NotNull Station station) {

  MenuService.ItemCommand toCommand() {
    return new MenuService.ItemCommand(name, description, category, price, station);
  }
}
