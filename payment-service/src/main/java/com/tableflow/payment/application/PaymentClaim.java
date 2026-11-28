package com.tableflow.payment.application;

import java.util.Objects;
import java.util.UUID;

/**
 * What a charge at the card processor says it pays, as its metadata tells. Not yet checked against
 * any payment.
 *
 * @param shareId the part of the bill, or null where the charge names none
 */
public record PaymentClaim(UUID restaurantId, UUID orderId, UUID shareId) {

  public PaymentClaim {
    Objects.requireNonNull(restaurantId, "restaurantId");
    Objects.requireNonNull(orderId, "orderId");
  }
}
