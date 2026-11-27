package com.tableflow.order.application;

import java.util.UUID;

/** The caller's copy is out of date: sending the same request again cannot succeed. */
public class StaleVersionException extends RuntimeException {

  public StaleVersionException(String resource, UUID id) {
    super(
        "%s %s has changed since you read it. Read it again before updating."
            .formatted(resource, id));
  }
}
