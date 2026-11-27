package com.tableflow.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.dockerjava.api.model.Ports;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.testcontainers.containers.GenericContainer;

@SpringBootTest(
    classes = ContainersTestApplication.class,
    properties = {
      "spring.application.name=test-support",
      "spring.kafka.consumer.auto-offset-reset=earliest",
      "spring.kafka.producer.properties.max.block.ms=2000"
    })
@Import({PostgresTestConfiguration.class, KafkaTestConfiguration.class})
class ContainersIT {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private KafkaTemplate<Object, Object> kafka;
  @Autowired private ConsumerFactory<Object, Object> consumers;
  @Autowired private KafkaAdmin admin;
  @Autowired private List<GenericContainer<?>> containers;

  @Test
  void containerConfigurations_imported_publishPortsOnLoopbackOnly() {
    assertThat(containers).hasSize(2).allSatisfy(ContainersIT::assertLoopbackOnly);
  }

  private static void assertLoopbackOnly(GenericContainer<?> container) {
    var bindings =
        container.getContainerInfo().getHostConfig().getPortBindings().getBindings().values();
    assertThat(bindings)
        .isNotEmpty()
        .allSatisfy(
            ofOnePort ->
                assertThat(ofOnePort)
                    .extracting(Ports.Binding::getHostIp)
                    .containsOnly("127.0.0.1"));
  }

  @Test
  void postgresConfiguration_imported_connectsToDatabaseNamedAfterTheApplication() {
    var database = jdbc.queryForObject("select current_database()", String.class);

    assertThat(database).isEqualTo("test_support");
  }

  @Test
  void kafkaConfiguration_imported_createsNoTopicOnItsOwn() {
    String undeclared = "undeclared-" + UUID.randomUUID();

    assertThatThrownBy(() -> kafka.send(undeclared, "key", "value").get())
        .hasStackTraceContaining("not present in metadata");
  }

  @Test
  void kafkaConfiguration_imported_deliversAPublishedRecord() throws Exception {
    // The broker is reused between runs, so the topic and group must be unique.
    String topic = "containers-it-" + UUID.randomUUID();
    // The broker creates no topic on its own.
    admin.createOrModifyTopics(new NewTopic(topic, 1, (short) 1));
    kafka.send(topic, "key", "value").get();

    try (var consumer = consumers.createConsumer(topic, "it")) {
      consumer.subscribe(List.of(topic));

      ConsumerRecord<Object, Object> record =
          KafkaTestUtils.getSingleRecord(consumer, topic, Duration.ofSeconds(30));

      assertThat(record.value()).isEqualTo("value");
    }
  }
}
