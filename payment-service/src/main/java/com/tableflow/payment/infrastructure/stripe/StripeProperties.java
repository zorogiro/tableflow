package com.tableflow.payment.infrastructure.stripe;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * How payment-service talks to Stripe. Only test mode: a live key stops the start.
 *
 * @param apiKey a test-mode secret or restricted key, from the environment
 * @param apiBase Stripe's address, or the local stripe-mock
 * @param connectTimeout longest wait for a connection
 * @param readTimeout longest silence while waiting for an answer
 */
@Validated
@ConfigurationProperties("tableflow.stripe")
public record StripeProperties(
    String apiKey,
    @DefaultValue("http://localhost:12111") URI apiBase,
    @DefaultValue("2s") Duration connectTimeout,
    @DefaultValue("10s") Duration readTimeout,
    @NotNull @Valid @DefaultValue Retries retry,
    @NotNull @Valid @DefaultValue Breaker breaker) {

  private static final Pattern TEST_MODE_KEY = Pattern.compile("(sk|rk)_test_\\w+");

  private static final String STRIPE_HOST = "api.stripe.com";

  /** Addresses that never leave the machine or the Compose network. */
  private static final Set<String> LOCAL_HOSTS =
      Set.of("localhost", "127.0.0.1", "[::1]", "stripe-mock");

  public StripeProperties {
    // The messages never repeat a value: it may be a secret, even when it is wrong.
    if (apiKey == null || !TEST_MODE_KEY.matcher(apiKey).matches()) {
      throw new IllegalStateException(
          "STRIPE_API_KEY must be set to a test-mode secret key (sk_test_ or rk_test_)");
    }
    // The key goes wherever this points.
    if (!isStripe(apiBase) && !isLocalMock(apiBase)) {
      throw new IllegalStateException(
          "STRIPE_API_BASE must be https://api.stripe.com or the local mock over http");
    }
    // Zero would mean no limit at all, and a number without a unit means milliseconds.
    requireBetween(
        "connect timeout", connectTimeout, Duration.ofMillis(100), Duration.ofMinutes(1));
    requireBetween("read timeout", readTimeout, Duration.ofMillis(100), Duration.ofMinutes(1));
  }

  /**
   * @param attempts calls in all when the connection fails
   * @param initialDelay pause before the second call; it doubles, varied by up to half
   */
  public record Retries(
      @Min(1) @Max(5) @DefaultValue("3") int attempts,
      @DefaultValue("200ms") Duration initialDelay) {

    public Retries {
      requireBetween("retry delay", initialDelay, Duration.ofMillis(10), Duration.ofSeconds(10));
    }
  }

  /**
   * @param window number of recent calls considered
   * @param minimumCalls calls needed before the breaker may open
   * @param failureRate percentage of failed calls that opens it
   * @param slowAfter a call taking longer counts as slow
   * @param slowRate percentage of slow calls that opens it
   * @param openFor how long it then refuses calls before trying again
   */
  public record Breaker(
      @Min(1) @DefaultValue("20") int window,
      @Min(1) @DefaultValue("10") int minimumCalls,
      @Min(1) @Max(100) @DefaultValue("50") int failureRate,
      @DefaultValue("5s") Duration slowAfter,
      @Min(1) @Max(100) @DefaultValue("80") int slowRate,
      @DefaultValue("30s") Duration openFor) {

    public Breaker {
      requireBetween("slow call limit", slowAfter, Duration.ofMillis(10), Duration.ofMinutes(1));
      requireBetween("open time", openFor, Duration.ofMillis(100), Duration.ofMinutes(10));
    }
  }

  private static boolean isStripe(URI address) {
    return "https".equals(address.getScheme())
        && STRIPE_HOST.equals(address.getHost())
        && (address.getPort() == -1 || address.getPort() == 443)
        && isBare(address);
  }

  private static boolean isLocalMock(URI address) {
    return "http".equals(address.getScheme())
        && address.getHost() != null
        && LOCAL_HOSTS.contains(address.getHost())
        && isBare(address);
  }

  /** Scheme, host and port only. */
  private static boolean isBare(URI address) {
    String path = address.getPath();
    return address.getUserInfo() == null
        && address.getQuery() == null
        && address.getFragment() == null
        && (path.isEmpty() || path.equals("/"));
  }

  private static void requireBetween(String what, Duration value, Duration least, Duration most) {
    if (value == null || value.compareTo(least) < 0 || value.compareTo(most) > 0) {
      throw new IllegalStateException(
          "The Stripe %s must be between %s and %s".formatted(what, least, most));
    }
  }

  @Override
  public String toString() {
    return "StripeProperties[apiKey=***, apiBase=%s, connectTimeout=%s, readTimeout=%s, %s, %s]"
        .formatted(apiBase, connectTimeout, readTimeout, retry, breaker);
  }
}
