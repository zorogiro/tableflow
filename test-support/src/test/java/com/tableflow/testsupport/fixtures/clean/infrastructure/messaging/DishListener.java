package com.tableflow.testsupport.fixtures.clean.infrastructure.messaging;

import com.tableflow.testsupport.fixtures.clean.application.DishStore;
import com.tableflow.testsupport.fixtures.clean.domain.Dish;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;

/** Architecture rule fixture. */
public class DishListener {
  @KafkaListener(topics = "dishes")
  public void on(ConsumerRecord<String, String> record) {}

  public void store(DishStore store) {
    store.save(new Dish("soup"));
  }
}
