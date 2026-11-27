package com.tableflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.tableflow.testsupport.FakePlatform;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;
import reactor.core.publisher.Flux;

/** Routing through discovery: the gateway's real Eureka client reads a fake registry. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class GatewayRoutingIT {

  private static final String CORRELATION_HEADER = "X-Correlation-Id";

  private static final FakePlatform PLATFORM = FakePlatform.start();
  private static final Map<String, StubBackend> BACKENDS =
      Map.of(
          "order-service", StubBackend.start("order-service"),
          "payment-service", StubBackend.start("payment-service"),
          "kitchen-service", StubBackend.start("kitchen-service"));

  static {
    BACKENDS.forEach((name, backend) -> PLATFORM.registerInstance(name, backend.port()));
  }

  @Autowired private WebTestClient webClient;
  @LocalServerPort private int port;

  @DynamicPropertySource
  static void useTheFakeRegistry(DynamicPropertyRegistry registry) {
    registry.add("eureka.client.enabled", () -> true);
    registry.add("eureka.client.register-with-eureka", () -> false);
    registry.add("eureka.client.disable-delta", () -> true);
    registry.add("eureka.client.service-url.defaultZone", PLATFORM::registryUrl);
  }

  @BeforeEach
  void forgetEarlierRequests() {
    BACKENDS.values().forEach(StubBackend::forgetRequests);
  }

  @AfterAll
  static void stopServers() {
    BACKENDS.values().forEach(StubBackend::close);
    PLATFORM.close();
  }

  @ParameterizedTest
  @CsvSource({
    "/api/v1/menu, order-service",
    "/api/v1/menu/items/soup.v2..draft, order-service",
    "/api/v1/orders, order-service",
    "/api/v1/orders/42, order-service",
    "/api/v1/table-sessions, order-service",
    "/api/v1/tables/42/code, order-service",
    "/api/v1/payments, payment-service",
    "/api/v1/payments/42/shares, payment-service",
    "/api/v1/kitchen/tickets, kitchen-service"
  })
  void route_publicPath_reachesItsServiceWithPathUnchanged(String path, String service) {
    get(path).expectStatus().isOk().expectBody().jsonPath("$.service").isEqualTo(service);

    assertThat(BACKENDS.get(service).requests())
        .singleElement()
        .satisfies(request -> assertThat(request.path()).isEqualTo(path));
  }

  @Test
  void route_queryString_isForwarded() {
    get("/api/v1/menu?page=2&size=10").expectStatus().isOk();

    assertThat(BACKENDS.get("order-service").requests().getFirst().query())
        .isEqualTo("page=2&size=10");
  }

  @Test
  void route_stripeWebhook_forwardsBodyAndSignatureUntouched() {
    // Signature verification in payment-service needs the exact bytes.
    String payload = "{\"id\" : \"evt_1\",\n  \"amount\": 1250 }";

    webClient
        .post()
        .uri("/api/v1/webhooks/stripe")
        .header("Stripe-Signature", "t=1,v1=abc")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(payload)
        .exchange()
        .expectStatus()
        .isOk();

    assertThat(BACKENDS.get("payment-service").requests())
        .singleElement()
        .satisfies(
            request -> {
              assertThat(request.method()).isEqualTo(HttpMethod.POST.name());
              assertThat(request.body()).isEqualTo(payload);
              assertThat(request.signature()).isEqualTo("t=1,v1=abc");
            });
  }

  @ParameterizedTest
  @CsvSource({
    "/actuator/env, /actuator/env",
    "/api/v1/unknown, /api/v1/unknown",
    "/api/v2/orders, /api/v2/orders",
    "/api/v1/webhooks/other, /api/v1/webhooks/other",
    "/api/v1/ordersX, /api/v1/ordersX",
    "/order-service/api/v1/orders, /order-service/api/v1/orders",
    "//, /",
    "//?token=SECRET, /"
  })
  void route_unroutedPath_returnsNotFoundProblemWithoutForwarding(String path, String instance) {
    get(path, "unrouted-1")
        .expectStatus()
        .isNotFound()
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectHeader()
        .valueEquals(CORRELATION_HEADER, "unrouted-1")
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("urn:tableflow:problem:not-found")
        .jsonPath("$.status")
        .isEqualTo(404)
        // Never the query string: it may hold a token.
        .jsonPath("$.instance")
        .isEqualTo(instance)
        .jsonPath("$.traceId")
        .isEqualTo("unrouted-1");

    assertNothingForwarded();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/api/v1/orders/..;/..;/actuator/env",
        "/api/v1/orders/%2e%2e/%2e%2e/actuator",
        "/api/v1/orders/%2E./actuator",
        "/api/v1/orders/..%2f..%2factuator",
        "/api/v1/orders/%2F..%2Factuator",
        "/api/v1/orders/%5c..%5cactuator",
        "/api/v1/orders/%3b/actuator",
        "/api/v1/orders/%252e%252e/actuator",
        "/api/v1/orders;jsessionid=1"
      })
  void route_pathReadDifferentlyDownstream_isRejectedWithoutForwarding(String path) {
    get(path)
        .expectStatus()
        .isBadRequest()
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectHeader()
        .exists(CORRELATION_HEADER)
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("urn:tableflow:problem:bad-request");

    assertNothingForwarded();
  }

  @ParameterizedTest
  @ValueSource(strings = {"GET", "DELETE", "PUT"})
  void route_webhookWithAnotherMethod_isNotForwarded(String method) {
    webClient
        .method(HttpMethod.valueOf(method))
        .uri("/api/v1/webhooks/stripe")
        .exchange()
        .expectStatus()
        .isNotFound();

    assertNothingForwarded();
  }

  @ParameterizedTest
  @CsvSource({
    "GET, /api/v1/payments, payment-service",
    "POST, /api/v1/webhooks/stripe, payment-service",
    "GET, /api/v1/kitchen/tickets, kitchen-service"
  })
  void route_staffKeyForAnotherService_isStripped(String method, String path, String service) {
    webClient
        .method(HttpMethod.valueOf(method))
        .uri(path)
        .header("X-Staff-Key", "secret")
        .exchange()
        .expectStatus()
        .isOk();

    assertThat(BACKENDS.get(service).requests().getFirst().staffKey()).isNull();
  }

  @Test
  void route_staffKeyForOrderService_isForwarded() {
    webClient.get().uri("/api/v1/tables/42/code").header("X-Staff-Key", "secret").exchange();

    assertThat(BACKENDS.get("order-service").requests().getFirst().staffKey()).isEqualTo("secret");
  }

  @Test
  void route_bodyLargerThanTheLimit_isRefusedWithoutForwarding() {
    webClient
        .post()
        .uri("/api/v1/orders")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue("x".repeat(300_000))
        .exchange()
        .expectStatus()
        .isEqualTo(413)
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON);

    assertNothingForwarded();
  }

  /** A chunked body declares no length, so the limit applies to the bytes as they pass. */
  @Test
  void route_chunkedBodyLargerThanTheLimit_isRefused() {
    var buffers = new DefaultDataBufferFactory();
    Flux<DataBuffer> chunks = Flux.range(0, 40).map(i -> buffers.wrap(new byte[10_000]));

    webClient
        .post()
        .uri("/api/v1/orders")
        .contentType(MediaType.APPLICATION_JSON)
        .body(BodyInserters.fromDataBuffers(chunks))
        .exchange()
        .expectStatus()
        .isEqualTo(413)
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON);
  }

  @Test
  void route_errorFromTheService_passesThroughUntouched() {
    get("/api/v1/orders" + StubBackend.CONFLICT_SUFFIX, "conflict-1")
        .expectStatus()
        .isEqualTo(409)
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectHeader()
        .valueEquals(CORRELATION_HEADER, "conflict-1")
        .expectBody()
        .json(StubBackend.CONFLICT_BODY);
  }

  @Test
  void correlationId_namedInTheConnectionHeader_isStillForwarded() {
    webClient
        .get()
        .uri("/api/v1/orders")
        .header(CORRELATION_HEADER, "kept-1")
        .header(HttpHeaders.CONNECTION, CORRELATION_HEADER)
        .exchange()
        .expectStatus()
        .isOk();

    assertThat(forwardedCorrelationId()).isEqualTo("kept-1");
  }

  @Test
  void correlationId_validValueFromCaller_isForwardedAndReturnedOnce() {
    webClient
        .get()
        .uri("/api/v1/orders")
        .header(CORRELATION_HEADER, "table-7.order_1")
        .exchange()
        .expectHeader()
        .valueEquals(CORRELATION_HEADER, "table-7.order_1");

    assertThat(forwardedCorrelationId()).isEqualTo("table-7.order_1");
  }

  static Stream<String> unusableCorrelationIds() {
    return Stream.of("two words", "x".repeat(65), "id{injected}", "");
  }

  @ParameterizedTest
  @MethodSource("unusableCorrelationIds")
  void correlationId_unusableValueFromCaller_isReplaced(String incoming) {
    var returned =
        webClient
            .get()
            .uri("/api/v1/orders")
            .header(CORRELATION_HEADER, incoming)
            .exchange()
            .returnResult(String.class)
            .getResponseHeaders()
            .get(CORRELATION_HEADER);

    assertThat(returned).singleElement().isNotEqualTo(incoming);
    assertThat(forwardedCorrelationId()).isEqualTo(returned.getFirst());
  }

  @Test
  void correlationId_absent_isGeneratedForwardedAndReturned() {
    List<String> returned =
        webClient
            .get()
            .uri("/api/v1/orders")
            .exchange()
            .returnResult(String.class)
            .getResponseHeaders()
            .get(CORRELATION_HEADER);

    assertThat(returned)
        .singleElement()
        .isNotEqualTo(StubBackend.BACKEND_CORRELATION_ID)
        .isEqualTo(forwardedCorrelationId());
  }

  private String forwardedCorrelationId() {
    return BACKENDS.get("order-service").requests().getFirst().correlationId();
  }

  private void assertNothingForwarded() {
    assertThat(BACKENDS.values()).allSatisfy(backend -> assertThat(backend.requests()).isEmpty());
  }

  private WebTestClient.ResponseSpec get(String path) {
    return get(path, "routing-it");
  }

  /** Sends the path exactly as written, without client-side encoding. */
  private WebTestClient.ResponseSpec get(String path, String correlationId) {
    return webClient
        .get()
        .uri(URI.create("http://localhost:" + port + path))
        .header(CORRELATION_HEADER, correlationId)
        .exchange();
  }
}
