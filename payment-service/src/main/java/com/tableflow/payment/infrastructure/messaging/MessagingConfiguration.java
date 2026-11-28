package com.tableflow.payment.infrastructure.messaging;

import com.tableflow.events.OrderCreated;
import com.tableflow.events.PaymentCompleted;
import com.tableflow.events.PaymentFailed;
import com.tableflow.messaging.consumer.EventReader;
import com.tableflow.messaging.consumer.ProcessedEventsConfiguration;
import com.tableflow.messaging.outbox.OutboxConfiguration;
import com.tableflow.messaging.outbox.PublishedTopics;
import com.tableflow.messaging.retry.ConsumedTopics;
import com.tableflow.messaging.retry.ConsumerRetryConfiguration;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** The events payment-service consumes and publishes. */
@Configuration(proxyBeanMethods = false)
@Import({
  ProcessedEventsConfiguration.class,
  ConsumerRetryConfiguration.class,
  OutboxConfiguration.class
})
class MessagingConfiguration {

  @Bean
  EventReader eventReader() {
    return new EventReader();
  }

  /** Published through the outbox only. */
  @Bean
  PublishedTopics publishedTopics() {
    return new PublishedTopics(List.of(PaymentCompleted.TYPE, PaymentFailed.TYPE));
  }

  /** Each gets this service's retry and dead-letter topics. */
  @Bean
  ConsumedTopics consumedTopics() {
    return ConsumedTopics.of(OrderCreated.TYPE);
  }
}
