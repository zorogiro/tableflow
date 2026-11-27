package com.tableflow.order.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tableflow.order.application.TraceId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/** Errors raised in the security filters as RFC 7807 problems, like every other error. */
final class ProblemResponses {

  private final ObjectMapper objectMapper;

  ProblemResponses(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  AuthenticationEntryPoint unauthorized() {
    return (request, response, error) -> {
      response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
      write(request, response, HttpStatus.UNAUTHORIZED);
    };
  }

  AccessDeniedHandler forbidden() {
    return (request, response, error) -> write(request, response, HttpStatus.FORBIDDEN);
  }

  void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status)
      throws IOException {
    var problem = ProblemDetail.forStatus(status);
    String title = status.getReasonPhrase();
    problem.setType(
        URI.create("urn:tableflow:problem:" + title.toLowerCase(Locale.ROOT).replace(' ', '-')));
    problem.setTitle(title);
    problem.setProperty("traceId", request.getAttribute(TraceId.REQUEST_ATTRIBUTE));
    response.setStatus(status.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    objectMapper.writeValue(response.getOutputStream(), problem);
  }
}
