package com.tableflow.messaging.consumer;

import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * {@link ProcessedEvents} for a service that consumes events. Import it, and create the table
 * {@code processed_event (event_id uuid primary key, event_type varchar(100) not null, processed_at
 * timestamptz not null)} with an index on {@code processed_at}.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(ProcessedEventsProperties.class)
public class ProcessedEventsConfiguration {

  @Bean
  JdbcProcessedEvents processedEvents(JdbcTemplate jdbc, ObjectProvider<Clock> clock) {
    return new JdbcProcessedEvents(jdbc, clock.getIfAvailable(Clock::systemUTC));
  }

  @Bean
  ProcessedEventCleanup processedEventCleanup(
      JdbcProcessedEvents events,
      ProcessedEventsProperties properties,
      ObjectProvider<Clock> clock) {
    return new ProcessedEventCleanup(events, properties, clock.getIfAvailable(Clock::systemUTC));
  }
}
