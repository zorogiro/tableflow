package com.tableflow.order.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tableflow.order.infrastructure.security.TableTokenProperties.Key;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class StaffStubGuardTest {

  private static final String SIGNING_SECRET = "s".repeat(32);
  private static final TableTokenProperties TOKEN_KEYS =
      new TableTokenProperties(Duration.ofHours(4), new Key("k", SIGNING_SECRET), null);
  private static final StaffStubProperties ON =
      new StaffStubProperties("k".repeat(32), UUID.randomUUID());
  private static final StaffStubProperties OFF = new StaffStubProperties(null, null);

  @ParameterizedTest
  @ValueSource(strings = {"127.0.0.1", "localhost", "::1"})
  void check_standInOnLoopback_startsAndSaysSo(String address, CapturedOutput output) {
    assertThatCode(() -> StaffStubGuard.check(ON, TOKEN_KEYS, address)).doesNotThrowAnyException();

    assertThat(output).contains("WARN", "stand-in is ON");
  }

  @ParameterizedTest
  @ValueSource(strings = {"0.0.0.0", "192.168.1.20", "", "  ", "[malformed"})
  void check_standInReachableFromTheNetwork_stopsStartup(String address) {
    assertThatThrownBy(() -> StaffStubGuard.check(ON, TOKEN_KEYS, address))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("local use only");
  }

  @Test
  void check_standInKeyEqualToASigningSecret_stopsStartup() {
    var reused = new StaffStubProperties(SIGNING_SECRET, UUID.randomUUID());

    assertThatThrownBy(() -> StaffStubGuard.check(reused, TOKEN_KEYS, "127.0.0.1"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("differ");
  }

  @Test
  void check_standInOff_allowsAnyAddressQuietly(CapturedOutput output) {
    assertThatCode(() -> StaffStubGuard.check(OFF, TOKEN_KEYS, "0.0.0.0"))
        .doesNotThrowAnyException();

    assertThat(output).doesNotContain("stand-in");
  }
}
