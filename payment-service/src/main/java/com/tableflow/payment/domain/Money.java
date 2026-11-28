package com.tableflow.payment.domain;

import jakarta.persistence.Embeddable;
import java.util.Currency;
import java.util.Objects;

/**
 * A non-negative amount in the minor unit of a currency (cents), the unit of the events and of
 * Stripe. A whole number, so nothing is ever rounded.
 */
@Embeddable
public record Money(long minorUnits, Currency currency) {

  public Money {
    Objects.requireNonNull(currency, "currency");
    if (minorUnits < 0) {
      throw new BusinessRuleException("An amount cannot be negative");
    }
  }

  /**
   * @param currencyCode ISO 4217, for example {@code EUR}
   */
  public static Money of(long minorUnits, String currencyCode) {
    Objects.requireNonNull(currencyCode, "currencyCode");
    try {
      return new Money(minorUnits, Currency.getInstance(currencyCode));
    } catch (IllegalArgumentException e) {
      throw new BusinessRuleException("Unknown currency");
    }
  }
}
