package com.tableflow.events;

import java.util.Objects;
import java.util.UUID;

/**
 * {@code payment.completed}, version 1: an order is paid in full (ADR 0010). The amount is in the
 * minor unit of the currency (cents). No identifier of the card processor travels.
 *
 * <p>An incomplete event cannot be built, so a consumer never acts on one: a missing total would
 * otherwise be read as zero.
 *
 * @param paymentId payment-service's record of the payment
 * @param totalMinorUnits everything paid for the order
 */
public record PaymentCompleted(UUID orderId, UUID paymentId, long totalMinorUnits, String currency)
    implements OrderEvent {

  public static final String TYPE = "payment.completed";
  public static final int VERSION = 1;

  public PaymentCompleted {
    Objects.requireNonNull(orderId, "orderId");
    Objects.requireNonNull(paymentId, "paymentId");
    if (currency == null || currency.isBlank()) {
      throw new IllegalArgumentException("currency is required");
    }
    if (totalMinorUnits <= 0) {
      throw new IllegalArgumentException("A completed payment has a total above zero");
    }
  }
}
