package com.tableflow.payment.infrastructure.messaging;

import com.tableflow.events.EventEnvelope;
import com.tableflow.events.OrderCreated;
import com.tableflow.messaging.consumer.EventReader;
import com.tableflow.messaging.consumer.UnreadableEventException;
import com.tableflow.payment.application.OrderToPay;
import com.tableflow.payment.application.PaymentOpening;
import com.tableflow.payment.domain.DomainException;
import com.tableflow.payment.domain.Money;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code order.created}. The offset is committed only after the payment's transaction has
 * committed, so a crash in between delivers the event again, and it is then ignored.
 */
@Component
class OrderCreatedListener {

  private final EventReader events;
  private final PaymentOpening payments;

  OrderCreatedListener(EventReader events, PaymentOpening payments) {
    this.events = events;
    this.payments = payments;
  }

  @KafkaListener(topics = OrderCreated.TYPE)
  void on(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
    EventEnvelope<OrderCreated> event =
        events.read(
            record.key(),
            record.value(),
            OrderCreated.TYPE,
            OrderCreated.VERSION,
            OrderCreated.class);
    try (var order = MDC.putCloseable("orderId", event.correlationId().toString());
        var restaurant = MDC.putCloseable("restaurantId", event.restaurantId().toString())) {
      payments.open(toPay(event));
    }
    acknowledgment.acknowledge();
  }

  private static OrderToPay toPay(EventEnvelope<OrderCreated> event) {
    OrderCreated order = event.payload();
    try {
      return new OrderToPay(
          event.eventId(),
          event.restaurantId(),
          order.orderId(),
          order.tableId(),
          order.sessionId(),
          Money.of(order.totalMinorUnits(), order.currency()));
    } catch (DomainException e) {
      throw new UnreadableEventException("Event %s: %s".formatted(event.eventId(), e.getMessage()));
    }
  }
}
