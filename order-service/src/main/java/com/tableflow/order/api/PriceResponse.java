package com.tableflow.order.api;

import com.tableflow.order.domain.Money;

/** An amount as text, because JSON numbers become floating point in browsers. */
record PriceResponse(String amount, String currency) {

  static PriceResponse of(Money money) {
    return new PriceResponse(money.amount().toPlainString(), money.currency().getCurrencyCode());
  }
}
