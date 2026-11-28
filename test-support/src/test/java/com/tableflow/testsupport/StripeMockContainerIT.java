package com.tableflow.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class StripeMockContainerIT {

  @Test
  void baseUrl_theStartedMock_answersLikeStripe() throws IOException, InterruptedException {
    var request =
        HttpRequest.newBuilder(URI.create(StripeMockContainer.baseUrl() + "/v1/payment_intents"))
            // stripe-mock accepts any test-mode key.
            .header("Authorization", "Bearer sk_test_123")
            .timeout(Duration.ofSeconds(10))
            .build();

    try (var client = HttpClient.newHttpClient()) {
      var response = client.send(request, HttpResponse.BodyHandlers.ofString());

      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(response.body()).contains("payment_intent");
    }
  }

  @Test
  void baseUrl_askedAgain_isTheSameContainer() {
    assertThat(StripeMockContainer.baseUrl()).isEqualTo(StripeMockContainer.baseUrl());
  }
}
