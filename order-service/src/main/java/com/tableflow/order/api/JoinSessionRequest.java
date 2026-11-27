package com.tableflow.order.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The content of the scanned QR code. */
record JoinSessionRequest(@NotBlank @Size(max = 1000) String tableCode) {

  @Override
  public String toString() {
    return "JoinSessionRequest[tableCode=***]";
  }
}
