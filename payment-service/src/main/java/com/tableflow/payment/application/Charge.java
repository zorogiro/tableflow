package com.tableflow.payment.application;

import com.tableflow.payment.domain.Money;
import java.util.Objects;
import java.util.UUID;

/**
 * Money to be taken from one customer.
 *
 * @param shareId the part of the bill being paid; the same share is always the same charge
 * @param amount computed by this service from the order, never received from a client
 */
public record Charge(UUID shareId, UUID restaurantId, UUID orderId, Money amount) {

  public Charge {
    Objects.requireNonNull(shareId, "shareId");
    Objects.requireNonNull(restaurantId, "restaurantId");
    Objects.requireNonNull(orderId, "orderId");
    Objects.requireNonNull(amount, "amount");
    if (amount.minorUnits() == 0) {
      throw new IllegalArgumentException("A charge is above zero");
    }
  }
}
