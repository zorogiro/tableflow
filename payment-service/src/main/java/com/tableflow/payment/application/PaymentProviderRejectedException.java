package com.tableflow.payment.application;

/**
 * This charge is refused, by the card processor or before asking it: repeating it would be refused
 * again, and the refused call created no intent.
 */
public class PaymentProviderRejectedException extends RuntimeException {

  /** Refused before the processor was asked. */
  public PaymentProviderRejectedException(String message) {
    super(message);
  }

  public PaymentProviderRejectedException(String message, Throwable cause) {
    super(message, cause);
  }
}
