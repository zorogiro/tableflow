package com.tableflow.order.application;

import java.util.UUID;

/** Nothing with this ID exists in the caller's restaurant. */
public class ResourceNotFoundException extends RuntimeException {

  public ResourceNotFoundException(String resource, UUID id) {
    super("%s %s was not found".formatted(resource, id));
  }
}
