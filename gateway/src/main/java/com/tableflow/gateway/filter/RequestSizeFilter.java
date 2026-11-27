package com.tableflow.gateway.filter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Refuses a request that declares a body larger than any the API needs. A chunked request declares
 * no length; the services bound what they read themselves.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class RequestSizeFilter implements WebFilter {

  private final long maximumBytes;

  public RequestSizeFilter(@Value("${tableflow.gateway.max-request-size}") DataSize maximum) {
    this.maximumBytes = maximum.toBytes();
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    if (exchange.getRequest().getHeaders().getContentLength() > maximumBytes) {
      return Mono.error(new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE));
    }
    return chain.filter(exchange);
  }
}
