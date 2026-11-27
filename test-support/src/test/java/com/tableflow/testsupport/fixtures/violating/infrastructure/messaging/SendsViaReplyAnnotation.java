package com.tableflow.testsupport.fixtures.violating.infrastructure.messaging;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.SendTo;

/** Architecture rule fixture. */
public class SendsViaReplyAnnotation {

  @KafkaListener(topics = "dishes")
  @SendTo("dishes.accepted")
  public String on(String dish) {
    return dish;
  }
}
