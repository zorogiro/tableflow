package com.tableflow.testsupport.fixtures.clean.infrastructure.retry;

import org.springframework.kafka.core.ProducerFactory;

/** Architecture rule fixture. */
public class DeadLetterSetup {
  public void configure(ProducerFactory<String, String> factory) {
    factory.createProducer();
  }
}
