package com.tableflow.payment.infrastructure.persistence;

import com.tableflow.payment.application.PaymentClaim;
import com.tableflow.payment.application.ProcessedWebhooks;
import com.tableflow.payment.application.ProviderNotification;
import com.tableflow.payment.domain.SettlementOutcome;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The webhook records. Stripe's names of the events are the ones stored. */
@Repository
class JdbcProcessedWebhooks implements ProcessedWebhooks {

  /** No conflict target: a repeated event, and a second success of one charge, both count. */
  private static final String INSERT =
      """
      insert into processed_webhook
          (event_id, event_type, intent_id, restaurant_id, order_id, share_id,
           amount_minor_units, currency, outcome, received_at)
      values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
          on conflict do nothing
      """;

  private final JdbcTemplate jdbc;

  JdbcProcessedWebhooks(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Only inside the caller's transaction: a record of its own would hide an unapplied change. */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean record(ProviderNotification news, SettlementOutcome outcome, Instant receivedAt) {
    UUID restaurant = news.claim().map(PaymentClaim::restaurantId).orElse(null);
    UUID order = news.claim().map(PaymentClaim::orderId).orElse(null);
    UUID share = news.claim().map(PaymentClaim::shareId).orElse(null);
    return jdbc.update(
            INSERT,
            news.eventId(),
            typeOf(news),
            news.intentId(),
            restaurant,
            order,
            share,
            news.amount().minorUnits(),
            news.amount().currency().getCurrencyCode(),
            outcome.name(),
            Timestamp.from(receivedAt))
        == 1;
  }

  private static String typeOf(ProviderNotification news) {
    return switch (news) {
      case ProviderNotification.Succeeded success -> "payment_intent.succeeded";
      case ProviderNotification.Cancelled cancelled -> "payment_intent.canceled";
      case ProviderNotification.Declined declined -> "payment_intent.payment_failed";
    };
  }
}
