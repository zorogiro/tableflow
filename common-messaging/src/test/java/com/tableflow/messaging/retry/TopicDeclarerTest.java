package com.tableflow.messaging.retry;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaAdmin;

class TopicDeclarerTest {

  private final KafkaAdmin admin = mock(KafkaAdmin.class);

  @Test
  void declareTopics_asksForTheMissingOnesAgain() {
    new TopicDeclarer(admin, true).declareTopics();

    verify(admin).initialize();
  }

  @Test
  void declareTopics_whileKafkaIsDown_doesNotThrow() {
    when(admin.initialize()).thenThrow(new IllegalStateException("no broker"));

    assertThatCode(new TopicDeclarer(admin, true)::declareTopics).doesNotThrowAnyException();
  }

  @Test
  void declareTopics_topicsManagedElsewhere_createsNothing() {
    new TopicDeclarer(admin, false).declareTopics();

    verify(admin, never()).initialize();
  }
}
