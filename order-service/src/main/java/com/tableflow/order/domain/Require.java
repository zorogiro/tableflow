package com.tableflow.order.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** Argument checks shared by the domain classes. */
final class Require {

  private Require() {}

  /** Cut to the microseconds the database keeps, so a value read back equals the one written. */
  static Instant time(Instant value) {
    return Objects.requireNonNull(value, "time").truncatedTo(ChronoUnit.MICROS);
  }

  /** Returns the trimmed text, which must not be blank or longer than {@code maxLength}. */
  static String text(String value, int maxLength, String field) {
    Objects.requireNonNull(value, field);
    String trimmed = value.strip();
    // The database cannot store a NUL character at all.
    if (trimmed.isEmpty() || trimmed.length() > maxLength || trimmed.indexOf('\0') >= 0) {
      throw new BusinessRuleException(
          "%s must contain 1 to %d characters".formatted(field, maxLength));
    }
    return trimmed;
  }
}
