package com.tableflow.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties =
        "spring.cloud.config.server.native.search-locations="
            + "classpath:/test-config-repo/shared/,classpath:/test-config-repo/{application}/")
class ConfigServerApplicationIT {

  @Autowired private TestRestTemplate rest;

  @Test
  void healthEndpoint_applicationStarted_reportsUp() {
    var response = rest.getForEntity("/actuator/health", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(JsonPath.<String>read(response.getBody(), "$.status")).isEqualTo("UP");
  }

  @Test
  void environmentEndpoint_keyDefinedTwice_listsTheServiceFileBeforeTheSharedOne() {
    var response = rest.getForEntity("/sample-service/default", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    // Clients give earlier sources priority over later ones.
    assertThat(
            JsonPath.<List<String>>read(
                response.getBody(), "$.propertySources[*].source['sample.greeting']"))
        .containsExactly("hello-from-config-server", "shared-default");
  }
}
