package com.tableflow.gateway;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Unavailable services, and targets given as plain addresses (the form used without Eureka). */
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {
      "ORDER_SERVICE_URI=lb://order-service",
      "GATEWAY_RESPONSE_TIMEOUT=2s",
      "GATEWAY_READ_IDLE_TIMEOUT=3s",
      "GATEWAY_CONNECT_TIMEOUT_MS=2000"
    })
class GatewayFailureIT {

  private static final StubBackend KITCHEN = StubBackend.start("kitchen-service");
  private static final int CLOSED_PORT = closedPort();

  @Autowired private WebTestClient webClient;

  @DynamicPropertySource
  static void plainAddresses(DynamicPropertyRegistry registry) {
    registry.add("KITCHEN_SERVICE_URI", KITCHEN::url);
    registry.add("PAYMENT_SERVICE_URI", () -> "http://localhost:" + CLOSED_PORT);
  }

  @AfterAll
  static void stopBackend() {
    KITCHEN.close();
  }

  @Test
  void route_plainAddressTarget_reachesTheService() {
    webClient
        .get()
        .uri("/api/v1/kitchen/tickets")
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.service")
        .isEqualTo("kitchen-service");
  }

  @Test
  void route_noInstanceRegistered_returnsServiceUnavailableProblem() {
    expectProblem("/api/v1/orders", 503, "urn:tableflow:problem:service-unavailable");
  }

  @Test
  void route_serviceRefusesTheConnection_returnsBadGatewayProblem() {
    expectProblem("/api/v1/payments", 502, "urn:tableflow:problem:bad-gateway");
  }

  @Test
  void route_serviceDoesNotAnswerInTime_returnsGatewayTimeoutProblem() {
    expectProblem(
        "/api/v1/kitchen" + StubBackend.UNANSWERED_SUFFIX,
        504,
        "urn:tableflow:problem:gateway-timeout");
  }

  @Test
  void route_serviceStallsInsideTheBody_cutsTheResponseOff() {
    var result =
        webClient
            .mutate()
            // Longer than the read limit: the test fails if the gateway never gives up.
            .responseTimeout(Duration.ofSeconds(15))
            .build()
            .get()
            .uri("/api/v1/kitchen" + StubBackend.STALLED_BODY_SUFFIX)
            .exchange()
            .expectStatus()
            .isOk()
            .returnResult(String.class);
    var body = result.getResponseBody().then();

    assertThatThrownBy(() -> body.block(Duration.ofSeconds(10)))
        .hasStackTraceContaining("PrematureCloseException");
  }

  private void expectProblem(String path, int status, String type) {
    webClient
        .get()
        .uri(path)
        .header("X-Correlation-Id", "failure-1")
        .exchange()
        .expectStatus()
        .isEqualTo(status)
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectHeader()
        .valueEquals("X-Correlation-Id", "failure-1")
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo(type)
        .jsonPath("$.traceId")
        .isEqualTo("failure-1")
        // No exception message: it could reveal internal hosts and ports.
        .jsonPath("$.detail")
        .doesNotExist();
  }

  private static int closedPort() {
    try (var socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
