package com.tableflow.order.infrastructure.security;

import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Stand-in for staff login until Keycloak (T22). Off unless both values are set. The restaurant
 * comes from configuration, never from the caller.
 *
 * @param key shared secret sent in {@code X-Staff-Key}
 * @param restaurantId the one restaurant the stand-in acts for
 */
@ConfigurationProperties("tableflow.staff-stub")
public record StaffStubProperties(String key, UUID restaurantId) {

  static final int MINIMUM_KEY_LENGTH = 32;

  public StaffStubProperties {
    if (key != null && key.isBlank()) {
      key = null;
    }
    if ((key == null) != (restaurantId == null)) {
      throw new IllegalStateException("The staff stand-in needs both a key and a restaurant ID");
    }
    if (key != null && key.length() < MINIMUM_KEY_LENGTH) {
      throw new IllegalStateException(
          "The staff stand-in key needs at least %d characters".formatted(MINIMUM_KEY_LENGTH));
    }
  }

  Optional<String> configuredKey() {
    return Optional.ofNullable(key);
  }

  /** Never let the key reach a log. */
  @Override
  public String toString() {
    return "StaffStubProperties[restaurantId=" + restaurantId + "]";
  }
}
