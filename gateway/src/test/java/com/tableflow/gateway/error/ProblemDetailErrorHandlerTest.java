package com.tableflow.gateway.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import io.netty.channel.ConnectTimeoutException;
import io.netty.handler.timeout.ReadTimeoutException;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.MethodNotAllowedException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.adapter.WebHttpHandlerBuilder;
import reactor.core.publisher.Mono;
import reactor.netty.channel.AbortedException;

@ExtendWith(OutputCaptureExtension.class)
class ProblemDetailErrorHandlerTest {

  private final ProblemDetailErrorHandler handler =
      new ProblemDetailErrorHandler(Jackson2ObjectMapperBuilder.json().build());

  private final MockServerWebExchange exchange = exchangeFor("/api/v1/orders");

  @Test
  void handle_unexpectedException_returnsInternalErrorWithoutItsMessage() {
    handle(new IllegalStateException("db host 10.0.0.5"));

    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    String body = body(exchange);
    assertThat(body).doesNotContain("10.0.0.5");
    assertThat(JsonPath.<String>read(body, "$.type"))
        .isEqualTo("urn:tableflow:problem:internal-server-error");
  }

  @Test
  void handle_unexpectedException_logsTypesAndFramesButNoMessage(CapturedOutput output) {
    var cause = new IllegalArgumentException("token=SECRET-IN-CAUSE");
    var error = new IllegalStateException("GET /x?token=SECRET-IN-MESSAGE", cause);
    error.addSuppressed(new RuntimeException("token=SECRET-IN-CHECKPOINT"));

    handle(error);

    assertThat(output)
        .contains("status=500", "path=/api/v1/orders", IllegalArgumentException.class.getName())
        .contains("at " + ProblemDetailErrorHandlerTest.class.getName())
        .doesNotContain("SECRET");
  }

  @Test
  void handle_serviceUnreachable_logsTheCauseTypeOnly(CapturedOutput output) {
    handle(new IOException("refused 10.0.0.5?token=SECRET"));

    assertThat(output)
        .contains("status=502", IOException.class.getName())
        .doesNotContain("SECRET", "at " + ProblemDetailErrorHandlerTest.class.getName());
  }

  @Test
  void handle_wrappedConnectionFailure_returnsBadGateway() {
    handle(new IllegalStateException(new IOException("reset")));

    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
  }

  @Test
  void handle_connectTimeout_returnsBadGateway() {
    handle(new ConnectTimeoutException("connection timed out"));

    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
  }

  @Test
  void handle_connectionAborted_answersBadGatewayWithoutLoggingAFailure(CapturedOutput output) {
    handle(AbortedException.beforeSend());

    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
    assertThat(output).doesNotContain("Gateway error");
  }

  /** Goes through the request handling of Spring, which logs whatever the handler lets through. */
  @Test
  void handle_connectionAbortedAndCallerGone_leavesNothingForSpringToLog(CapturedOutput output) {
    var application =
        WebHttpHandlerBuilder.webHandler(any -> Mono.error(AbortedException.beforeSend()))
            .exceptionHandler(handler)
            .build();
    var response = new MockServerHttpResponse();
    response.setWriteHandler(body -> Mono.error(AbortedException.beforeSend()));
    var request = MockServerHttpRequest.post("/api/v1/orders?token=SECRET-IN-QUERY").build();

    application.handle(request, response).block();

    assertThat(output).doesNotContain("500 Server Error", "SECRET-IN-QUERY", "ERROR");
  }

  @Test
  void handle_serviceSilentBeforeResponding_returnsGatewayTimeout() {
    handle(ReadTimeoutException.INSTANCE);

    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
  }

  @Test
  void handle_errorWithHeaders_keepsThem() {
    handle(new MethodNotAllowedException(HttpMethod.PUT, Set.of(HttpMethod.GET)));

    assertThat(exchange.getResponse().getHeaders().get(HttpHeaders.ALLOW))
        .isEqualTo(List.of("GET"));
  }

  @ParameterizedTest
  @CsvSource({"//, /", "///api//v1, /api//v1"})
  void handle_pathStartingWithTwoSlashes_stillReturnsAProblem(String path, String instance) {
    var doubleSlash = exchangeFor("http://localhost" + path);

    handler.handle(doubleSlash, new ResponseStatusException(HttpStatus.NOT_FOUND)).block();

    assertThat(doubleSlash.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(JsonPath.<String>read(body(doubleSlash), "$.instance")).isEqualTo(instance);
  }

  @Test
  void handle_statusWithoutStandardName_keepsTheStatusWithAGenericTitle() {
    handle(new ResponseStatusException(HttpStatusCode.valueOf(599)));

    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatusCode.valueOf(599));
    assertThat(JsonPath.<String>read(body(exchange), "$.title")).isEqualTo("Error");
  }

  @Test
  void handle_responseAlreadyCommitted_propagatesTheError() {
    exchange.getResponse().setComplete().block();
    var error = new IllegalStateException("too late");

    assertThatThrownBy(() -> handle(error)).isSameAs(error);
  }

  private void handle(Throwable error) {
    handler.handle(exchange, error).block();
  }

  private static MockServerWebExchange exchangeFor(String uri) {
    return MockServerWebExchange.from(
        MockServerHttpRequest.method(HttpMethod.GET, java.net.URI.create(uri)));
  }

  private static String body(MockServerWebExchange of) {
    return of.getResponse().getBodyAsString().block();
  }
}
