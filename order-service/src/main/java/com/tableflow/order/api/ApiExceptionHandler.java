package com.tableflow.order.api;

import com.tableflow.order.application.IdempotencyKeyReusedException;
import com.tableflow.order.application.InvalidTableCodeException;
import com.tableflow.order.application.NoOpenSessionException;
import com.tableflow.order.application.ResourceNotFoundException;
import com.tableflow.order.application.StaleVersionException;
import com.tableflow.order.application.TraceId;
import com.tableflow.order.domain.BusinessRuleException;
import com.tableflow.order.domain.IllegalStateTransitionException;
import java.net.URI;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Every error as an RFC 7807 problem with a stable type and the request's trace ID. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

  private static final String TYPE_PREFIX = "urn:tableflow:problem:";
  private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

  @ExceptionHandler(ResourceNotFoundException.class)
  ResponseEntity<Object> notFound(ResourceNotFoundException error, WebRequest request) {
    return problem(error, HttpStatus.NOT_FOUND, "not-found", error.getMessage(), request);
  }

  @ExceptionHandler(InvalidTableCodeException.class)
  ResponseEntity<Object> invalidCode(InvalidTableCodeException error, WebRequest request) {
    return problem(
        error, HttpStatus.UNAUTHORIZED, "invalid-table-code", error.getMessage(), request);
  }

  @ExceptionHandler(NoOpenSessionException.class)
  ResponseEntity<Object> noOpenSession(NoOpenSessionException error, WebRequest request) {
    return problem(error, HttpStatus.CONFLICT, "no-open-session", error.getMessage(), request);
  }

  @ExceptionHandler(IllegalStateTransitionException.class)
  ResponseEntity<Object> illegalState(IllegalStateTransitionException error, WebRequest request) {
    return problem(error, HttpStatus.CONFLICT, "illegal-state", error.getMessage(), request);
  }

  @ExceptionHandler(BusinessRuleException.class)
  ResponseEntity<Object> businessRule(BusinessRuleException error, WebRequest request) {
    return problem(
        error, HttpStatus.UNPROCESSABLE_ENTITY, "business-rule", error.getMessage(), request);
  }

  @ExceptionHandler(IdempotencyKeyReusedException.class)
  ResponseEntity<Object> keyReused(IdempotencyKeyReusedException error, WebRequest request) {
    return problem(
        error,
        HttpStatus.UNPROCESSABLE_ENTITY,
        "idempotency-key-reused",
        error.getMessage(),
        request);
  }

  @ExceptionHandler(StaleVersionException.class)
  ResponseEntity<Object> staleVersion(StaleVersionException error, WebRequest request) {
    return problem(error, HttpStatus.CONFLICT, "stale-version", error.getMessage(), request);
  }

  /** Another request changed or locked the same data first. Trying again can succeed. */
  @ExceptionHandler(ConcurrencyFailureException.class)
  ResponseEntity<Object> concurrency(ConcurrencyFailureException error, WebRequest request) {
    return problem(
        error,
        HttpStatus.CONFLICT,
        "concurrent-change",
        "The data changed at the same moment. Please try again.",
        request);
  }

  /** Authorization failures belong to Spring Security, which answers 401 or 403. */
  @ExceptionHandler({AccessDeniedException.class, AuthenticationException.class})
  void leaveToSpringSecurity(RuntimeException error) {
    throw error;
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<Object> unexpected(Exception error, WebRequest request) {
    log.error("Unexpected error traceId={}", traceId(request), error);
    return problem(error, HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", null, request);
  }

  /** Adds the trace ID to the problems Spring itself raises, such as validation failures. */
  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception error,
      Object body,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    var response = super.handleExceptionInternal(error, body, headers, status, request);
    if (response != null && response.getBody() instanceof ProblemDetail detail) {
      // Spring leaves its own problems untyped.
      if (detail.getType() == null || "about:blank".equals(detail.getType().toString())) {
        detail.setType(URI.create(TYPE_PREFIX + slug(status)));
      }
      detail.setProperty("traceId", traceId(request));
    }
    return response;
  }

  private ResponseEntity<Object> problem(
      Exception error, HttpStatus status, String type, String detail, WebRequest request) {
    var problem = ProblemDetail.forStatus(status);
    problem.setType(URI.create(TYPE_PREFIX + type));
    problem.setDetail(detail);
    return handleExceptionInternal(error, problem, new HttpHeaders(), status, request);
  }

  private static String slug(HttpStatusCode status) {
    HttpStatus known = HttpStatus.resolve(status.value());
    String title = known != null ? known.getReasonPhrase() : "error";
    return title.toLowerCase(Locale.ROOT).replace(' ', '-');
  }

  private static String traceId(WebRequest request) {
    return (String)
        request.getAttribute(TraceId.REQUEST_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
  }
}
