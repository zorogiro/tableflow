package com.tableflow.testsupport.fixtures.violating.infrastructure.messaging;

import org.springframework.kafka.core.KafkaOperations;

/** Architecture rule fixture. */
public class SendsWithOperations {
  KafkaOperations<String, String> kafka;
}
