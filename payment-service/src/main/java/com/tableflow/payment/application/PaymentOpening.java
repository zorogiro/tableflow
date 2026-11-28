package com.tableflow.payment.application;

import com.tableflow.events.OrderCreated;
import com.tableflow.messaging.consumer.ProcessedEvents;
import com.tableflow.payment.domain.Payment;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Opens the payment of each submitted order, once. */
@Service
public class PaymentOpening {

  private static final Logger log = LoggerFactory.getLogger(PaymentOpening.class);

  private final PaymentRepository payments;
  private final ProcessedEvents processedEvents;
  private final Clock clock;

  public PaymentOpening(PaymentRepository payments, ProcessedEvents processedEvents, Clock clock) {
    this.payments = payments;
    this.processedEvents = processedEvents;
    this.clock = clock;
  }

  /**
   * The event is recorded and the payment opened in one transaction: both happen, or neither does
   * and the event is delivered again.
   *
   * @throws ConflictingOrderException if the order already has a payment for other facts
   */
  @Transactional
  public void open(OrderToPay order) {
    if (!processedEvents.markProcessed(order.eventId(), OrderCreated.TYPE)) {
      log.info("Event {} was processed before", order.eventId());
      return;
    }
    payments
        .findByOrder(order.restaurantId(), order.orderId())
        .ifPresentOrElse(
            existing -> requireSameFacts(existing, order),
            () -> {
              var payment =
                  payments.save(
                      Payment.open(
                          UUID.randomUUID(),
                          order.restaurantId(),
                          order.orderId(),
                          order.tableId(),
                          order.sessionId(),
                          order.total(),
                          clock.instant()));
              // Not committed yet: the unique key can still refuse it.
              log.info("Opening payment {} for order {}", payment.id(), order.orderId());
            });
  }

  /** Announced a second time under a new event ID: harmless if nothing differs. */
  private static void requireSameFacts(Payment existing, OrderToPay order) {
    if (!existing.isFor(order.tableId(), order.sessionId(), order.total())) {
      throw new ConflictingOrderException(order.eventId(), order.orderId());
    }
    log.info("Order {} already has its payment", order.orderId());
  }
}
