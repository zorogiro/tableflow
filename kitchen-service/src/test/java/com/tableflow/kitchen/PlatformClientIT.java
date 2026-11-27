package com.tableflow.kitchen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.tableflow.testsupport.FakePlatform;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PlatformClientIT {

  @Test
  void startup_platformAvailable_appliesRemoteConfigurationAndRegisters() {
    try (var platform = FakePlatform.start()) {
      // The registry address arrives only through remote configuration.
      platform.serveConfiguration(
          "kitchen-service",
          Map.of(
              "tableflow.probe",
              "from-config-server",
              "eureka.client.service-url.defaultZone",
              platform.registryUrl()));

      try (var context = platform.startClient(KitchenServiceApplication.class)) {
        assertThat(context.getEnvironment().getProperty("tableflow.probe"))
            .isEqualTo("from-config-server");
        await()
            .atMost(Duration.ofSeconds(30))
            .untilAsserted(
                () ->
                    assertThat(platform.requests()).contains("POST /eureka/apps/KITCHEN-SERVICE"));
      }
    }
  }
}
