package com.tableflow.gateway.filter;

import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Refuses a request body larger than any the API needs: at once if it declares its length,
 * otherwise as soon as the bytes passing through exceed the limit.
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
      return Mono.error(tooLarge());
    }
    return chain.filter(exchange.mutate().request(counted(exchange.getRequest())).build());
  }

  /** A chunked request declares no length, so its bytes are counted as they are forwarded. */
  private ServerHttpRequest counted(ServerHttpRequest request) {
    return new ServerHttpRequestDecorator(request) {
      @Override
      public Flux<DataBuffer> getBody() {
        var read = new AtomicLong();
        return super.getBody()
            .handle(
                (buffer, sink) -> {
                  if (read.addAndGet(buffer.readableByteCount()) > maximumBytes) {
                    DataBufferUtils.release(buffer);
                    sink.error(tooLarge());
                  } else {
                    sink.next(buffer);
                  }
                });
      }
    };
  }

  private static ResponseStatusException tooLarge() {
    return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
  }
}
