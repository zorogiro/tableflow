package com.tableflow.order.infrastructure.security;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Signing keys of the table tokens.
 *
 * @param lifetime how long a session token is valid
 * @param currentKey signs new tokens
 * @param previousKey optional: still verifies tokens signed before a rotation
 */
@Validated
@ConfigurationProperties("tableflow.table-tokens")
public record TableTokenProperties(
    @NotNull Duration lifetime, @NotNull @Valid Key currentKey, Key previousKey) {

  /** HMAC-SHA256 needs a key at least as long as its output. */
  static final int MINIMUM_SECRET_LENGTH = 32;

  static final Duration SHORTEST_LIFETIME = Duration.ofMinutes(1);
  static final Duration LONGEST_LIFETIME = Duration.ofHours(12);

  public TableTokenProperties {
    // A bare number would be read as milliseconds.
    if (lifetime == null
        || lifetime.compareTo(SHORTEST_LIFETIME) < 0
        || lifetime.compareTo(LONGEST_LIFETIME) > 0) {
      throw new IllegalStateException(
          "The table token lifetime must be between %s and %s"
              .formatted(SHORTEST_LIFETIME, LONGEST_LIFETIME));
    }
    require(currentKey, "current");
    if (previousKey != null && previousKey.isAbsent()) {
      previousKey = null;
    }
    if (previousKey != null) {
      require(previousKey, "previous");
      if (previousKey.id().equals(currentKey.id())) {
        throw new IllegalStateException("The two table token keys need different IDs");
      }
      // A new name for the same secret would revoke nothing.
      if (previousKey.secret().equals(currentKey.secret())) {
        throw new IllegalStateException("The two table token keys need different secrets");
      }
    }
  }

  /** The keys that may verify a token, the signing key first. */
  List<Key> verificationKeys() {
    var keys = new ArrayList<>(List.of(currentKey));
    if (previousKey != null) {
      keys.add(previousKey);
    }
    return List.copyOf(keys);
  }

  private static void require(Key key, String which) {
    if (key == null
        || isBlank(key.id())
        || isBlank(key.secret())
        || key.secret().length() < MINIMUM_SECRET_LENGTH) {
      throw new IllegalStateException(
          "The %s table token key needs an ID and a secret of at least %d characters"
              .formatted(which, MINIMUM_SECRET_LENGTH));
    }
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  /** A named secret. */
  public record Key(String id, String secret) {

    boolean isAbsent() {
      return TableTokenProperties.isBlank(id) && TableTokenProperties.isBlank(secret);
    }

    /** Never let the secret reach a log. */
    @Override
    public String toString() {
      return "Key[id=" + id + "]";
    }
  }
}
