package com.tableflow.order.domain;

/** Why an order ended up cancelled. */
public enum CancellationReason {
  /** Withdrawn before any payment. */
  CANCELLED_BEFORE_PAYMENT,
  /** Payment failed or expired. */
  PAYMENT_FAILED,
  /** The kitchen rejected the order and the money was returned. */
  REJECTED_AND_REFUNDED
}
