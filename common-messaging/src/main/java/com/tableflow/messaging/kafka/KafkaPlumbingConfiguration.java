package com.tableflow.messaging.kafka;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * What consuming and publishing both need. The library's other configurations import it, so that a
 * service doing both gets one of each bean.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class KafkaPlumbingConfiguration {

  /**
   * Silent on purpose. The default listener logs the whole record when a send fails, and a record
   * is a customer's order or payment. Whoever sends reports the failure itself, without content.
   */
  @Bean
  ProducerListener<Object, Object> producerListener() {
    return new ProducerListener<>() {};
  }

  @Bean
  TopicDeclarer topicDeclarer(
      KafkaAdmin admin, @Value("${spring.kafka.admin.auto-create:true}") boolean enabled) {
    return new TopicDeclarer(admin, enabled);
  }
}
