package com.tableflow.testsupport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * A PostgreSQL container wired into the datasource. Import it in an integration test:
 * {@code @Import(PostgresTestConfiguration.class)}.
 *
 * <p>The database is named after {@code spring.application.name}. Testcontainers reuses a container
 * only when its configuration is identical, so each service keeps its own and their Flyway
 * histories never meet.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestConfiguration {

  /** Keep in step with docker-compose.yml. */
  static final DockerImageName IMAGE = DockerImageName.parse("postgres:17.12");

  @Bean
  @ServiceConnection
  PostgreSQLContainer<?> postgresContainer(Environment environment) {
    String applicationName = environment.getProperty("spring.application.name", "tableflow");
    return new PostgreSQLContainer<>(IMAGE)
        .withDatabaseName(applicationName.replace('-', '_'))
        .withCreateContainerCmdModifier(LoopbackPorts::bind)
        .withLabel(TestContainerLabel.KEY, TestContainerLabel.VALUE)
        .withReuse(true);
  }
}
