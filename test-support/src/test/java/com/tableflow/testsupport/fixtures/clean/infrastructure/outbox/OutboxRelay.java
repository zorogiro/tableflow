package com.tableflow.testsupport.fixtures.clean.infrastructure.outbox;

import org.springframework.kafka.core.KafkaTemplate;

/** Architecture rule fixture. */
public class OutboxRelay {
  public void relay(KafkaTemplate<String, String> kafka) {
    kafka.send("dishes", "soup");
  }
}
