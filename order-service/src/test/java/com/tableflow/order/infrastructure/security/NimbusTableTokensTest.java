package com.tableflow.order.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.tableflow.order.application.SessionGrant;
import com.tableflow.order.application.TableCode;
import com.tableflow.order.infrastructure.security.TableTokenProperties.Key;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class NimbusTableTokensTest {

  private static final Instant NOW = Instant.parse("2026-11-27T12:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  // Test values only, long enough for HS512 so that the algorithm test can sign with it.
  private static final Key CURRENT = new Key("2026-11", "c".repeat(64));
  private static final Key OLD = new Key("2026-10", "o".repeat(64));

  private final NimbusTableTokens tokens = tokensWith(CURRENT, null);

  private final SessionGrant grant =
      new SessionGrant(
          UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), NOW.plus(Duration.ofHours(4)));

  @Test
  void readSessionToken_issuedByUs_returnsItsContent() {
    assertThat(tokens.readSessionToken(tokens.issueSessionToken(grant))).contains(grant);
  }

  @Test
  void readTableCode_issuedByUs_returnsItsContent() {
    var code = new TableCode(UUID.randomUUID(), UUID.randomUUID());

    assertThat(tokens.readTableCode(tokens.issueTableCode(code))).contains(code);
  }

  @Test
  void issueSessionToken_anyGrant_namesAlgorithmAndSigningKey() throws Exception {
    var header = SignedJWT.parse(tokens.issueSessionToken(grant)).getHeader();

    assertThat(header.getAlgorithm()).isEqualTo(JWSAlgorithm.HS256);
    assertThat(header.getKeyID()).isEqualTo(CURRENT.id());
  }

  @Test
  void readSessionToken_atItsExpiry_isRefused() {
    var token = tokens.issueSessionToken(grant);
    var later = new NimbusTableTokens(properties(CURRENT, null), clockAt(grant.expiresAt()));

    assertThat(later.readSessionToken(token)).isEmpty();
  }

  @Test
  void readSessionToken_oneSecondBeforeExpiry_isAccepted() {
    var token = tokens.issueSessionToken(grant);
    var later =
        new NimbusTableTokens(
            properties(CURRENT, null), clockAt(grant.expiresAt().minusSeconds(1)));

    assertThat(later.readSessionToken(token)).contains(grant);
  }

  @Test
  void readSessionToken_payloadChanged_isRefused() {
    var parts = tokens.issueSessionToken(grant).split("\\.");
    var payload = new String(Base64.getUrlDecoder().decode(parts[1]));
    var forged =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(
                payload
                    .replace(grant.restaurantId().toString(), UUID.randomUUID().toString())
                    .getBytes());

    assertThat(tokens.readSessionToken(parts[0] + "." + forged + "." + parts[2])).isEmpty();
  }

  @Test
  void readSessionToken_signatureRemoved_isRefused() {
    var parts = tokens.issueSessionToken(grant).split("\\.");

    assertThat(tokens.readSessionToken(parts[0] + "." + parts[1] + ".")).isEmpty();
  }

  @Test
  void readSessionToken_signedWithAnotherSecretUnderOurKeyId_isRefused() {
    var impostor = tokensWith(new Key(CURRENT.id(), "x".repeat(64)), null);

    assertThat(tokens.readSessionToken(impostor.issueSessionToken(grant))).isEmpty();
  }

  @Test
  void readSessionToken_unknownKeyId_isRefused() {
    var stranger = tokensWith(new Key("someone-else", CURRENT.secret()), null);

    assertThat(tokens.readSessionToken(stranger.issueSessionToken(grant))).isEmpty();
  }

  @Test
  void readSessionToken_signedBeforeRotation_isAcceptedWhileTheOldKeyIsKept() {
    var token = tokensWith(OLD, null).issueSessionToken(grant);

    assertThat(tokensWith(CURRENT, OLD).readSessionToken(token)).contains(grant);
    assertThat(tokens.readSessionToken(token)).isEmpty();
  }

  @Test
  void issueSessionToken_duringRotation_signsWithTheCurrentKey() {
    var token = tokensWith(CURRENT, OLD).issueSessionToken(grant);

    assertThat(tokens.readSessionToken(token)).contains(grant);
  }

  @Test
  void readSessionToken_otherHmacAlgorithm_isRefusedEvenWithOurKey() throws Exception {
    var token = signed(JWSAlgorithm.HS512, CURRENT.id(), sessionClaims().build());

    assertThat(tokens.readSessionToken(token)).isEmpty();
  }

  @Test
  void readSessionToken_unsignedToken_isRefused() {
    var token = new PlainJWT(sessionClaims().build()).serialize();

    assertThat(tokens.readSessionToken(token)).isEmpty();
  }

  @Test
  void readSessionToken_noKeyId_isRefused() throws Exception {
    var token = signed(JWSAlgorithm.HS256, null, sessionClaims().build());

    assertThat(tokens.readSessionToken(token)).isEmpty();
  }

  @Test
  void readSessionToken_handSignedWithEveryClaim_isAccepted() throws Exception {
    // Shows that the refusals below are caused by the one claim each of them breaks.
    var token = signed(JWSAlgorithm.HS256, CURRENT.id(), sessionClaims().build());

    assertThat(tokens.readSessionToken(token)).isPresent();
  }

  static Stream<JWTClaimsSet> brokenSessionClaims() {
    return Stream.of(
        sessionClaims().claim("rid", null).build(),
        sessionClaims().claim("tid", null).build(),
        sessionClaims().claim("sid", null).build(),
        sessionClaims().claim("sid", "not-a-uuid").build(),
        sessionClaims().claim("rid", 42).build(),
        sessionClaims().expirationTime(null).build(),
        sessionClaims().claim("use", null).build(),
        sessionClaims().claim("use", "table").build(),
        sessionClaims().claim("use", 7).build());
  }

  @ParameterizedTest
  @MethodSource("brokenSessionClaims")
  void readSessionToken_authenticButBrokenClaims_isRefused(JWTClaimsSet claims) throws Exception {
    var token = signed(JWSAlgorithm.HS256, CURRENT.id(), claims);

    assertThat(tokens.readSessionToken(token)).isEmpty();
  }

  static Stream<JWTClaimsSet> brokenTableClaims() {
    return Stream.of(
        sessionClaims().claim("use", "table").claim("rid", null).build(),
        sessionClaims().claim("use", "table").claim("tid", "x").build());
  }

  @ParameterizedTest
  @MethodSource("brokenTableClaims")
  void readTableCode_authenticButBrokenClaims_isRefused(JWTClaimsSet claims) throws Exception {
    var token = signed(JWSAlgorithm.HS256, CURRENT.id(), claims);

    assertThat(tokens.readTableCode(token)).isEmpty();
  }

  @Test
  void read_oneKindOfTokenAsTheOther_isRefused() {
    var code = tokens.issueTableCode(new TableCode(UUID.randomUUID(), UUID.randomUUID()));

    assertThat(tokens.readSessionToken(code)).isEmpty();
    assertThat(tokens.readTableCode(tokens.issueSessionToken(grant))).isEmpty();
  }

  @ParameterizedTest
  @NullAndEmptySource
  // "bnVsbA" is the header "null", on which the library throws an unchecked exception.
  @ValueSource(strings = {"abc", "a.b.c", "....", "eyJhbGciOiJIUzI1NiJ9.e30.xx", "bnVsbA.e30.AAAA"})
  void readSessionToken_notAToken_isRefused(String input) {
    assertThat(tokens.readSessionToken(input)).isEmpty();
    assertThat(tokens.readTableCode(input)).isEmpty();
  }

  @Test
  void readSessionToken_longerThanAnyTokenWeIssue_isRefusedUnread() {
    var oversized = "a".repeat(NimbusTableTokens.MAXIMUM_LENGTH + 1);

    assertThat(tokens.readSessionToken(oversized)).isEmpty();
  }

  private static JWTClaimsSet.Builder sessionClaims() {
    return new JWTClaimsSet.Builder()
        .claim("use", "session")
        .claim("rid", UUID.randomUUID().toString())
        .claim("tid", UUID.randomUUID().toString())
        .claim("sid", UUID.randomUUID().toString())
        .expirationTime(Date.from(NOW.plusSeconds(60)));
  }

  private static String signed(JWSAlgorithm algorithm, String keyId, JWTClaimsSet claims)
      throws Exception {
    var token = new SignedJWT(new JWSHeader.Builder(algorithm).keyID(keyId).build(), claims);
    token.sign(new MACSigner(CURRENT.secret()));
    return token.serialize();
  }

  private static NimbusTableTokens tokensWith(Key current, Key previous) {
    return new NimbusTableTokens(properties(current, previous), CLOCK);
  }

  private static TableTokenProperties properties(Key current, Key previous) {
    return new TableTokenProperties(Duration.ofHours(4), current, previous);
  }

  private static Clock clockAt(Instant instant) {
    return Clock.fixed(instant, ZoneOffset.UTC);
  }
}
