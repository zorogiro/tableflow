package com.tableflow.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FakePlatformTest {

  private final FakePlatform platform = FakePlatform.start();
  private final HttpClient http = HttpClient.newHttpClient();

  @AfterEach
  void stop() {
    http.close();
    platform.close();
  }

  @Test
  void configurationEndpoint_knownApplication_returnsItsProperties() throws Exception {
    platform.serveConfiguration("order-service", Map.of("greeting", "hello"));

    var response = send("GET", "/order-service/default");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(JsonPath.<String>read(response.body(), "$.propertySources[0].source.greeting"))
        .isEqualTo("hello");
  }

  @ParameterizedTest
  @CsvSource({"/unknown-service/default", "/"})
  void configurationEndpoint_nothingToServe_returnsNotFound(String path) throws Exception {
    assertThat(send("GET", path).statusCode()).isEqualTo(404);
  }

  @ParameterizedTest
  @CsvSource({"GET,200", "POST,204", "PUT,200", "DELETE,200"})
  void registryEndpoint_anyEurekaCall_succeedsAndIsRecorded(String method, int status)
      throws Exception {
    var response = send(method, "/eureka/apps/ORDER-SERVICE");

    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(platform.requests()).containsExactly(method + " /eureka/apps/ORDER-SERVICE");
  }

  @Test
  void registryEndpoint_instanceRegistered_listsItAsUp() throws Exception {
    platform.registerInstance("order-service", 4321);

    var body = send("GET", "/eureka/apps/").body();

    assertThat(JsonPath.<String>read(body, "$.applications.application[0].name"))
        .isEqualTo("ORDER-SERVICE");
    assertThat(JsonPath.<String>read(body, "$.applications.application[0].instance[0].status"))
        .isEqualTo("UP");
    assertThat(JsonPath.<Integer>read(body, "$.applications.application[0].instance[0].port.$"))
        .isEqualTo(4321);
  }

  @Test
  void startClient_extraArgument_reachesTheApplication() {
    platform.serveConfiguration("fake-client", Map.of("greeting", "hello"));

    try (var context =
        platform.startClient(
            ContainersTestApplication.class,
            "--spring.application.name=fake-client",
            "--spring.main.web-application-type=none",
            "--spring.autoconfigure.exclude="
                + "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")) {
      assertThat(context.getEnvironment().getProperty("spring.application.name"))
          .isEqualTo("fake-client");
    }
  }

  private HttpResponse<String> send(String method, String path) throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create(platform.url() + path))
            .method(method, HttpRequest.BodyPublishers.noBody())
            .build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }
}
