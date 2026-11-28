package com.tableflow.payment.domain;

/** A request the domain model refuses. */
public abstract class DomainException extends RuntimeException {

  protected DomainException(String message) {
    super(message);
  }
}
