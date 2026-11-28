package com.tableflow.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.tableflow.testsupport.PostgresTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.listener.ContainerProperties.AckMode;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(PostgresTestConfiguration.class)
class PaymentServiceApplicationIT {

  @Autowired private TestRestTemplate rest;
  @Autowired private KafkaProperties kafka;

  @Test
  void healthEndpoint_applicationStarted_reportsUp() {
    var response = rest.getForEntity("/actuator/health", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(JsonPath.<String>read(response.getBody(), "$.status")).isEqualTo("UP");
  }

  @Test
  void readiness_withoutABroker_isUpAsOnlyTheDatabaseCounts() {
    var response = rest.getForEntity("/actuator/health/readiness", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
  }

  /** The consumer tests override some of these, so what a deployment gets is checked here. */
  @Test
  void consumerSettings_asShipped_neverSkipOrCommitEarly() {
    assertThat(kafka.getConsumer().getAutoOffsetReset()).isEqualTo("earliest");
    assertThat(kafka.getConsumer().getEnableAutoCommit()).isFalse();
    assertThat(kafka.getListener().getAckMode()).isEqualTo(AckMode.MANUAL_IMMEDIATE);
    assertThat(kafka.getProducer().getAcks()).isEqualTo("all");
  }
}
