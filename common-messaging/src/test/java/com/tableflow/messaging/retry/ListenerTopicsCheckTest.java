package com.tableflow.messaging.retry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.util.unit.DataSize;

class ListenerTopicsCheckTest {

  private final KafkaListenerEndpointRegistry registry = mock(KafkaListenerEndpointRegistry.class);

  private final ListenerTopicsCheck check =
      new ListenerTopicsCheck(
          registry,
          ConsumedTopics.of("order.created"),
          new ConsumerRetries(
              mock(KafkaOperations.class),
              new ConsumerRetryProperties(
                  2,
                  Duration.ofSeconds(1),
                  2,
                  Duration.ofSeconds(2),
                  1,
                  (short) 1,
                  Duration.ofDays(14),
                  DataSize.ofMegabytes(4)),
              "billing"));

  @Test
  void start_listenersOnConsumedAndRetryTopicsOnly_succeeds() {
    listening(
        topics("order.created"),
        topics("order.created.billing.retry-0"),
        topics("order.created.billing.dlt"));

    check.start();

    assertThat(check.isRunning()).isTrue();
    check.stop();
    assertThat(check.isRunning()).isFalse();
  }

  @Test
  void start_aListenerOnAnUnlistedTopic_stopsStartup() {
    listening(topics("order.created"), topics("order.cancelled"));

    assertThatThrownBy(check::start)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("order.cancelled");
    assertThat(check.isRunning()).isFalse();
  }

  @Test
  void start_aListenerOnAPattern_stopsStartup() {
    listening(new ContainerProperties(Pattern.compile("order\\..*")));

    assertThatThrownBy(check::start)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("pattern");
  }

  private static ContainerProperties topics(String name) {
    return new ContainerProperties(name);
  }

  private void listening(ContainerProperties... properties) {
    List<MessageListenerContainer> containers =
        Arrays.stream(properties)
            .map(
                each -> {
                  var container = mock(MessageListenerContainer.class);
                  when(container.getContainerProperties()).thenReturn(each);
                  return container;
                })
            .toList();
    when(registry.getListenerContainers()).thenReturn(containers);
  }
}
