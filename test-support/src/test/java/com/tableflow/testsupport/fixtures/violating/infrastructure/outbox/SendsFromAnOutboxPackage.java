package com.tableflow.testsupport.fixtures.violating.infrastructure.outbox;

import org.springframework.kafka.core.KafkaTemplate;

/** Architecture rule fixture. */
public class SendsFromAnOutboxPackage {
  public void send(KafkaTemplate<String, String> kafka) {
    kafka.send("dishes", "soup");
  }
}
