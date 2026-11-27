package com.tableflow.order.domain;

import static com.tableflow.order.domain.Fixtures.EUR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Currency;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTest {

  @ParameterizedTest
  @CsvSource({"1.005, 1.00", "1.015, 1.02", "1.0149, 1.01", "7, 7.00"})
  void of_moreOrFewerDecimals_roundsHalfEvenToScaleTwo(String input, String expected) {
    assertThat(Money.of(input, EUR).amount()).isEqualTo(new BigDecimal(expected));
  }

  @Test
  void equals_sameAmountWrittenDifferently_isTrue() {
    assertThat(Money.of("2.5", EUR)).isEqualTo(Money.of("2.500", EUR));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "-0.01",
        "-0.004",
        "10000000000.00",
        "9999999999.995",
        "1E+999999999",
        "1E-999999999"
      })
  void of_amountOutOfRange_isRejected(String amount) {
    assertThatThrownBy(() -> Money.of(amount, EUR)).isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void of_largestStorableAmount_isAccepted() {
    assertThat(Money.of("9999999999.99", EUR).amount()).isEqualTo(new BigDecimal("9999999999.99"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"JPY", "KWD"})
  void of_currencyWithoutTwoDecimals_isRejected(String code) {
    var currency = Currency.getInstance(code);

    assertThatThrownBy(() -> Money.of("1", currency))
        .isInstanceOf(BusinessRuleException.class)
        .hasMessageContaining(code);
  }

  @Test
  void plus_sameCurrency_adds() {
    assertThat(Money.of("0.10", EUR).plus(Money.of("0.20", EUR))).isEqualTo(Money.of("0.30", EUR));
  }

  @Test
  void plus_otherCurrency_isRejected() {
    var dollars = Money.of("1", Currency.getInstance("USD"));

    assertThatThrownBy(() -> Money.zero(EUR).plus(dollars))
        .isInstanceOf(BusinessRuleException.class);
  }

  @ParameterizedTest
  @CsvSource({"0, 0", "0.05, 5", "12, 1200", "9999999999.99, 999999999999"})
  void minorUnits_anyAmount_countsCents(String amount, long cents) {
    assertThat(Money.of(amount, EUR).minorUnits()).isEqualTo(cents);
  }

  @Test
  void times_quantity_multiplies() {
    assertThat(Money.of("3.35", EUR).times(3)).isEqualTo(Money.of("10.05", EUR));
  }

  @Test
  void times_negativeQuantity_isRejected() {
    var price = Money.of("1", EUR);

    assertThatThrownBy(() -> price.times(-1)).isInstanceOf(BusinessRuleException.class);
  }
}
