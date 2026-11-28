package com.tableflow.messaging.retry;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafkaRetryTopic;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.retrytopic.RetryTopicConfiguration;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Retry and dead-letter topics for a service that consumes events. Import it, and declare the
 * service's {@link ConsumedTopics} as a bean.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableKafkaRetryTopic
@EnableConfigurationProperties(ConsumerRetryProperties.class)
public class ConsumerRetryConfiguration {

  @Bean
  ConsumerRetries consumerRetries(
      KafkaOperations<?, ?> kafka,
      ConsumerRetryProperties properties,
      @Value("${spring.application.name}") String consumer) {
    return new ConsumerRetries(kafka, properties, consumer);
  }

  @Bean
  RetryTopicConfiguration consumerRetryPolicy(ConsumerRetries retries, ConsumedTopics consumed) {
    return retries.policy(consumed);
  }

  @Bean
  KafkaAdmin.NewTopics retryAndDeadLetterTopics(ConsumerRetries retries, ConsumedTopics consumed) {
    return new KafkaAdmin.NewTopics(retries.topics(consumed).toArray(NewTopic[]::new));
  }

  @Bean
  TopicDeclarer topicDeclarer(
      KafkaAdmin admin, @Value("${spring.kafka.admin.auto-create:true}") boolean enabled) {
    return new TopicDeclarer(admin, enabled);
  }

  @Bean
  ListenerTopicsCheck listenerTopicsCheck(
      KafkaListenerEndpointRegistry listeners, ConsumedTopics consumed, ConsumerRetries retries) {
    return new ListenerTopicsCheck(listeners, consumed, retries);
  }

  /**
   * Silent on purpose. The default listener logs the whole record when a send fails, and a retried
   * record is a customer's order. The listener container reports the failure itself.
   */
  @Bean
  ProducerListener<Object, Object> producerListener() {
    return new ProducerListener<>() {};
  }
}
