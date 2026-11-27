package com.tableflow.gateway.filter;

import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Gives every request one correlation ID: forwarded to the service and returned to the caller. Runs
 * first, so that rejected and unrouted requests carry it too.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter implements WebFilter {

  public static final String HEADER = "X-Correlation-Id";

  private static final String ATTRIBUTE = CorrelationIdFilter.class.getName() + ".id";

  /** A caller's value ends up in logs, so only short, plain values are accepted. */
  private static final Pattern ACCEPTED = Pattern.compile("[A-Za-z0-9._-]{1,64}");

  /** The correlation ID of a request that has passed through this filter. */
  public static String idOf(ServerWebExchange exchange) {
    return exchange.getAttribute(ATTRIBUTE);
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    String incoming = exchange.getRequest().getHeaders().getFirst(HEADER);
    String id =
        incoming != null && ACCEPTED.matcher(incoming).matches()
            ? incoming
            : UUID.randomUUID().toString();
    exchange.getAttributes().put(ATTRIBUTE, id);

    var response = exchange.getResponse();
    // Set at commit time so that a header copied from the service cannot duplicate or replace it.
    response.beforeCommit(
        () -> {
          response.getHeaders().set(HEADER, id);
          return Mono.empty();
        });

    var request =
        exchange
            .getRequest()
            .mutate()
            .headers(
                headers -> {
                  headers.set(HEADER, id);
                  // Headers named in Connection are dropped before forwarding, so a caller
                  // could otherwise strip those the gateway sets. A WebSocket route would
                  // need its upgrade value kept; there is none.
                  headers.remove(HttpHeaders.CONNECTION);
                })
            .build();
    return chain.filter(exchange.mutate().request(request).build());
  }
}
