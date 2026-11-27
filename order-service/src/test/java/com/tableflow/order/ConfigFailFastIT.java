package com.tableflow.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tableflow.testsupport.FakePlatform;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import org.junit.jupiter.api.Test;

/** Behaviour when the config server and the registry cannot be reached. */
class ConfigFailFastIT {

  @Test
  void startup_failFastAndConfigServerUnreachable_refusesToStart() {
    var platform = unreachablePlatform();

    assertThatThrownBy(
            () -> platform.startClient(OrderServiceApplication.class, "--CONFIG_FAIL_FAST=true"))
        .hasStackTraceContaining("Could not locate PropertySource");
  }

  @Test
  void startup_platformUnreachableWithoutFailFast_startsHealthyOnItsOwnSettings() throws Exception {
    var platform = unreachablePlatform();

    try (var context =
            platform.startClient(
                OrderServiceApplication.class,
                TestDatabase.ARGUMENT,
                "--EUREKA_URL=" + platform.registryUrl());
        var http = HttpClient.newHttpClient()) {
      String port = context.getEnvironment().getRequiredProperty("local.server.port");
      var request =
          HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"));

      var response = http.send(request.build(), BodyHandlers.ofString());

      assertThat(response.statusCode()).isEqualTo(200);
    }
  }

  /** Closing the fake platform leaves an address with nothing listening. */
  private static FakePlatform unreachablePlatform() {
    var platform = FakePlatform.start();
    platform.close();
    return platform;
  }
}
