package com.tableflow.order.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.tableflow.testsupport.PostgresTestConfiguration;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * A request whose body never ends must be answered without being read. Spring Boot's form and
 * multipart handling would otherwise read it into memory before anyone is authenticated.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(PostgresTestConfiguration.class)
class RequestBodyLimitsIT {

  @LocalServerPort private int port;

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "PUT | /api/v1/menu/items/9f0c3a52-1111-4222-8333-944444444444 |"
            + " application/x-www-form-urlencoded | 401",
        "PATCH | /api/v1/unknown | application/x-www-form-urlencoded | 401",
        "DELETE | /api/v1/menu/items/9f0c3a52-1111-4222-8333-944444444444 |"
            + " application/x-www-form-urlencoded | 401",
        "POST | /api/v1/table-sessions/tokens | multipart/form-data; boundary=x | 415"
      })
  void unfinishedBody_anonymous_isAnsweredWithoutBeingRead(
      String method, String path, String contentType, int status) throws IOException {
    try (var socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
      // The read fails here if the server is still waiting for the rest of the body.
      socket.setSoTimeout(5_000);
      var request =
          """
          %s %s HTTP/1.1\r
          Host: localhost\r
          Content-Type: %s\r
          Transfer-Encoding: chunked\r
          \r
          5\r
          a=bcd\r
          """
              .formatted(method, path, contentType);
      socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
      socket.getOutputStream().flush();

      var statusLine =
          new BufferedReader(
                  new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
              .readLine();

      assertThat(statusLine).startsWith("HTTP/1.1 " + status);
    }
  }
}
