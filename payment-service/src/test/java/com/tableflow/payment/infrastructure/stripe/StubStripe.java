package com.tableflow.payment.infrastructure.stripe;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * A Stripe that misbehaves on demand, which stripe-mock cannot. Records what it receives; answers
 * each request with the next planned reply, then with success.
 */
final class StubStripe implements AutoCloseable {

  /** What arrived. */
  record Request(
      String method, String path, Map<String, String> form, String idempotencyKey, String bearer) {}

  private record Reply(int status, String body, Duration delay, boolean replayed) {}

  static final String INTENT =
      """
      {"id":"pi_stub_1","object":"payment_intent","client_secret":"pi_stub_1_secret_HIDDEN"}
      """;

  private final HttpServer server;
  private final ExecutorService threads = Executors.newCachedThreadPool();
  private final CountDownLatch closing = new CountDownLatch(1);
  private final Deque<Reply> planned = new ArrayDeque<>();
  private final List<Request> requests = new CopyOnWriteArrayList<>();

  private StubStripe() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/", this::handle);
    server.setExecutor(threads);
    server.start();
  }

  static StubStripe start() {
    try {
      return new StubStripe();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  URI url() {
    return URI.create("http://%s:%d".formatted("127.0.0.1", server.getAddress().getPort()));
  }

  List<Request> requests() {
    return requests;
  }

  synchronized StubStripe answering(int status, String body) {
    planned.add(new Reply(status, body, Duration.ZERO, false));
    return this;
  }

  /** The stored result of an earlier request with the same key, marked as Stripe marks it. */
  synchronized StubStripe replaying(int status, String body) {
    planned.add(new Reply(status, body, Duration.ZERO, true));
    return this;
  }

  /** An answer that comes only after the client has stopped waiting. */
  synchronized StubStripe silentFor(Duration delay) {
    planned.add(new Reply(200, INTENT, delay, false));
    return this;
  }

  static String error(String type, String code) {
    return "{\"error\":{\"type\":\"%s\",\"code\":\"%s\",\"message\":\"stub\"}}"
        .formatted(type, code);
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      requests.add(
          new Request(
              exchange.getRequestMethod(),
              exchange.getRequestURI().getPath(),
              form(body),
              exchange.getRequestHeaders().getFirst("Idempotency-Key"),
              exchange.getRequestHeaders().getFirst("Authorization")));
      Reply reply = next();
      if (waited(reply.delay())) {
        byte[] answer = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        if (reply.replayed()) {
          exchange.getResponseHeaders().add("Idempotent-Replayed", "true");
        }
        // -1: no body at all.
        exchange.sendResponseHeaders(reply.status(), answer.length == 0 ? -1 : answer.length);
        if (answer.length > 0) {
          exchange.getResponseBody().write(answer);
        }
      }
    }
  }

  private synchronized Reply next() {
    Reply reply = planned.poll();
    return reply != null ? reply : new Reply(200, INTENT, Duration.ZERO, false);
  }

  /** False if the stub closed meanwhile. */
  private boolean waited(Duration delay) {
    try {
      return !closing.await(delay.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private static Map<String, String> form(String body) {
    return Arrays.stream(body.split("&"))
        .filter(pair -> !pair.isEmpty())
        .map(pair -> pair.split("=", 2))
        .collect(
            Collectors.toMap(
                pair -> URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
  }

  @Override
  public void close() {
    closing.countDown();
    server.stop(0);
    threads.shutdownNow();
  }
}
