package com.tableflow.messaging.consumer;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the processed event records.
 *
 * @param retention how long an event is remembered; longer than a topic can hold it
 * @param cleanupInterval pause between two removals of expired records
 */
@ConfigurationProperties("tableflow.messaging.processed-events")
public record ProcessedEventsProperties(
    @DefaultValue("30d") Duration retention, @DefaultValue("1h") Duration cleanupInterval) {

  /**
   * A topic keeps records for 7 days (docs/events.md), but removes them only with their whole
   * segment, which a quiet topic closes after up to 14 more (the broker's default). Raise this with
   * either setting.
   */
  private static final Duration LONGEST_A_TOPIC_HOLDS_A_RECORD = Duration.ofDays(21);

  public ProcessedEventsProperties {
    if (retention.compareTo(LONGEST_A_TOPIC_HOLDS_A_RECORD) <= 0) {
      throw new IllegalStateException(
          "The processed event retention must exceed 21 days, as long as a topic can hold a"
              + " record, or an event could be applied twice");
    }
  }
}
