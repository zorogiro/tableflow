package com.tableflow.events;

import java.util.Objects;
import java.util.UUID;

/**
 * {@code payment.failed}, version 1: the payment of a whole order failed for good (ADR 0010). A
 * declined card that the customer can try again is not such a failure and is never published.
 *
 * @param paymentId payment-service's record of the payment
 * @param reason why, as a code. Text rather than an enum: reasons added later must not make an
 *     older consumer reject the event.
 */
public record PaymentFailed(UUID orderId, UUID paymentId, String reason) implements OrderEvent {

  public static final String TYPE = "payment.failed";
  public static final int VERSION = 1;

  /** The card processor cancelled the payment of the whole order. */
  public static final String CANCELLED_AT_PROVIDER = "CANCELLED_AT_PROVIDER";

  public PaymentFailed {
    Objects.requireNonNull(orderId, "orderId");
    Objects.requireNonNull(paymentId, "paymentId");
    if (reason == null || reason.isBlank()) {
      throw new IllegalArgumentException("reason is required");
    }
  }
}
