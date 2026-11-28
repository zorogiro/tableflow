package com.tableflow.payment.domain;

/** What a piece of news from the card processor does to a payment. */
public enum SettlementOutcome {
  /** The payment changes, and the other services are told. */
  APPLIED,
  /** Nothing to do. */
  NO_CHANGE,
  /** A card was declined: the customer may try again. */
  DECLINE_NOTED,
  /** Money arrived, but not the amount owed: it is not applied. */
  AMOUNT_MISMATCH,
  /** Money arrived for a payment that no longer waits for any: it has to go back. */
  NEEDS_REFUND,
  /** No payment answers to what the news names. */
  UNMATCHED
}
