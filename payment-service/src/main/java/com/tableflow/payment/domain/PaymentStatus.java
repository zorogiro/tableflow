package com.tableflow.payment.domain;

import java.util.Set;

/**
 * The life of a payment. The allowed moves are listed here and nowhere else. {@code SUCCEEDED}
 * means the order is paid in full (ADR 0010).
 */
public enum PaymentStatus {
  PENDING,
  SUCCEEDED,
  FAILED,
  EXPIRED,
  REFUND_PENDING,
  REFUNDED;

  public boolean canBecome(PaymentStatus target) {
    return successors().contains(target);
  }

  private Set<PaymentStatus> successors() {
    return switch (this) {
      case PENDING -> Set.of(SUCCEEDED, FAILED, EXPIRED);
      case SUCCEEDED -> Set.of(REFUND_PENDING);
      case REFUND_PENDING -> Set.of(REFUNDED);
      case FAILED, EXPIRED, REFUNDED -> Set.of();
    };
  }
}
