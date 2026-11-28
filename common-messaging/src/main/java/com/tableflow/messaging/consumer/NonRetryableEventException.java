package com.tableflow.messaging.consumer;

/**
 * An event that no later attempt could process. It goes straight to the dead-letter topic. The
 * message is logged: it must not repeat the event's content.
 */
public class NonRetryableEventException extends RuntimeException {

  public NonRetryableEventException(String message) {
    super(message);
  }
}
