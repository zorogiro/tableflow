package com.tableflow.order.infrastructure.messaging;

import com.tableflow.events.OrderCreated;
import com.tableflow.messaging.outbox.OutboxConfiguration;
import com.tableflow.messaging.outbox.PublishedTopics;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** The events order-service publishes, all of them through the outbox. */
@Configuration(proxyBeanMethods = false)
@Import(OutboxConfiguration.class)
class MessagingConfiguration {

  @Bean
  PublishedTopics publishedTopics() {
    return new PublishedTopics(List.of(OrderCreated.TYPE));
  }
}
