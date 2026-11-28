package com.tableflow.events;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * {@code order.created}, version 1: an order was submitted and awaits payment. Amounts are in the
 * minor unit of the currency (cents).
 *
 * <p>An incomplete or inconsistent event cannot be built, so a consumer never acts on one: a
 * missing number would otherwise be read as zero.
 *
 * @param tableLabel the table as staff name it, when the order was placed
 * @param sessionId the sitting the order belongs to; only its customers may pay for the order
 * @param totalMinorUnits equals the sum of unit price times quantity over the lines
 */
public record OrderCreated(
    UUID orderId,
    UUID tableId,
    String tableLabel,
    UUID sessionId,
    long totalMinorUnits,
    String currency,
    List<Line> lines)
    implements OrderEvent {

  public static final String TYPE = "order.created";
  public static final int VERSION = 1;

  public OrderCreated {
    Objects.requireNonNull(orderId, "orderId");
    Objects.requireNonNull(tableId, "tableId");
    Objects.requireNonNull(sessionId, "sessionId");
    requireText(tableLabel, "tableLabel");
    requireText(currency, "currency");
    lines = List.copyOf(lines);
    if (lines.isEmpty() || totalMinorUnits <= 0) {
      throw new IllegalArgumentException("An order has lines and a total above zero");
    }
    long sum = 0;
    for (Line line : lines) {
      sum = Math.addExact(sum, Math.multiplyExact(line.unitPriceMinorUnits(), line.quantity()));
    }
    if (sum != totalMinorUnits) {
      throw new IllegalArgumentException("The total does not match the lines");
    }
  }

  private static void requireText(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " is required");
    }
  }

  /**
   * One item of the order.
   *
   * @param station where it is prepared: {@code KITCHEN}, {@code BAR} or {@code PASTRY}
   */
  public record Line(
      int lineNumber,
      UUID menuItemId,
      String name,
      long unitPriceMinorUnits,
      int quantity,
      String station) {

    public Line {
      Objects.requireNonNull(menuItemId, "menuItemId");
      requireText(name, "name");
      requireText(station, "station");
      if (lineNumber < 1 || quantity < 1 || unitPriceMinorUnits < 0) {
        throw new IllegalArgumentException(
            "A line needs a number, a quantity above zero and a price of zero or more");
      }
    }
  }
}
