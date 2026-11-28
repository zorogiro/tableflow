package com.tableflow.messaging.consumer;

/** A record that is not a usable event of the expected type and version. */
public class UnreadableEventException extends NonRetryableEventException {

  public UnreadableEventException(String message) {
    super(message);
  }
}
