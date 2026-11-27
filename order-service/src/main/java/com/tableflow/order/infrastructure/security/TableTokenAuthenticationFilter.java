package com.tableflow.order.infrastructure.security;

import com.tableflow.order.application.CustomerAuthenticator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates a customer from {@code Authorization: Bearer <session token>}. A token that is not
 * accepted leaves the request anonymous; the authorization rules then answer 401.
 */
final class TableTokenAuthenticationFilter extends OncePerRequestFilter {

  private static final String BEARER = "Bearer ";
  private static final Logger log = LoggerFactory.getLogger(TableTokenAuthenticationFilter.class);

  private final CustomerAuthenticator authenticator;
  private final ProblemResponses problems;

  TableTokenAuthenticationFilter(CustomerAuthenticator authenticator, ProblemResponses problems) {
    this.authenticator = authenticator;
    this.problems = problems;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    // The scheme is case-insensitive (RFC 7235).
    if (header != null && header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
      try {
        authenticator
            .authenticate(header.substring(BEARER.length()).strip())
            .ifPresent(customer -> Authentications.authenticate(customer, "CUSTOMER"));
      } catch (DataAccessException | TransactionException e) {
        // The session cannot be checked: refuse, and say that trying again may work.
        log.error("Cannot check a table session", e);
        problems.write(request, response, HttpStatus.SERVICE_UNAVAILABLE);
        return;
      }
    }
    chain.doFilter(request, response);
  }
}
