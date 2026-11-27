package com.tableflow.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

/** Checks the real {@code config/} folder, with the default search locations. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ConfigRepositoryIT {

  @Autowired private TestRestTemplate rest;

  @ParameterizedTest
  @CsvSource({
    "gateway, com.tableflow.gateway",
    "order-service, com.tableflow.order",
    "payment-service, com.tableflow.payment",
    "kitchen-service, com.tableflow.kitchen"
  })
  void environmentEndpoint_clientApplication_servesSharedAndOwnSettings(
      String application, String loggerName) {
    var response = rest.getForEntity("/{application}/default", String.class, application);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    List<Map<String, Object>> sources =
        JsonPath.read(response.getBody(), "$.propertySources[*].source");
    assertThat(sources)
        .anySatisfy(
            source -> assertThat(source).containsKey("eureka.client.service-url.defaultZone"))
        .anySatisfy(source -> assertThat(source).containsKey("logging.level." + loggerName));
    // Clients give earlier sources priority, so the service's own file must come first.
    assertThat(JsonPath.<List<String>>read(response.getBody(), "$.propertySources[*].name"))
        .satisfiesExactly(
            own -> assertThat(own).endsWith(application + "/application.yml"),
            shared -> assertThat(shared).endsWith("shared/application.yml"));
  }

  @ParameterizedTest
  @CsvSource({"order-service, com.tableflow.payment", "payment-service, com.tableflow.order"})
  void environmentEndpoint_clientApplication_doesNotServeAnotherServicesSettings(
      String application, String foreignLoggerName) {
    var response = rest.getForEntity("/{application}/default", String.class, application);

    List<Map<String, Object>> sources =
        JsonPath.read(response.getBody(), "$.propertySources[*].source");
    assertThat(sources)
        .isNotEmpty()
        .noneSatisfy(
            source -> assertThat(source).containsKey("logging.level." + foreignLoggerName));
  }
}
