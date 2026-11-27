package com.tableflow.order.domain;

import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Objects;

/**
 * A non-negative amount in a currency with two decimal places. Amounts are rounded HALF_EVEN to
 * scale 2 on creation, so equal values are equal objects.
 */
@Embeddable
public record Money(BigDecimal amount, Currency currency) {

  private static final int SCALE = 2;

  private static final int MAX_INPUT_SCALE = 20;

  /** The largest value a {@code numeric(12,2)} column holds. */
  private static final BigDecimal MAXIMUM = new BigDecimal("9999999999.99");

  public Money {
    Objects.requireNonNull(amount, "amount");
    Objects.requireNonNull(currency, "currency");
    if (currency.getDefaultFractionDigits() != SCALE) {
      throw new BusinessRuleException("Unsupported currency " + currency.getCurrencyCode());
    }
    // Checked before rounding: -0.004 is negative, and rounding an extreme exponent is costly.
    if (amount.signum() < 0 || amount.compareTo(MAXIMUM) > 0 || amount.scale() > MAX_INPUT_SCALE) {
      throw new BusinessRuleException("Amount out of range");
    }
    amount = amount.setScale(SCALE, RoundingMode.HALF_EVEN);
  }

  public static Money of(String amount, Currency currency) {
    return new Money(new BigDecimal(amount), currency);
  }

  public static Money zero(Currency currency) {
    return new Money(BigDecimal.ZERO, currency);
  }

  public Money plus(Money other) {
    if (!currency.equals(other.currency)) {
      throw new BusinessRuleException("Cannot add %s to %s".formatted(other.currency, currency));
    }
    return new Money(amount.add(other.amount), currency);
  }

  /** The amount in cents, as events carry it. */
  public long minorUnits() {
    return amount.movePointRight(SCALE).longValueExact();
  }

  public Money times(int quantity) {
    return new Money(amount.multiply(BigDecimal.valueOf(quantity)), currency);
  }
}
