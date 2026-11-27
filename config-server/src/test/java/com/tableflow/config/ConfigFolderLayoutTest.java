package com.tableflow.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Spring Boot loads {@code ./config/application.*} and {@code ./config/*}{@code /application.*}
 * from the working directory. An application started from the repository root would silently pick
 * such files up, overriding the config server and mixing the settings of different services.
 */
class ConfigFolderLayoutTest {

  private static final Path CONFIG = Path.of("..", "config");

  @Test
  void rootConfigFolder_servedFiles_areOutOfReachOfSpringBootDefaultLocations() throws IOException {
    try (var paths = Files.walk(CONFIG, 2)) {
      assertThat(paths.filter(Files::isRegularFile))
          .noneMatch(path -> path.getFileName().toString().startsWith("application"));
    }
  }

  @Test
  void rootConfigFolder_repository_holdsSharedAndPerServiceFiles() {
    assertThat(CONFIG.resolve("repo"))
        .isDirectoryContaining(path -> path.endsWith("shared"))
        .isDirectoryContaining(path -> path.endsWith("gateway"))
        .isDirectoryContaining(path -> path.endsWith("order-service"))
        .isDirectoryContaining(path -> path.endsWith("payment-service"))
        .isDirectoryContaining(path -> path.endsWith("kitchen-service"));
  }
}
