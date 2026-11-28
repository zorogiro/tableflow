package com.tableflow.payment.domain;

/** A value or request that breaks a rule of the domain. */
public class BusinessRuleException extends DomainException {

  public BusinessRuleException(String message) {
    super(message);
  }
}
