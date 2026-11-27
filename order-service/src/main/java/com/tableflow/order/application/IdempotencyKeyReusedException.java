package com.tableflow.order.application;

/** One key may only ever stand for one request. */
public class IdempotencyKeyReusedException extends RuntimeException {

  public IdempotencyKeyReusedException() {
    super("This Idempotency-Key was already used for a different order");
  }
}
