package com.tableflow.order.application;

/** The table has not been opened by staff. */
public class NoOpenSessionException extends RuntimeException {

  public NoOpenSessionException() {
    super("This table is not open yet. Please ask a member of staff.");
  }
}
