package com.tableflow.testsupport.fixtures.violating.infrastructure.messaging;

import org.springframework.kafka.core.ProducerFactory;

/** Architecture rule fixture. */
public class BuildsProducer {
  ProducerFactory<String, String> factory;
}
