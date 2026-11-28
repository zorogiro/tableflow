package com.tableflow.testsupport.fixtures.violating.infrastructure.retry;

import org.springframework.kafka.core.ProducerFactory;

/** Architecture rule fixture. */
public class SendsFromARetryPackage {
  public void configure(ProducerFactory<String, String> factory) {
    factory.createProducer();
  }
}
