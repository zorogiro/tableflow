package com.tableflow.payment.application;

import com.tableflow.events.EventEnvelope;
import com.tableflow.events.OrderEvent;
import com.tableflow.events.PaymentCompleted;
import com.tableflow.events.PaymentFailed;
import com.tableflow.payment.domain.Payment;
import java.util.UUID;

/** Translates payments into the event contract of the other services. */
final class PaymentEvents {

  private PaymentEvents() {}

  static EventEnvelope<PaymentCompleted> completed(Payment payment) {
    var payload =
        new PaymentCompleted(
            payment.orderId(),
            payment.id(),
            payment.total().minorUnits(),
            payment.total().currency().getCurrencyCode());
    return envelope(payment, PaymentCompleted.TYPE, PaymentCompleted.VERSION, payload);
  }

  static EventEnvelope<PaymentFailed> failed(Payment payment, String reason) {
    var payload = new PaymentFailed(payment.orderId(), payment.id(), reason);
    return envelope(payment, PaymentFailed.TYPE, PaymentFailed.VERSION, payload);
  }

  /** It occurred when the payment last changed. */
  private static <T extends OrderEvent> EventEnvelope<T> envelope(
      Payment payment, String type, int version, T payload) {
    return new EventEnvelope<>(
        UUID.randomUUID(),
        type,
        version,
        payment.updatedAt(),
        payment.restaurantId(),
        payment.orderId(),
        payload);
  }
}
