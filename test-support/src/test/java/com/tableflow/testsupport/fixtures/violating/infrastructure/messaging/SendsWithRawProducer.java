package com.tableflow.testsupport.fixtures.violating.infrastructure.messaging;

import org.apache.kafka.clients.producer.KafkaProducer;

/** Architecture rule fixture. */
public class SendsWithRawProducer {
  KafkaProducer<String, String> producer;
}
