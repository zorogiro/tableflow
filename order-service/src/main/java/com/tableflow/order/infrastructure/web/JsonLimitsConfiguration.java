package com.tableflow.order.infrastructure.web;

import com.fasterxml.jackson.core.StreamReadConstraints;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Bounds what is read from JSON. Bean validation only runs after the whole body has been read, so
 * without these limits one anonymous request could fill the heap.
 */
@Configuration(proxyBeanMethods = false)
class JsonLimitsConfiguration {

  /** Far above the largest request of the API, an order of 50 lines. */
  static final long MAXIMUM_DOCUMENT_LENGTH = 64 * 1024;

  static final int MAXIMUM_STRING_LENGTH = 8 * 1024;

  @Bean
  Jackson2ObjectMapperBuilderCustomizer jsonReadLimits() {
    var limits =
        StreamReadConstraints.builder()
            .maxDocumentLength(MAXIMUM_DOCUMENT_LENGTH)
            .maxStringLength(MAXIMUM_STRING_LENGTH)
            .build();
    return builder ->
        builder.postConfigurer(mapper -> mapper.getFactory().setStreamReadConstraints(limits));
  }
}
