package com.tableflow.order.api;

import com.tableflow.order.application.IssuedToken;
import java.time.Instant;

record TokenResponse(String token, String tokenType, Instant expiresAt) {

  static TokenResponse of(IssuedToken issued) {
    return new TokenResponse(issued.token(), "Bearer", issued.expiresAt());
  }

  @Override
  public String toString() {
    return "TokenResponse[expiresAt=" + expiresAt + "]";
  }
}
