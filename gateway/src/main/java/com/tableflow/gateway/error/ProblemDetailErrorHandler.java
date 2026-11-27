package com.tableflow.gateway.error;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tableflow.gateway.filter.CorrelationIdFilter;
import io.netty.handler.timeout.ReadTimeoutException;
import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.netty.channel.AbortedException;

/**
 * Turns every error raised by the gateway itself into an RFC 7807 response. Errors returned by a
 * service pass through untouched. Ordered before Spring Boot's default handler (order -1).
 *
 * <p>This class never logs or returns exception messages: they can carry the query string, with any
 * token in it, and internal addresses.
 */
@Component
@Order(-2)
public class ProblemDetailErrorHandler implements ErrorWebExceptionHandler {

  private static final String TYPE_PREFIX = "urn:tableflow:problem:";
  private static final Logger log = LoggerFactory.getLogger(ProblemDetailErrorHandler.class);

  private final ObjectMapper objectMapper;

  public ProblemDetailErrorHandler(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  @Override
  public Mono<Void> handle(ServerWebExchange exchange, Throwable error) {
    var response = exchange.getResponse();
    // Once the response has started, nothing else can be sent.
    if (response.isCommitted()) {
      return Mono.error(error);
    }
    // A connection closed under us, by the caller or by the service.
    boolean aborted = causedBy(error, AbortedException.class::isInstance);
    HttpStatusCode status = aborted ? HttpStatus.BAD_GATEWAY : statusOf(error);
    String correlationId = CorrelationIdFilter.idOf(exchange);
    String path = exchange.getRequest().getURI().getRawPath();
    if (aborted) {
      log.debug("Connection aborted path={} correlationId={}", path, correlationId);
    } else if (status.is5xxServerError()) {
      logFailure(status, path, correlationId, error);
    }

    response.setStatusCode(status);
    if (error instanceof ErrorResponse known) {
      // For example Allow on 405.
      response.getHeaders().addAll(known.getHeaders());
    }
    response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
    var body = problem(status, path, correlationId);
    Mono<Void> written =
        response.writeWith(Mono.fromCallable(() -> response.bufferFactory().wrap(serialise(body))));
    // The caller may already be gone. A failed write is then expected and must not surface.
    return aborted ? written.onErrorComplete() : written;
  }

  private static HttpStatusCode statusOf(Throwable error) {
    // Covers unknown routes, "no instance available" and response timeouts.
    if (error instanceof ErrorResponse known) {
      return known.getStatusCode();
    }
    // The service went silent before sending its response.
    if (causedBy(error, ReadTimeoutException.class::isInstance)) {
      return HttpStatus.GATEWAY_TIMEOUT;
    }
    // Connection refused, reset or timed out while reaching the service.
    return causedBy(error, IOException.class::isInstance)
        ? HttpStatus.BAD_GATEWAY
        : HttpStatus.INTERNAL_SERVER_ERROR;
  }

  private static boolean causedBy(Throwable error, Predicate<Throwable> matches) {
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (matches.test(cause)) {
        return true;
      }
    }
    return false;
  }

  private static void logFailure(
      HttpStatusCode status, String path, String correlationId, Throwable error) {
    // An unexpected failure needs its stack trace; a service being unavailable does not.
    Optional<Throwable> trace =
        status.isSameCodeAs(HttpStatus.INTERNAL_SERVER_ERROR)
            ? Optional.of(withoutMessages(error))
            : Optional.empty();
    log.error(
        "Gateway error status={} path={} correlationId={} cause={}",
        status.value(),
        path,
        correlationId,
        error.getClass().getName(),
        trace.orElse(null));
  }

  /** Keeps types and stack frames; drops messages and the request details Reactor attaches. */
  private static Throwable withoutMessages(Throwable error) {
    var copy = new LoggedFailure(error.getClass().getName());
    copy.setStackTrace(error.getStackTrace());
    Throwable cause = error.getCause();
    if (cause != null && cause != error) {
      copy.initCause(withoutMessages(cause));
    }
    return copy;
  }

  /** The detail is left empty on purpose. */
  private static ProblemDetail problem(HttpStatusCode status, String path, String correlationId) {
    HttpStatus known = HttpStatus.resolve(status.value());
    String title = known != null ? known.getReasonPhrase() : "Error";
    var problem = ProblemDetail.forStatus(status);
    problem.setType(URI.create(TYPE_PREFIX + title.toLowerCase(Locale.ROOT).replace(' ', '-')));
    problem.setTitle(title);
    // A path starting with "//" would be read as a host name and rejected.
    problem.setInstance(URI.create(path.replaceFirst("^/{2,}", "/")));
    // Until distributed tracing exists, the correlation ID identifies the request.
    problem.setProperty("traceId", correlationId);
    return problem;
  }

  private byte[] serialise(ProblemDetail problem) throws JsonProcessingException {
    return objectMapper.writeValueAsBytes(problem);
  }

  /** Stands for the original exception in the log. */
  private static final class LoggedFailure extends RuntimeException {

    private LoggedFailure(String originalType) {
      super(originalType);
    }
  }
}
