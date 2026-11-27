package com.tableflow.testsupport.fixtures.violating.infrastructure.messaging;

import org.springframework.kafka.core.KafkaTemplate;

/** Architecture rule fixture. */
public class SendsWithTemplate {
  KafkaTemplate<String, String> kafka;
}
