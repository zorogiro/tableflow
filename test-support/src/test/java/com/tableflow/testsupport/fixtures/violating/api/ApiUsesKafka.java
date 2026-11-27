package com.tableflow.testsupport.fixtures.violating.api;

import org.apache.kafka.clients.consumer.ConsumerRecord;

/** Architecture rule fixture. */
public class ApiUsesKafka {
  ConsumerRecord<String, String> record;
}
