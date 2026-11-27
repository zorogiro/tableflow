package com.tableflow.testsupport.fixtures.violating.application;

import org.apache.kafka.clients.producer.ProducerRecord;

/** Architecture rule fixture. */
public class ApplicationUsesKafka {
  ProducerRecord<String, String> record;
}
