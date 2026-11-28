package com.tableflow.testsupport;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * stripe-mock: checks each request against Stripe's API description and answers with sample
 * objects. It keeps no state and moves no money. One reused container per build.
 */
public final class StripeMockContainer {

  /** Keep in step with docker-compose.yml. */
  static final DockerImageName IMAGE = DockerImageName.parse("stripe/stripe-mock:v0.206.0");

  private static final int PORT = 12111;

  private static GenericContainer<?> container;

  private StripeMockContainer() {}

  /** Starts it if needed and returns its base address. */
  @SuppressWarnings("resource") // Reused: it outlives the build on purpose.
  public static synchronized String baseUrl() {
    if (container == null) {
      container =
          new GenericContainer<>(IMAGE)
              .withExposedPorts(PORT)
              .waitingFor(Wait.forListeningPort())
              .withCreateContainerCmdModifier(LoopbackPorts::bind)
              .withLabel(TestContainerLabel.KEY, TestContainerLabel.VALUE)
              .withReuse(true);
      container.start();
    }
    return "http://localhost:" + container.getMappedPort(PORT);
  }
}
