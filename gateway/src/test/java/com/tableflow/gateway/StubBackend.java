package com.tableflow.gateway;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** A stand-in service that records what the gateway forwards to it. */
final class StubBackend implements AutoCloseable {

  /** A request to a path ending like this is never answered while the test runs. */
  static final String UNANSWERED_SUFFIX = "/never-answers";

  /** A path ending like this gets the service's own 409 problem. */
  static final String CONFLICT_SUFFIX = "/conflict";

  static final String CONFLICT_BODY = "{\"type\":\"urn:tableflow:problem:order-closed\"}";

  /** A path ending like this gets headers and half a body, then silence. */
  static final String STALLED_BODY_SUFFIX = "/stalls";

  /** The service's own correlation header, which the gateway must override. */
  static final String BACKEND_CORRELATION_ID = "set-by-backend";

  record ReceivedRequest(
      String method,
      String path,
      String query,
      String correlationId,
      String signature,
      String staffKey,
      String body) {}

  private final String name;
  private final HttpServer server;
  private final ExecutorService executor = Executors.newCachedThreadPool();
  private final CountDownLatch closing = new CountDownLatch(1);
  private final List<ReceivedRequest> requests = new CopyOnWriteArrayList<>();

  private StubBackend(String name, HttpServer server) {
    this.name = name;
    this.server = server;
  }

  static StubBackend start(String name) {
    try {
      var address = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
      var backend = new StubBackend(name, HttpServer.create(address, 0));
      backend.server.createContext("/", backend::handle);
      backend.server.setExecutor(backend.executor);
      backend.server.start();
      return backend;
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot start the stub backend", e);
    }
  }

  int port() {
    return server.getAddress().getPort();
  }

  String url() {
    return "http://localhost:" + port();
  }

  List<ReceivedRequest> requests() {
    return List.copyOf(requests);
  }

  void forgetRequests() {
    requests.clear();
  }

  @Override
  public void close() {
    closing.countDown();
    server.stop(0);
    executor.shutdownNow();
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      var uri = exchange.getRequestURI();
      var headers = exchange.getRequestHeaders();
      requests.add(
          new ReceivedRequest(
              exchange.getRequestMethod(),
              uri.getRawPath(),
              uri.getRawQuery(),
              headers.getFirst("X-Correlation-Id"),
              headers.getFirst("Stripe-Signature"),
              headers.getFirst("X-Staff-Key"),
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
      if (uri.getPath().endsWith(UNANSWERED_SUFFIX)) {
        awaitClose();
        return;
      }
      if (uri.getPath().endsWith(CONFLICT_SUFFIX)) {
        respond(exchange, 409, "application/problem+json", CONFLICT_BODY);
        return;
      }
      if (uri.getPath().endsWith(STALLED_BODY_SUFFIX)) {
        // Length 0 means chunked: the response stays open until the exchange closes.
        exchange.sendResponseHeaders(200, 0);
        exchange.getResponseBody().write("{\"half\":".getBytes(StandardCharsets.UTF_8));
        exchange.getResponseBody().flush();
        awaitClose();
        return;
      }
      respond(exchange, 200, "application/json", "{\"service\":\"" + name + "\"}");
    }
  }

  private static void respond(HttpExchange exchange, int status, String contentType, String text)
      throws IOException {
    byte[] body = text.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", contentType);
    exchange.getResponseHeaders().set("X-Correlation-Id", BACKEND_CORRELATION_ID);
    exchange.sendResponseHeaders(status, body.length);
    exchange.getResponseBody().write(body);
  }

  private void awaitClose() {
    try {
      closing.await(30, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
