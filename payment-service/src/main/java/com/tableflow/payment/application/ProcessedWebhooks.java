package com.tableflow.payment.application;

import com.tableflow.payment.domain.SettlementOutcome;
import java.time.Instant;

/** The news already handled, kept for good. */
public interface ProcessedWebhooks {

  /**
   * Records the news in the current transaction.
   *
   * @return false if it was handled before: under the same event identifier, or, for a success, for
   *     the same charge. The caller then changes nothing.
   */
  boolean record(ProviderNotification news, SettlementOutcome outcome, Instant receivedAt);
}
