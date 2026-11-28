package com.tableflow.payment.infrastructure.stripe;

import com.stripe.exception.ApiConnectionException;
import com.stripe.exception.AuthenticationException;
import com.stripe.exception.IdempotencyException;
import com.stripe.exception.StripeException;
import java.util.Set;

/**
 * A failed call to Stripe, reduced to what is safe to keep. The SDK's own exception is not
 * attached: its message can quote the response, a client secret included, and whoever logs the
 * failure later would log that too.
 */
final class StripeCallException extends RuntimeException {

  /** What the failure means for the caller and for the circuit breaker. */
  enum Kind {
    /** No answer: the connection failed or timed out. */
    CONNECTION,
    /** Stripe, or something in front of it, answered with a failure or with nonsense. */
    FAILING,
    /** Another request with the same key is still running. Says nothing about Stripe's health. */
    IN_PROGRESS,
    /**
     * An earlier failure of the same key, returned again. Says nothing about Stripe's health now.
     */
    REPLAYED,
    /** The key was used before with other facts. */
    KEY_CONFLICT,
    /** Stripe does not accept our credentials. */
    MISCONFIGURED,
    /** Stripe refuses this request. */
    REFUSED
  }

  /**
   * The statuses by which Stripe says that a charge is refused. A refusal lets the caller give the
   * share up, so anything less certain (a timeout, a failed dependency) is an unknown outcome.
   */
  private static final Set<Integer> REFUSALS = Set.of(400, 402, 404);

  private final Kind kind;

  private StripeCallException(Kind kind, String description, Throwable origin) {
    super(description);
    this.kind = kind;
    setStackTrace(origin.getStackTrace());
  }

  static StripeCallException of(StripeException error) {
    return new StripeCallException(
        kindOf(error),
        "%s status %s code %s request %s%s"
            .formatted(
                error.getClass().getSimpleName(),
                error.getStatusCode(),
                error.getCode(),
                error.getRequestId(),
                causeOf(error)),
        error);
  }

  /** The type of what lies underneath (a timeout, TLS, name lookup), never its message. */
  private static String causeOf(StripeException error) {
    Throwable cause = error.getCause();
    return cause == null ? "" : " cause " + cause.getClass().getSimpleName();
  }

  /** An answer the SDK could not turn into an intent. */
  static StripeCallException unusable(Throwable error) {
    return new StripeCallException(
        Kind.FAILING, "Unusable answer: " + error.getClass().getSimpleName(), error);
  }

  Kind kind() {
    return kind;
  }

  boolean isStripeFailing() {
    return kind == Kind.CONNECTION || kind == Kind.FAILING;
  }

  /** Neither a success nor a failure of Stripe as it is now. */
  boolean saysNothingAboutStripeNow() {
    return kind == Kind.IN_PROGRESS || kind == Kind.REPLAYED;
  }

  private static Kind kindOf(StripeException error) {
    if (error instanceof ApiConnectionException) {
      return Kind.CONNECTION;
    }
    if (error instanceof IdempotencyException) {
      return Kind.KEY_CONFLICT;
    }
    // Includes the permission errors.
    if (error instanceof AuthenticationException) {
      return Kind.MISCONFIGURED;
    }
    Integer status = error.getStatusCode();
    if (status == null) {
      return Kind.FAILING;
    }
    if (status == 409 || (status == 429 && "lock_timeout".equals(error.getCode()))) {
      return Kind.IN_PROGRESS;
    }
    // A replayed refusal stays a refusal; the breaker counts neither.
    if (isReplayed(error) && !REFUSALS.contains(status)) {
      return Kind.REPLAYED;
    }
    // Only an error in Stripe's own words counts: a proxy may answer after passing the request on.
    // Everything else, a success we could not read included, is Stripe or its surroundings failing.
    return error.getStripeError() != null && REFUSALS.contains(status)
        ? Kind.REFUSED
        : Kind.FAILING;
  }

  private static boolean isReplayed(StripeException error) {
    var details = error.getStripeError();
    return details != null
        && details.getLastResponse() != null
        && details
            .getLastResponse()
            .headers()
            .firstValue("Idempotent-Replayed")
            .filter("true"::equals)
            .isPresent();
  }
}
