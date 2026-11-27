package com.tableflow.gateway.proxy;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Gateway settings that Spring Cloud Gateway has no property for.
 *
 * @param readIdleTimeout longest silence accepted while reading the response of a service
 */
@Validated
@ConfigurationProperties("tableflow.gateway")
public record ProxyProperties(@NotNull Duration readIdleTimeout) {}
