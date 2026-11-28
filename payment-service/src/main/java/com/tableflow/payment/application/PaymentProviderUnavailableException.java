package com.tableflow.payment.application;

/**
 * The card processor gave no usable answer. The outcome is unknown: the request may have taken
 * effect, so it is repeated with the same share ID, never made anew.
 */
public class PaymentProviderUnavailableException extends RuntimeException {

  public PaymentProviderUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
