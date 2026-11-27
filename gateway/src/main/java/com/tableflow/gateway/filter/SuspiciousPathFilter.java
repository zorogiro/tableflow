package com.tableflow.gateway.filter;

import java.util.regex.Pattern;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Rejects paths that the route matcher and a service's servlet container would read differently,
 * for example {@code /api/v1/orders/..;/..;/actuator}, which matches the order route here but
 * resolves to an unrouted path there. No API path needs these constructs.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class SuspiciousPathFilter implements WebFilter {

  private static final Pattern SUSPICIOUS =
      Pattern.compile(
          // dot segments, plain or encoded
          "(^|/)(\\.|%2e){1,2}(?=$|[/;])"
              // matrix parameters, backslashes
              + "|;|\\\\"
              // encoded slash, backslash, semicolon and percent sign (double encoding)
              + "|%2f|%5c|%3b|%25",
          Pattern.CASE_INSENSITIVE);

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    String rawPath = exchange.getRequest().getURI().getRawPath();
    if (SUSPICIOUS.matcher(rawPath).find()) {
      return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path"));
    }
    return chain.filter(exchange);
  }
}
