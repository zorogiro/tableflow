package com.tableflow.payment.domain;

import java.util.UUID;

/** The operation is not allowed in the current state. */
public class IllegalStateTransitionException extends DomainException {

  public IllegalStateTransitionException(String subject, UUID id, String detail) {
    super("%s %s: %s".formatted(subject, id, detail));
  }
}
