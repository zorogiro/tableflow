package com.tableflow.payment.infrastructure.stripe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.tableflow.payment.application.Charge;
import com.tableflow.payment.application.PaymentProvider;
import com.tableflow.payment.application.PaymentProviderConflictException;
import com.tableflow.payment.application.PaymentProviderRejectedException;
import com.tableflow.payment.application.PaymentProviderUnavailableException;
import com.tableflow.payment.domain.Money;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** What the adapter sends, and what it does when Stripe is slow, down or unwilling. */
@ExtendWith(OutputCaptureExtension.class)
class StripePaymentProviderTest {

  private final StubStripe stripe = StubStripe.start();

  private final Charge charge =
      new Charge(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Money.of(1250, "EUR"));

  @AfterEach
  void stopTheStub() {
    stripe.close();
  }

  @Test
  void createIntent_stripeAnswers_returnsTheIntent() {
    var intent = provider().createIntent(charge);

    assertThat(intent.id()).isEqualTo("pi_stub_1");
    assertThat(intent.clientSecret()).isEqualTo("pi_stub_1_secret_HIDDEN");
    assertThat(intent.toString()).doesNotContain("HIDDEN");
  }

  @Test
  void createIntent_aCharge_sendsItsAmountReferencesAndIdempotencyKey() {
    provider().createIntent(charge);

    assertThat(stripe.requests())
        .singleElement()
        .satisfies(
            request -> {
              assertThat(request.method()).isEqualTo("POST");
              assertThat(request.path()).isEqualTo("/v1/payment_intents");
              assertThat(request.bearer()).isEqualTo("Bearer sk_test_123");
              assertThat(request.idempotencyKey()).isEqualTo("share-" + charge.shareId());
              assertThat(request.form())
                  .containsEntry("amount", "1250")
                  .containsEntry("currency", "eur")
                  .containsEntry("metadata[shareId]", charge.shareId().toString())
                  .containsEntry("metadata[orderId]", charge.orderId().toString())
                  .containsEntry("metadata[restaurantId]", charge.restaurantId().toString())
                  .containsEntry("automatic_payment_methods[enabled]", "true");
            });
  }

  @Test
  void createIntent_noAnswerInTime_isRetriedWithTheSameKeyAndThenUnavailable() {
    stripe
        .silentFor(Duration.ofSeconds(30))
        .silentFor(Duration.ofSeconds(30))
        .silentFor(Duration.ofSeconds(30));
    var impatient = provider(settings(stripe.url(), Duration.ofMillis(200), 3, 100));
    long started = System.nanoTime();

    assertThatThrownBy(() -> impatient.createIntent(charge))
        .isInstanceOf(PaymentProviderUnavailableException.class);

    // Three waits of 200 ms and two short pauses, nowhere near the stub's silence.
    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    assertThat(stripe.requests())
        .hasSize(3)
        .extracting(StubStripe.Request::idempotencyKey)
        .containsOnly("share-" + charge.shareId());
  }

  @Test
  void createIntent_oneTimeoutThenAnAnswer_succeeds() {
    stripe.silentFor(Duration.ofSeconds(30));
    // Generous, so that a busy machine cannot make the second, answered call time out too.
    var impatient = provider(settings(stripe.url(), Duration.ofSeconds(1), 3, 100));

    assertThat(impatient.createIntent(charge).id()).isEqualTo("pi_stub_1");
    assertThat(stripe.requests()).hasSize(2);
  }

  @Test
  void createIntent_nothingListening_isUnavailable() throws IOException {
    int closedPort;
    try (var socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }
    var provider =
        provider(
            settings(URI.create("http://127.0.0.1:" + closedPort), Duration.ofSeconds(1), 2, 100));

    assertThatThrownBy(() -> provider.createIntent(charge))
        .isInstanceOf(PaymentProviderUnavailableException.class);
  }

  /** Stripe answered: only a lost connection is worth an immediate repeat. */
  @ParameterizedTest
  @CsvSource({
    "500, api_error",
    "503, api_error",
    "429, rate_limit_error",
    // None of these says the charge itself is refused: it may even have been taken on.
    "408, invalid_request_error",
    "424, api_error",
    "425, invalid_request_error"
  })
  void createIntent_stripeFailing_isUnavailableWithoutAnImmediateRetry(int status, String type) {
    stripe.answering(status, StubStripe.error(type, "boom"));

    assertThatThrownBy(() -> provider().createIntent(charge))
        .isInstanceOf(PaymentProviderUnavailableException.class);
    assertThat(stripe.requests()).hasSize(1);
  }

  /** What a proxy in front of Stripe may send during an outage. */
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "503 | ''",
        "200 | ''",
        "200 | {}",
        "200 | not json",
        "502 | <html>Bad gateway</html>",
        "200 | {\"id\":\"pi_1\",\"object\":\"payment_intent\"}",
        // Refusal statuses, but not said by Stripe: the request may still have reached it.
        "400 | <html>Bad request</html>",
        "403 | <html>Forbidden</html>",
        "404 | <html>Not found</html>",
        "408 | <html>Request timeout</html>"
      })
  void createIntent_unusableAnswer_isUnavailableAndCountsAgainstStripe(int status, String body) {
    var fragile = provider(settings(stripe.url(), Duration.ofSeconds(1), 3, 4));
    for (int i = 0; i < 4; i++) {
      stripe.answering(status, body);
      assertThatThrownBy(() -> fragile.createIntent(charge))
          .isInstanceOf(PaymentProviderUnavailableException.class);
    }

    assertThatThrownBy(() -> fragile.createIntent(charge)).hasMessageContaining("not being called");
    assertThat(stripe.requests()).hasSize(4);
  }

  @ParameterizedTest
  @CsvSource({"400, invalid_request_error", "402, card_error", "404, invalid_request_error"})
  void createIntent_chargeRefused_isRejectedWithoutARetry(int status, String type) {
    stripe.answering(status, StubStripe.error(type, "amount_too_small"));

    assertThatThrownBy(() -> provider().createIntent(charge))
        .isInstanceOf(PaymentProviderRejectedException.class)
        .hasStackTraceContaining("status " + status);
    assertThat(stripe.requests()).hasSize(1);
  }

  /** An intent probably exists: this must never look like a refused charge. */
  @Test
  void createIntent_keyUsedBeforeWithOtherFacts_isAConflict() {
    stripe.answering(400, StubStripe.error("idempotency_error", "idempotency_key_in_use"));

    assertThatThrownBy(() -> provider().createIntent(charge))
        .isInstanceOf(PaymentProviderConflictException.class);
    assertThat(stripe.requests()).hasSize(1);
  }

  /** A wrong key is our fault, not the charge's: nothing may be given up because of it. */
  @ParameterizedTest
  @CsvSource({"401", "403"})
  void createIntent_credentialsRefused_isUnavailable(int status, CapturedOutput output) {
    stripe.answering(status, StubStripe.error("invalid_request_error", "api_key_expired"));

    assertThatThrownBy(() -> provider().createIntent(charge))
        .isInstanceOf(PaymentProviderUnavailableException.class)
        .hasMessageContaining("credentials");
    assertThat(output).contains("ERROR");
  }

  /** Repeated taps on one share must not close Stripe to every other table. */
  @ParameterizedTest
  @CsvSource({"409, idempotency_key_in_use", "429, lock_timeout"})
  void createIntent_sameShareStillInProgress_isUnavailableAndLeavesTheBreakerClosed(
      int status, String code) {
    var fragile = provider(settings(stripe.url(), Duration.ofSeconds(1), 3, 4));
    for (int i = 0; i < 6; i++) {
      stripe.answering(status, StubStripe.error("invalid_request_error", code));
      assertThatThrownBy(() -> fragile.createIntent(charge))
          .isInstanceOf(PaymentProviderUnavailableException.class)
          .hasMessageContaining("no usable answer");
    }

    assertThat(fragile.createIntent(charge).id()).isEqualTo("pi_stub_1");
    assertThat(stripe.requests()).hasSize(7);
  }

  @Test
  void createIntent_afterRepeatedFailures_failsAtOnceWithoutCalling(CapturedOutput output) {
    var fragile = provider(settings(stripe.url(), Duration.ofSeconds(1), 3, 4));
    for (int i = 0; i < 4; i++) {
      stripe.answering(500, StubStripe.error("api_error", "boom"));
      assertThatThrownBy(() -> fragile.createIntent(charge))
          .isInstanceOf(PaymentProviderUnavailableException.class);
    }

    assertThatThrownBy(() -> fragile.createIntent(charge))
        .isInstanceOf(PaymentProviderUnavailableException.class)
        .hasMessageContaining("not being called");
    assertThat(stripe.requests()).hasSize(4);
    assertThat(output)
        .contains("Stripe circuit breaker: CLOSED to OPEN")
        .contains("share " + charge.shareId() + " not made");
  }

  /**
   * Stripe keeps a failed result and returns it for the same key. Repeats of one share must not
   * close Stripe to every other table.
   */
  @ParameterizedTest
  @CsvSource({"500", "424"})
  void createIntent_replayedFailure_isUnavailableAndLeavesTheBreakerClosed(int status) {
    var fragile = provider(settings(stripe.url(), Duration.ofSeconds(1), 3, 4));
    for (int i = 0; i < 6; i++) {
      stripe.replaying(status, StubStripe.error("api_error", "boom"));
      assertThatThrownBy(() -> fragile.createIntent(charge))
          .isInstanceOf(PaymentProviderUnavailableException.class)
          .hasMessageContaining("no usable answer");
    }

    assertThat(fragile.createIntent(charge).id()).isEqualTo("pi_stub_1");
    assertThat(stripe.requests()).hasSize(7);
  }

  /** Stripe counts these in another unit than ISO 4217: the amount would be 100 times off. */
  @ParameterizedTest
  @ValueSource(strings = {"ISK", "MGA", "UGX"})
  void createIntent_currencyStripeCountsDifferently_isRejectedWithoutCalling(String currency) {
    var odd =
        new Charge(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Money.of(1250, currency));

    assertThatThrownBy(() -> provider().createIntent(odd))
        .isInstanceOf(PaymentProviderRejectedException.class)
        .hasMessageContaining(currency);
    assertThat(stripe.requests()).isEmpty();
  }

  /** Timeout, name lookup and TLS failures must not look the same in the logs. */
  @Test
  void createIntent_noAnswerInTime_logsWhatKindOfFailureItWas(CapturedOutput output) {
    stripe.silentFor(Duration.ofSeconds(30));
    var impatient = provider(settings(stripe.url(), Duration.ofMillis(200), 1, 100));

    assertThatThrownBy(() -> impatient.createIntent(charge))
        .isInstanceOf(PaymentProviderUnavailableException.class);

    assertThat(output).contains("SocketTimeoutException");
  }

  @Test
  void createIntent_onceStripeRecovers_isCalledAgain() {
    var fragile =
        provider(
            settings(
                stripe.url(),
                Duration.ofSeconds(1),
                1,
                new StripeProperties.Breaker(
                    2, 2, 50, Duration.ofSeconds(5), 80, Duration.ofMillis(200))));
    for (int i = 0; i < 2; i++) {
      stripe.answering(500, StubStripe.error("api_error", "boom"));
      assertThatThrownBy(() -> fragile.createIntent(charge))
          .isInstanceOf(PaymentProviderUnavailableException.class);
    }

    await()
        .atMost(Duration.ofSeconds(10))
        .ignoreExceptionsInstanceOf(PaymentProviderUnavailableException.class)
        .until(() -> fragile.createIntent(charge).id().equals("pi_stub_1"));
  }

  /** Answers that arrive, but too late to be healthy, hold threads like failures do. */
  @Test
  void createIntent_answersAlwaysSlow_stopsCalling() {
    var fragile =
        provider(
            settings(
                stripe.url(),
                Duration.ofSeconds(5),
                1,
                new StripeProperties.Breaker(
                    2, 2, 50, Duration.ofMillis(20), 80, Duration.ofSeconds(30))));
    for (int i = 0; i < 2; i++) {
      stripe.silentFor(Duration.ofMillis(100));
      fragile.createIntent(charge);
    }

    assertThatThrownBy(() -> fragile.createIntent(charge)).hasMessageContaining("not being called");
  }

  /** A declined card says nothing about Stripe's health. */
  @Test
  void createIntent_manyRefusals_doNotOpenTheBreaker() {
    var fragile = provider(settings(stripe.url(), Duration.ofSeconds(1), 3, 4));
    for (int i = 0; i < 6; i++) {
      stripe.answering(402, StubStripe.error("card_error", "card_declined"));
      assertThatThrownBy(() -> fragile.createIntent(charge))
          .isInstanceOf(PaymentProviderRejectedException.class);
    }

    assertThat(fragile.createIntent(charge).id()).isEqualTo("pi_stub_1");
  }

  @Test
  void createIntent_insideADatabaseTransaction_isRefused() {
    TransactionSynchronizationManager.setActualTransactionActive(true);
    try {
      assertThatThrownBy(() -> provider().createIntent(charge))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("transaction");
    } finally {
      TransactionSynchronizationManager.setActualTransactionActive(false);
    }
    assertThat(stripe.requests()).isEmpty();
  }

  /** The SDK quotes an unreadable answer, secret and all: none of it may travel on. */
  @Test
  void createIntent_failing_keepsTheKeyAndSecretsOutOfLogsAndExceptions(CapturedOutput output) {
    stripe.answering(200, "{\"id\":\"pi_1\",\"client_secret\":\"pi_1_secret_LEAKME\",");
    var provider = provider();

    assertThatThrownBy(() -> provider.createIntent(charge))
        .isInstanceOf(PaymentProviderUnavailableException.class)
        .satisfies(
            error -> assertThat(stackTraceOf(error)).doesNotContain("LEAKME", "sk_test_123"));
    provider.createIntent(charge);

    assertThat(output)
        .contains(charge.shareId().toString())
        .doesNotContain("sk_test_123", "HIDDEN", "LEAKME");
  }

  private static String stackTraceOf(Throwable error) {
    var text = new StringWriter();
    error.printStackTrace(new PrintWriter(text));
    return text.toString();
  }

  private PaymentProvider provider() {
    return provider(settings(stripe.url(), Duration.ofSeconds(2), 3, 100));
  }

  private static PaymentProvider provider(StripeProperties settings) {
    return new StripeConfiguration().paymentProvider(settings);
  }

  /**
   * @param window calls the breaker looks at; it opens when half of them failed
   */
  private static StripeProperties settings(
      URI url, Duration readTimeout, int attempts, int window) {
    return settings(
        url,
        readTimeout,
        attempts,
        new StripeProperties.Breaker(
            window, window, 50, Duration.ofSeconds(30), 80, Duration.ofSeconds(30)));
  }

  private static StripeProperties settings(
      URI url, Duration readTimeout, int attempts, StripeProperties.Breaker breaker) {
    return new StripeProperties(
        "sk_test_123",
        url,
        Duration.ofSeconds(1),
        readTimeout,
        new StripeProperties.Retries(attempts, Duration.ofMillis(20)),
        breaker);
  }
}
