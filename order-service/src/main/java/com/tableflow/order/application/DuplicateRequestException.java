package com.tableflow.order.application;

/** Another request with the same Idempotency-Key committed while this one ran. */
class DuplicateRequestException extends RuntimeException {

  DuplicateRequestException() {
    super("The Idempotency-Key was taken by a concurrent request");
  }
}
