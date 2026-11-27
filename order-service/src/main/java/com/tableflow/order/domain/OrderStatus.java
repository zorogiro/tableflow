package com.tableflow.order.domain;

import java.util.Set;

/** The life of an order. The allowed moves are listed here and nowhere else. */
public enum OrderStatus {
  AWAITING_PAYMENT,
  PAID,
  ACCEPTED,
  READY,
  REJECTED,
  CANCELLED;

  public boolean canBecome(OrderStatus target) {
    return successors().contains(target);
  }

  private Set<OrderStatus> successors() {
    return switch (this) {
      case AWAITING_PAYMENT -> Set.of(PAID, CANCELLED);
      case PAID -> Set.of(ACCEPTED, REJECTED);
      case ACCEPTED -> Set.of(READY, REJECTED);
      case REJECTED -> Set.of(CANCELLED);
      case READY, CANCELLED -> Set.of();
    };
  }
}
