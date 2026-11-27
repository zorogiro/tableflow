package com.tableflow.order.infrastructure.security;

import com.tableflow.order.application.security.StaffPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.web.filter.OncePerRequestFilter;

/** The staff stand-in of {@link StaffStubProperties}. T22 replaces it with Keycloak. */
final class StaffStubAuthenticationFilter extends OncePerRequestFilter {

  static final String HEADER = "X-Staff-Key";

  private final StaffStubProperties properties;

  StaffStubAuthenticationFilter(StaffStubProperties properties) {
    this.properties = properties;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String presented = request.getHeader(HEADER);
    properties
        .configuredKey()
        .filter(expected -> presented != null && sameSecret(expected, presented))
        .ifPresent(
            key ->
                Authentications.authenticate(
                    new StaffPrincipal(properties.restaurantId()), "ADMIN", "WAITER"));
    chain.doFilter(request, response);
  }

  /** Compares in constant time, so response timing reveals nothing about the key. */
  private static boolean sameSecret(String expected, String presented) {
    return MessageDigest.isEqual(
        expected.getBytes(StandardCharsets.UTF_8), presented.getBytes(StandardCharsets.UTF_8));
  }
}
