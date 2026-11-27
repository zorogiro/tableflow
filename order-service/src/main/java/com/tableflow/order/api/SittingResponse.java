package com.tableflow.order.api;

import com.tableflow.order.application.Sitting;
import java.util.UUID;

record SittingResponse(UUID sessionId, String restaurantName, String tableLabel, String currency) {

  static SittingResponse of(Sitting sitting) {
    return new SittingResponse(
        sitting.sessionId(),
        sitting.restaurantName(),
        sitting.tableLabel(),
        sitting.currency().getCurrencyCode());
  }
}
