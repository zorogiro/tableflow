package com.tableflow.payment.infrastructure.stripe;

import com.stripe.Stripe;
import com.stripe.StripeClient;
import com.tableflow.payment.application.PaymentProvider;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StripeProperties.class)
class StripeConfiguration {

  private static final Logger log = LoggerFactory.getLogger(StripeConfiguration.class);

  private static final double BACKOFF_MULTIPLIER = 2.0;
  private static final double JITTER = 0.5;
  private static final int PROBES_WHEN_HALF_OPEN = 3;

  @Bean
  PaymentProvider paymentProvider(StripeProperties properties) {
    // Otherwise the SDK reports timings of earlier requests to Stripe.
    Stripe.enableTelemetry = false;
    var client =
        StripeClient.builder()
            .setApiKey(properties.apiKey())
            .setApiBase(withoutTrailingSlash(properties.apiBase().toString()))
            .setConnectTimeout(Math.toIntExact(properties.connectTimeout().toMillis()))
            .setReadTimeout(Math.toIntExact(properties.readTimeout().toMillis()))
            // Retries are decided here, in one place.
            .setMaxNetworkRetries(0)
            .build();
    return new StripePaymentProvider(client, breaker(properties), retry(properties));
  }

  private static CircuitBreaker breaker(StripeProperties properties) {
    var settings = properties.breaker();
    var breaker =
        CircuitBreaker.of(
            "stripe",
            CircuitBreakerConfig.custom()
                .slidingWindowSize(settings.window())
                .minimumNumberOfCalls(settings.minimumCalls())
                .failureRateThreshold(settings.failureRate())
                // A Stripe that answers just within the timeout holds threads just as long.
                .slowCallDurationThreshold(settings.slowAfter())
                .slowCallRateThreshold(settings.slowRate())
                .waitDurationInOpenState(settings.openFor())
                .permittedNumberOfCallsInHalfOpenState(PROBES_WHEN_HALF_OPEN)
                .recordException(is(StripeCallException::isStripeFailing))
                // Neither success nor failure: one share's repeats must not close Stripe to all.
                .ignoreException(is(StripeCallException::saysNothingAboutStripeNow))
                .build());
    // Until metrics exist (T24), the log is where an open circuit shows.
    breaker
        .getEventPublisher()
        .onStateTransition(
            event ->
                log.warn(
                    "Stripe circuit breaker: {} to {}",
                    event.getStateTransition().getFromState(),
                    event.getStateTransition().getToState()));
    return breaker;
  }

  private static Retry retry(StripeProperties properties) {
    var settings = properties.retry();
    return Retry.of(
        "stripe",
        RetryConfig.custom()
            .maxAttempts(settings.attempts())
            .intervalFunction(
                IntervalFunction.ofExponentialRandomBackoff(
                    settings.initialDelay(), BACKOFF_MULTIPLIER, JITTER))
            .retryOnException(is(error -> error.kind() == StripeCallException.Kind.CONNECTION))
            .build());
  }

  private static Predicate<Throwable> is(Predicate<StripeCallException> condition) {
    return error -> error instanceof StripeCallException call && condition.test(call);
  }

  private static String withoutTrailingSlash(String url) {
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }
}
