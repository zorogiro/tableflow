package com.tableflow.payment.application;

import com.tableflow.messaging.consumer.NonRetryableEventException;
import java.util.UUID;

/**
 * An order announced again with other facts than its payment was opened for. Retrying cannot settle
 * which is right: someone has to look.
 */
public class ConflictingOrderException extends NonRetryableEventException {

  public ConflictingOrderException(UUID eventId, UUID orderId) {
    super(
        "Event %s contradicts the payment already opened for order %s".formatted(eventId, orderId));
  }
}
