package com.tableflow.payment.infrastructure.stripe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Settings that would move real money, or leak the key, stop the start. */
class StripePropertiesTest {

  private static final URI MOCK = URI.create("http://localhost:12111");

  @ParameterizedTest
  @ValueSource(strings = {"sk_test_123", "rk_test_123"})
  void apiKey_testMode_isAccepted(String key) {
    assertThatCode(() -> properties(key, MOCK)).doesNotThrowAnyException();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"sk_live_9Zq", "rk_live_9Zq", "sk_test_", "pk_test_9Zq", "9Zq-not-a-key"})
  void apiKey_missingOrNotATestModeSecretKey_stopsStartupWithoutRepeatingIt(String key) {
    assertThatThrownBy(() -> properties(key, MOCK))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("STRIPE_API_KEY")
        .hasMessageNotContaining("9Zq");
  }

  @ParameterizedTest
  @CsvSource({
    "https://api.stripe.com, true",
    "https://api.stripe.com:443/, true",
    "http://localhost:12111, true",
    "http://127.0.0.1:12111, true",
    "http://[::1]:12111, true",
    "http://stripe-mock:12111, true",
    "http://api.stripe.com, false",
    "https://api.stripe.com.example.com, false",
    "https://collector.example.com, false",
    "https://api.stripe.com:8443, false",
    "https://user:9Zq@api.stripe.com, false",
    "https://api.stripe.com/v1?key=9Zq, false",
    "http://localhost.example.com, false",
    "ftp://localhost, false",
    "/v1, false"
  })
  void apiBase_anythingButStripeOrTheLocalMock_stopsStartup(String base, boolean accepted) {
    if (accepted) {
      assertThatCode(() -> properties("sk_test_123", URI.create(base))).doesNotThrowAnyException();
    } else {
      assertThatThrownBy(() -> properties("sk_test_123", URI.create(base)))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("STRIPE_API_BASE")
          .hasMessageNotContaining("9Zq");
    }
  }

  /** Zero means no limit to the HTTP client; "10" without a unit means ten milliseconds. */
  @ParameterizedTest
  @ValueSource(longs = {-1, 0, 10, 61_000})
  void timeouts_outOfBounds_stopStartup(long millis) {
    var bad = Duration.ofMillis(millis);
    var good = Duration.ofSeconds(2);

    assertThatThrownBy(() -> properties(bad, good))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("connect timeout");
    assertThatThrownBy(() -> properties(good, bad))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("read timeout");
  }

  @Test
  void durations_ofRetriesAndBreakerOutOfBounds_stopStartup() {
    var good = Duration.ofSeconds(1);

    assertThatThrownBy(() -> new StripeProperties.Retries(3, Duration.ZERO))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> new StripeProperties.Breaker(1, 1, 50, Duration.ZERO, 80, good))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> new StripeProperties.Breaker(1, 1, 50, good, 80, Duration.ZERO))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void toString_theSettings_hidesTheKey() {
    assertThat(properties("sk_test_123", MOCK).toString())
        .contains("localhost")
        .doesNotContain("sk_test_123");
  }

  private static StripeProperties properties(String key, URI base) {
    return new StripeProperties(
        key,
        base,
        Duration.ofSeconds(2),
        Duration.ofSeconds(10),
        new StripeProperties.Retries(3, Duration.ofMillis(200)),
        breaker());
  }

  private static StripeProperties properties(Duration connect, Duration read) {
    return new StripeProperties(
        "sk_test_123",
        MOCK,
        connect,
        read,
        new StripeProperties.Retries(3, Duration.ofMillis(200)),
        breaker());
  }

  private static StripeProperties.Breaker breaker() {
    return new StripeProperties.Breaker(
        20, 10, 50, Duration.ofSeconds(5), 80, Duration.ofSeconds(30));
  }
}
