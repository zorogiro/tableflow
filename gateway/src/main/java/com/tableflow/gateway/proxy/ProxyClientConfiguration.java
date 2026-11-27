package com.tableflow.gateway.proxy;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Settings of the client that calls the services. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ProxyProperties.class)
public class ProxyClientConfiguration {

  /**
   * The response timeout of the gateway only covers the wait for the response headers. This limits
   * the silence between two reads, so that a service stalling half way through a body is cut off. A
   * stream that is quiet for longer needs heartbeats.
   */
  @Bean
  HttpClientCustomizer readIdleTimeout(ProxyProperties properties) {
    return client -> client.responseTimeout(properties.readIdleTimeout());
  }
}
