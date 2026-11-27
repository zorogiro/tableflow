package com.tableflow.testsupport.fixtures.violating;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.kafka.core.KafkaTemplate;

/** Architecture rule fixture. */
@SpringBootApplication
public class ViolatingApplication {
  public void onStart(KafkaTemplate<String, String> kafka) {
    kafka.send("dishes", "soup");
  }
}
