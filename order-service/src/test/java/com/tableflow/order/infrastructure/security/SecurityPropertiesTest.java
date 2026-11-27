package com.tableflow.order.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tableflow.order.infrastructure.security.TableTokenProperties.Key;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SecurityPropertiesTest {

  private static final String SECRET = "s".repeat(32);
  private static final Key CURRENT = new Key("current", SECRET);

  @ParameterizedTest
  @CsvSource({
    "'', abcdefghabcdefghabcdefghabcdefgh",
    "id, ''",
    "id, tooshort",
    "id, abcdefghabcdefghabcdefghabcdefg"
  })
  void tableTokens_unusableCurrentKey_stopsStartup(String id, String secret) {
    var key = new Key(id, secret);

    assertThatThrownBy(() -> properties(key, null))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("current");
  }

  @Test
  void tableTokens_missingCurrentKey_stopsStartup() {
    assertThatThrownBy(() -> properties(null, null)).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> properties(new Key(null, null), null))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void tableTokens_emptyPreviousKey_meansNoRotation() {
    var properties = properties(CURRENT, new Key("", " "));

    assertThat(properties.previousKey()).isNull();
    assertThat(properties.verificationKeys()).containsExactly(CURRENT);
  }

  @Test
  void tableTokens_halfConfiguredPreviousKey_stopsStartup() {
    var half = new Key("old", "");

    assertThatThrownBy(() -> properties(CURRENT, half))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("previous");
  }

  @Test
  void tableTokens_twoKeysWithOneId_stopsStartup() {
    var same = new Key(CURRENT.id(), "p".repeat(32));

    assertThatThrownBy(() -> properties(CURRENT, same))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("different IDs");
  }

  @Test
  void tableTokens_toString_hidesTheSecrets() {
    assertThat(properties(CURRENT, new Key("old", "p".repeat(32))).toString())
        .contains("current", "old")
        .doesNotContain(SECRET, "pppp");
  }

  @ParameterizedTest
  @ValueSource(strings = {"PT0S", "PT-1H", "PT0.004S", "PT59S", "PT12H1S", "P3650D"})
  void tableTokens_unreasonableLifetime_stopsStartup(String lifetime) {
    var duration = Duration.parse(lifetime);

    assertThatThrownBy(() -> new TableTokenProperties(duration, CURRENT, null))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("lifetime");
  }

  @ParameterizedTest
  @ValueSource(strings = {"PT1M", "PT12H"})
  void tableTokens_lifetimeAtTheLimits_isAccepted(String lifetime) {
    var duration = Duration.parse(lifetime);

    assertThat(new TableTokenProperties(duration, CURRENT, null).lifetime()).isEqualTo(duration);
  }

  @Test
  void tableTokens_missingLifetime_stopsStartup() {
    assertThatThrownBy(() -> new TableTokenProperties(null, CURRENT, null))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void tableTokens_sameSecretUnderTwoIds_stopsStartup() {
    var renamed = new Key("old", SECRET);

    assertThatThrownBy(() -> properties(CURRENT, renamed))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("different secrets");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "  "})
  void staffStub_blankKeyAndNoRestaurant_isOff(String key) {
    assertThat(new StaffStubProperties(key, null).configuredKey()).isEmpty();
  }

  @Test
  void staffStub_unset_isOff() {
    assertThat(new StaffStubProperties(null, null).configuredKey()).isEmpty();
  }

  @Test
  void staffStub_keyWithoutRestaurantOrTheReverse_stopsStartup() {
    var restaurant = UUID.randomUUID();

    assertThatThrownBy(() -> new StaffStubProperties(SECRET, null))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> new StaffStubProperties(null, restaurant))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void staffStub_shortKey_stopsStartup() {
    var restaurant = UUID.randomUUID();

    assertThatThrownBy(() -> new StaffStubProperties("short", restaurant))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void staffStub_toString_hidesTheKey() {
    var stub = new StaffStubProperties(SECRET, UUID.randomUUID());

    assertThat(stub.configuredKey()).contains(SECRET);
    assertThat(stub.toString()).doesNotContain(SECRET);
  }

  private static TableTokenProperties properties(Key current, Key previous) {
    return new TableTokenProperties(Duration.ofHours(4), current, previous);
  }
}
