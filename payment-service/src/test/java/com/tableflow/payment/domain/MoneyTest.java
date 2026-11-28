package com.tableflow.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTest {

  @Test
  void of_wholeMinorUnitsAndAKnownCurrency_isTheAmount() {
    var money = Money.of(1250, "EUR");

    assertThat(money.minorUnits()).isEqualTo(1250);
    assertThat(money.currency().getCurrencyCode()).isEqualTo("EUR");
    assertThat(money).isEqualTo(Money.of(1250, "EUR")).isNotEqualTo(Money.of(1250, "GBP"));
  }

  @Test
  void of_aNegativeAmount_isRefused() {
    assertThatThrownBy(() -> Money.of(-1, "EUR")).isInstanceOf(BusinessRuleException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "eur", "EURO", "ZZZ"})
  void of_anUnknownCurrency_isRefused(String code) {
    assertThatThrownBy(() -> Money.of(1, code)).isInstanceOf(BusinessRuleException.class);
  }
}
