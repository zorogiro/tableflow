package com.tableflow.testsupport;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Stands in for the config server and the Eureka registry in a client's integration test. It speaks
 * just enough of both HTTP APIs and records what it was asked.
 */
public final class FakePlatform implements AutoCloseable {

  private static final String REGISTRY_PATH = "/eureka/";
  private final Map<String, Integer> instances = new ConcurrentHashMap<>();

  private final ObjectMapper json = new ObjectMapper();
  private final Map<String, Map<String, String>> configurations = new ConcurrentHashMap<>();
  private final List<String> requests = new CopyOnWriteArrayList<>();
  private final HttpServer server;

  private FakePlatform(HttpServer server) {
    this.server = server;
  }

  /** Starts on a free loopback port. */
  public static FakePlatform start() {
    try {
      var address = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
      var platform = new FakePlatform(HttpServer.create(address, 0));
      platform.server.createContext("/", platform::handle);
      platform.server.start();
      return platform;
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot start the fake platform", e);
    }
  }

  /** Base URL, to use as the config server address. */
  public String url() {
    return "http://localhost:" + server.getAddress().getPort();
  }

  /** The Eureka service URL. */
  public String registryUrl() {
    return url() + REGISTRY_PATH;
  }

  /** Sets the properties returned to the named application. */
  public void serveConfiguration(String applicationName, Map<String, String> properties) {
    configurations.put(applicationName, Map.copyOf(properties));
  }

  /**
   * Lists one running instance of a service on this machine. Register before the client starts, or
   * wait for its next registry download.
   */
  public void registerInstance(String serviceName, int port) {
    instances.put(serviceName, port);
  }

  /** Every request received, as {@code "METHOD /path"}. */
  public List<String> requests() {
    return List.copyOf(requests);
  }

  /**
   * Starts an application on a random port with the config and registry clients switched on and
   * pointed here. The caller closes the context.
   */
  public ConfigurableApplicationContext startClient(
      Class<?> application, String... extraArguments) {
    var arguments =
        new ArrayList<>(
            List.of(
                "--server.port=0",
                "--CONFIG_SERVER_URL=" + url(),
                "--spring.cloud.config.enabled=true",
                "--eureka.client.enabled=true"));
    arguments.addAll(List.of(extraArguments));
    return new SpringApplicationBuilder(application).run(arguments.toArray(String[]::new));
  }

  @Override
  public void close() {
    server.stop(0);
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      String method = exchange.getRequestMethod();
      String path = exchange.getRequestURI().getPath();
      exchange.getRequestBody().readAllBytes();
      requests.add(method + " " + path);

      if (path.startsWith(REGISTRY_PATH)) {
        answerRegistry(exchange, method);
      } else {
        answerConfiguration(exchange, path);
      }
    }
  }

  private void answerRegistry(HttpExchange exchange, String method) throws IOException {
    switch (method) {
      case "GET" -> respond(exchange, 200, toJson(registry()));
      case "POST" -> exchange.sendResponseHeaders(204, -1);
      default -> exchange.sendResponseHeaders(200, -1);
    }
  }

  /** The JSON form of {@code GET /eureka/apps}. */
  private Map<String, Object> registry() {
    var applications =
        instances.entrySet().stream()
            .map(entry -> application(entry.getKey(), entry.getValue()))
            .toList();
    return Map.of(
        "applications",
        Map.of(
            "versions__delta",
            "1",
            "apps__hashcode",
            applications.isEmpty() ? "" : "UP_" + applications.size() + "_",
            "application",
            applications));
  }

  private static Map<String, Object> application(String serviceName, int port) {
    String name = serviceName.toUpperCase(Locale.ROOT);
    var instance =
        Map.of(
            "instanceId",
            serviceName + ":" + port,
            "app",
            name,
            "hostName",
            "localhost",
            "ipAddr",
            "127.0.0.1",
            "status",
            "UP",
            "vipAddress",
            serviceName,
            "port",
            Map.of("$", port, "@enabled", "true"),
            "securePort",
            Map.of("$", 443, "@enabled", "false"),
            "dataCenterInfo",
            Map.of(
                "@class",
                "com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo",
                "name",
                "MyOwn"));
    return Map.of("name", name, "instance", List.of(instance));
  }

  /** The config server path is {@code /{application}/{profile}[/{label}]}. */
  private void answerConfiguration(HttpExchange exchange, String path) throws IOException {
    String[] segments = path.split("/");
    var properties = segments.length > 1 ? configurations.get(segments[1]) : null;
    if (properties == null) {
      exchange.sendResponseHeaders(404, -1);
      return;
    }
    var body =
        Map.of(
            "name", segments[1],
            "profiles", List.of("default"),
            "propertySources", List.of(Map.of("name", "fake", "source", properties)));
    respond(exchange, 200, toJson(body));
  }

  private String toJson(Object value) throws JsonProcessingException {
    return json.writeValueAsString(value);
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
  }
}
