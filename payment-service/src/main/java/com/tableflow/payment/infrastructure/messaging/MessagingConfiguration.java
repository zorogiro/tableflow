package com.tableflow.payment.infrastructure.messaging;

import com.tableflow.events.OrderCreated;
import com.tableflow.messaging.consumer.EventReader;
import com.tableflow.messaging.consumer.ProcessedEventsConfiguration;
import com.tableflow.messaging.retry.ConsumedTopics;
import com.tableflow.messaging.retry.ConsumerRetryConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** The events payment-service consumes, and what happens when one fails. */
@Configuration(proxyBeanMethods = false)
@Import({ProcessedEventsConfiguration.class, ConsumerRetryConfiguration.class})
class MessagingConfiguration {

  @Bean
  EventReader eventReader() {
    return new EventReader();
  }

  /** Each gets this service's retry and dead-letter topics. */
  @Bean
  ConsumedTopics consumedTopics() {
    return ConsumedTopics.of(OrderCreated.TYPE);
  }
}
