package com.tableflow.order.application;

/** The scanned code is not one we signed for an existing table. */
public class InvalidTableCodeException extends RuntimeException {

  public InvalidTableCodeException() {
    super("The table code is not valid");
  }
}
