package com.tableflow.payment.application;

/**
 * The idempotency key of a share was used before with other facts. An earlier intent for the share
 * probably exists and could still be paid: it must be found and settled, never replaced.
 */
public class PaymentProviderConflictException extends RuntimeException {

  public PaymentProviderConflictException(String message, Throwable cause) {
    super(message, cause);
  }
}
