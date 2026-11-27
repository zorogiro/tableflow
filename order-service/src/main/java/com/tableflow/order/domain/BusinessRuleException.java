package com.tableflow.order.domain;

/** The data breaks a business rule. */
public class BusinessRuleException extends DomainException {

  public BusinessRuleException(String message) {
    super(message);
  }
}
