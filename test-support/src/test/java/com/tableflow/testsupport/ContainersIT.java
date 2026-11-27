package com.tableflow.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.utils.KafkaTestUtils;

@SpringBootTest(
    classes = ContainersTestApplication.class,
    properties = {
      "spring.application.name=test-support",
      "spring.kafka.consumer.auto-offset-reset=earliest"
    })
@Import({PostgresTestConfiguration.class, KafkaTestConfiguration.class})
class ContainersIT {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private KafkaTemplate<Object, Object> kafka;
  @Autowired private ConsumerFactory<Object, Object> consumers;

  @Test
  void postgresConfiguration_imported_connectsToDatabaseNamedAfterTheApplication() {
    var database = jdbc.queryForObject("select current_database()", String.class);

    assertThat(database).isEqualTo("test_support");
  }

  @Test
  void kafkaConfiguration_imported_deliversAPublishedRecord() throws Exception {
    // The broker is reused between runs, so the topic and group must be unique.
    String topic = "containers-it-" + UUID.randomUUID();
    kafka.send(topic, "key", "value").get();

    try (var consumer = consumers.createConsumer(topic, "it")) {
      consumer.subscribe(List.of(topic));

      ConsumerRecord<Object, Object> record =
          KafkaTestUtils.getSingleRecord(consumer, topic, Duration.ofSeconds(30));

      assertThat(record.value()).isEqualTo("value");
    }
  }
}
