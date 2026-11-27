package com.tableflow.testsupport;

import com.github.dockerjava.api.command.InspectContainerResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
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
    return new StrictTopicsRedpanda()
        .withCommand("redpanda", "start", "--mode=dev-container", "--smp=1", "--memory=" + MEMORY)
        .withCreateContainerCmdModifier(LoopbackPorts::bind)
        .withLabel(TestContainerLabel.KEY, TestContainerLabel.VALUE)
        .withReuse(true);
  }

  /**
   * Testcontainers starts Redpanda with automatic topic creation on. Switched off here, so that a
   * topic nobody declared makes a test fail.
   */
  private static final class StrictTopicsRedpanda extends RedpandaContainer {

    private StrictTopicsRedpanda() {
      super(IMAGE);
    }

    @Override
    protected void containerIsStarted(InspectContainerResponse containerInfo, boolean reused) {
      super.containerIsStarted(containerInfo, reused);
      try {
        var result =
            execInContainer(
                "rpk", "cluster", "config", "set", "auto_create_topics_enabled", "false");
        if (result.getExitCode() != 0) {
          throw new IllegalStateException(
              "Cannot switch topic auto-creation off: " + result.getStderr());
        }
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(e);
      }
    }
  }
}
