package com.tableflow.payment.infrastructure.stripe;

import com.stripe.StripeClient;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCreateParams;
import com.tableflow.payment.application.Charge;
import com.tableflow.payment.application.PaymentProvider;
import com.tableflow.payment.application.PaymentProviderConflictException;
import com.tableflow.payment.application.PaymentProviderRejectedException;
import com.tableflow.payment.application.PaymentProviderUnavailableException;
import com.tableflow.payment.application.ProviderIntent;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.retry.Retry;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Stripe behind a circuit breaker and a retry: each attempt counts towards the breaker, and only a
 * failed connection is attempted again, with the same idempotency key.
 */
class StripePaymentProvider implements PaymentProvider {

  private static final Logger log = LoggerFactory.getLogger(StripePaymentProvider.class);

  /**
   * Currencies whose Stripe unit differs from the ISO 4217 minor unit our amounts are in: sent as
   * they are, the customer would pay 100 times too much or too little.
   */
  private static final Set<String> COUNTED_DIFFERENTLY = Set.of("ISK", "MGA", "UGX");

  private final StripeClient stripe;
  private final CircuitBreaker breaker;
  private final Retry retry;

  StripePaymentProvider(StripeClient stripe, CircuitBreaker breaker, Retry retry) {
    this.stripe = stripe;
    this.breaker = breaker;
    this.retry = retry;
  }

  @Override
  public ProviderIntent createIntent(Charge charge) {
    // A slow Stripe would otherwise hold database locks, and a rollback could not undo the call.
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("Stripe is never called inside a database transaction");
    }
    String currency = charge.amount().currency().getCurrencyCode();
    if (COUNTED_DIFFERENTLY.contains(currency)) {
      throw new PaymentProviderRejectedException("Unsupported currency " + currency);
    }
    var params =
        PaymentIntentCreateParams.builder()
            .setAmount(charge.amount().minorUnits())
            .setCurrency(currency.toLowerCase(Locale.ROOT))
            .setAutomaticPaymentMethods(
                PaymentIntentCreateParams.AutomaticPaymentMethods.builder()
                    .setEnabled(true)
                    .build())
            .putMetadata("shareId", charge.shareId().toString())
            .putMetadata("orderId", charge.orderId().toString())
            .putMetadata("restaurantId", charge.restaurantId().toString())
            .build();
    var options = RequestOptions.builder().setIdempotencyKey("share-" + charge.shareId()).build();

    PaymentIntent intent = guarded(charge, () -> send(params, options));
    log.info("Prepared intent {} for share {}", intent.getId(), charge.shareId());
    return new ProviderIntent(intent.getId(), intent.getClientSecret());
  }

  /** One attempt. Whatever goes wrong leaves as a {@link StripeCallException}. */
  private PaymentIntent send(PaymentIntentCreateParams params, RequestOptions options) {
    PaymentIntent intent;
    try {
      intent = stripe.v1().paymentIntents().create(params, options);
    } catch (StripeException e) {
      throw StripeCallException.of(e);
    } catch (RuntimeException e) {
      // The SDK fails this way on an empty body, for one, as a proxy in an outage may send.
      throw StripeCallException.unusable(e);
    }
    if (intent == null || intent.getId() == null || intent.getClientSecret() == null) {
      throw StripeCallException.unusable(new IllegalStateException("No intent in the answer"));
    }
    return intent;
  }

  private <T> T guarded(Charge charge, Supplier<T> attempt) {
    try {
      return Retry.decorateSupplier(retry, CircuitBreaker.decorateSupplier(breaker, attempt)).get();
    } catch (CallNotPermittedException e) {
      log.warn("Stripe call for share {} not made: the circuit is open", charge.shareId());
      throw new PaymentProviderUnavailableException(
          "Stripe is not being called after repeated failures", e);
    } catch (StripeCallException e) {
      throw toApplication(charge, e);
    }
  }

  private static RuntimeException toApplication(Charge charge, StripeCallException error) {
    String report = "Stripe call for share {} failed: {}";
    return switch (error.kind()) {
      case CONNECTION, FAILING, IN_PROGRESS, REPLAYED -> {
        log.warn(report, charge.shareId(), error.getMessage());
        yield new PaymentProviderUnavailableException("Stripe gave no usable answer", error);
      }
      case MISCONFIGURED -> {
        // Nothing is wrong with the charge: someone has to repair the key.
        log.error(report, charge.shareId(), error.getMessage());
        yield new PaymentProviderUnavailableException(
            "Stripe does not accept the credentials of this service", error);
      }
      case KEY_CONFLICT -> {
        log.error(report, charge.shareId(), error.getMessage());
        yield new PaymentProviderConflictException(
            "This share was sent to Stripe before with other facts", error);
      }
      case REFUSED -> {
        log.warn(report, charge.shareId(), error.getMessage());
        yield new PaymentProviderRejectedException("Stripe refused the charge", error);
      }
    };
  }
}
