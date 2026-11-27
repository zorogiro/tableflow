package com.tableflow.order.application;

import java.time.Instant;

/** A session token handed to a customer. */
public record IssuedToken(String token, Instant expiresAt) {

  /** The token is a credential: never let it reach a log. */
  @Override
  public String toString() {
    return "IssuedToken[expiresAt=" + expiresAt + "]";
  }
}
