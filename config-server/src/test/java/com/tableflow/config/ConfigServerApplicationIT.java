package com.tableflow.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = "spring.cloud.config.server.native.search-locations=classpath:/config-repo/")
class ConfigServerApplicationIT {

  @Autowired private TestRestTemplate rest;

  @Test
  void healthEndpoint_applicationStarted_reportsUp() {
    var response = rest.getForEntity("/actuator/health", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(JsonPath.<String>read(response.getBody(), "$.status")).isEqualTo("UP");
  }

  @Test
  void environmentEndpoint_serviceHasConfigFile_servesItsProperties() {
    var response = rest.getForEntity("/sample-service/default", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).contains("hello-from-config-server");
  }
}
