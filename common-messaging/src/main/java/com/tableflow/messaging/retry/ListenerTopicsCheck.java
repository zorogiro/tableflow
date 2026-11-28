package com.tableflow.messaging.retry;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;

/**
 * Stops the start of a service with a listener on a topic missing from {@link ConsumedTopics}. Such
 * a listener would get Spring's default handling: a few immediate retries, then the record is
 * skipped and lost.
 */
class ListenerTopicsCheck implements SmartLifecycle {

  private final KafkaListenerEndpointRegistry listeners;
  private final Set<String> covered;
  private volatile boolean running;

  ListenerTopicsCheck(
      KafkaListenerEndpointRegistry listeners, ConsumedTopics consumed, ConsumerRetries retries) {
    this.listeners = listeners;
    this.covered = new HashSet<>(consumed.names());
    retries.topics(consumed).stream().map(NewTopic::name).forEach(covered::add);
  }

  @Override
  public void start() {
    listeners.getListenerContainers().forEach(this::requireCovered);
    running = true;
  }

  private void requireCovered(MessageListenerContainer container) {
    String[] topics = container.getContainerProperties().getTopics();
    if (topics == null || !covered.containsAll(Arrays.asList(topics))) {
      throw new IllegalStateException(
          "Listener %s reads %s, which is not in ConsumedTopics: a failing record would be lost"
              .formatted(
                  container.getListenerId(),
                  topics == null ? "a pattern or fixed partitions" : Arrays.toString(topics)));
    }
  }

  @Override
  public void stop() {
    running = false;
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  /** Before any listener container starts to read. */
  @Override
  public int getPhase() {
    return Integer.MIN_VALUE;
  }
}
