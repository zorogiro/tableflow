package com.tableflow.order.api;

import java.util.UUID;

record TableCodeResponse(UUID tableId, String tableCode) {

  @Override
  public String toString() {
    return "TableCodeResponse[tableId=" + tableId + "]";
  }
}
