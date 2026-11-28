package com.tableflow.payment.application;

import com.tableflow.events.PaymentFailed;
import com.tableflow.messaging.outbox.Outbox;
import com.tableflow.payment.domain.Payment;
import com.tableflow.payment.domain.SettlementOutcome;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Applies the card processor's news to a payment, once (ADR 0010, ADR 0013). The payment of the
 * order is locked first, so that two pieces of news about one order are handled one after the
 * other.
 */
@Service
public class PaymentSettlement {

  private static final Logger log = LoggerFactory.getLogger(PaymentSettlement.class);

  private final PaymentRepository payments;
  private final ProcessedWebhooks webhooks;
  private final Outbox outbox;
  private final Clock clock;

  public PaymentSettlement(
      PaymentRepository payments, ProcessedWebhooks webhooks, Outbox outbox, Clock clock) {
    this.payments = payments;
    this.webhooks = webhooks;
    this.outbox = outbox;
    this.clock = clock;
  }

  /**
   * The record, the change and the event are written in one transaction: all of them, or none, and
   * the processor delivers the news again.
   *
   * @param requestId the request that brought the news, for following it through the logs, or null
   */
  @Transactional
  public void settle(ProviderNotification news, String requestId) {
    Optional<Payment> payment =
        news.claim().flatMap(claim -> payments.lockByOrder(claim.restaurantId(), claim.orderId()));
    SettlementOutcome outcome =
        payment.map(found -> assess(found, news)).orElse(SettlementOutcome.UNMATCHED);
    Instant now = clock.instant();
    // Recorded before anything changes: a repeat is recognised here.
    if (!webhooks.record(news, outcome, now)) {
      log.info("Webhook event {} was handled before", news.eventId());
      return;
    }
    if (outcome == SettlementOutcome.APPLIED) {
      apply(payment.orElseThrow(), news, now, requestId);
    }
    afterCommit(() -> report(news, outcome));
  }

  /** Only what is stored is reported: a commit that fails leaves nothing to act on. */
  private static void afterCommit(Runnable action) {
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            action.run();
          }
        });
  }

  private static SettlementOutcome assess(Payment payment, ProviderNotification news) {
    return switch (news) {
      case ProviderNotification.Succeeded success -> payment.assessSuccess(success.amount());
      case ProviderNotification.Cancelled cancelled ->
          payment.assessCancellation(cancelled.amount());
      case ProviderNotification.Declined declined -> SettlementOutcome.DECLINE_NOTED;
    };
  }

  private void apply(Payment payment, ProviderNotification news, Instant now, String requestId) {
    switch (news) {
      case ProviderNotification.Succeeded success -> {
        payment.succeed(now);
        outbox.append(PaymentEvents.completed(payment), requestId);
      }
      case ProviderNotification.Cancelled cancelled -> {
        payment.fail(now);
        outbox.append(
            PaymentEvents.failed(payment, PaymentFailed.CANCELLED_AT_PROVIDER), requestId);
      }
      case ProviderNotification.Declined declined ->
          throw new IllegalStateException("A decline changes no payment");
    }
  }

  /** Identifiers only. Money that was not applied needs someone's attention. */
  private static void report(ProviderNotification news, SettlementOutcome outcome) {
    UUID order = news.claim().map(PaymentClaim::orderId).orElse(null);
    String message = "Webhook event {} for intent {} and order {}: {}";
    switch (outcome) {
      case AMOUNT_MISMATCH, NEEDS_REFUND, UNMATCHED ->
          log.error(message, news.eventId(), news.intentId(), order, outcome);
      case APPLIED, NO_CHANGE, DECLINE_NOTED ->
          log.info(message, news.eventId(), news.intentId(), order, outcome);
    }
  }
}
