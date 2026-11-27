package com.tableflow.testsupport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.redpanda.RedpandaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * A Kafka-compatible broker (Redpanda) wired into {@code spring.kafka.bootstrap-servers}. Import it
 * in an integration test: {@code @Import(KafkaTestConfiguration.class)}.
 *
 * <p>All services share one reused broker, so topics keep messages from other services and from
 * earlier runs. A test must pick its own records by ID and never expect a topic to be empty.
 */
@TestConfiguration(proxyBeanMethods = false)
public class KafkaTestConfiguration {

  /** Keep in step with docker-compose.yml. */
  static final DockerImageName IMAGE = DockerImageName.parse("redpandadata/redpanda:v26.2.7");

  static final String MEMORY = "512M";

  @Bean
  @ServiceConnection
  RedpandaContainer kafkaContainer() {
    // Replaces the default command to cut broker memory from 1G, for the 8 GB machine.
    return new RedpandaContainer(IMAGE)
        .withCommand("redpanda", "start", "--mode=dev-container", "--smp=1", "--memory=" + MEMORY)
        .withCreateContainerCmdModifier(LoopbackPorts::bind)
        .withLabel(TestContainerLabel.KEY, TestContainerLabel.VALUE)
        .withReuse(true);
  }
}
