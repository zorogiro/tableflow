package com.tableflow.order.infrastructure.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.tableflow.order.application.SessionGrant;
import com.tableflow.order.application.TableCode;
import com.tableflow.order.application.TableTokens;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Clock;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Table tokens as JWS with {@code HS256}. The algorithm is fixed here: what a token claims about
 * itself is never used to choose how it is verified, beyond picking one of our keys by ID.
 */
@Component
public class NimbusTableTokens implements TableTokens {

  /** Far longer than any token we issue; longer input is not worth parsing. */
  static final int MAXIMUM_LENGTH = 1000;

  private static final String USE = "use";
  private static final String TABLE_USE = "table";
  private static final String SESSION_USE = "session";
  private static final String RESTAURANT = "rid";
  private static final String TABLE = "tid";
  private static final String SESSION = "sid";

  private final String signingKeyId;
  private final Map<String, byte[]> keys;
  private final Clock clock;

  public NimbusTableTokens(TableTokenProperties properties, Clock clock) {
    this.signingKeyId = properties.currentKey().id();
    this.keys =
        properties.verificationKeys().stream()
            .collect(
                Collectors.toMap(
                    TableTokenProperties.Key::id,
                    key -> key.secret().getBytes(StandardCharsets.UTF_8),
                    (first, second) -> first,
                    LinkedHashMap::new));
    this.clock = clock;
  }

  @Override
  public String issueTableCode(TableCode code) {
    return sign(
        claims(TABLE_USE)
            .claim(RESTAURANT, code.restaurantId().toString())
            .claim(TABLE, code.tableId().toString())
            .build());
  }

  @Override
  public String issueSessionToken(SessionGrant grant) {
    return sign(
        claims(SESSION_USE)
            .claim(RESTAURANT, grant.restaurantId().toString())
            .claim(TABLE, grant.tableId().toString())
            .claim(SESSION, grant.sessionId().toString())
            .expirationTime(Date.from(grant.expiresAt()))
            .build());
  }

  @Override
  public Optional<TableCode> readTableCode(String token) {
    return verified(token, TABLE_USE)
        .flatMap(
            claims -> {
              var restaurantId = id(claims, RESTAURANT);
              var tableId = id(claims, TABLE);
              return restaurantId.flatMap(
                  restaurant -> tableId.map(table -> new TableCode(restaurant, table)));
            });
  }

  @Override
  public Optional<SessionGrant> readSessionToken(String token) {
    return verified(token, SESSION_USE)
        .flatMap(
            claims -> {
              var restaurantId = id(claims, RESTAURANT);
              var tableId = id(claims, TABLE);
              var sessionId = id(claims, SESSION);
              var expiry =
                  Optional.ofNullable(claims.getExpirationTime())
                      .map(Date::toInstant)
                      .filter(end -> end.isAfter(clock.instant()));
              if (restaurantId.isEmpty() || tableId.isEmpty() || sessionId.isEmpty()) {
                return Optional.empty();
              }
              return expiry.map(
                  end -> new SessionGrant(restaurantId.get(), tableId.get(), sessionId.get(), end));
            });
  }

  private JWTClaimsSet.Builder claims(String use) {
    return new JWTClaimsSet.Builder().claim(USE, use).issueTime(Date.from(clock.instant()));
  }

  private String sign(JWTClaimsSet claims) {
    var header = new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(signingKeyId).build();
    var token = new SignedJWT(header, claims);
    try {
      token.sign(new MACSigner(keys.get(signingKeyId)));
    } catch (JOSEException e) {
      // The key length is validated at startup, so this is a programming error.
      throw new IllegalStateException("Cannot sign a table token", e);
    }
    return token.serialize();
  }

  private Optional<JWTClaimsSet> verified(String token, String expectedUse) {
    if (token == null || token.length() > MAXIMUM_LENGTH) {
      return Optional.empty();
    }
    try {
      SignedJWT parsed = SignedJWT.parse(token);
      JWSHeader header = parsed.getHeader();
      String keyId = header.getKeyID();
      byte[] key = keyId == null ? null : keys.get(keyId);
      if (!JWSAlgorithm.HS256.equals(header.getAlgorithm())
          || key == null
          || !parsed.verify(new MACVerifier(key))) {
        return Optional.empty();
      }
      JWTClaimsSet claims = parsed.getJWTClaimsSet();
      return expectedUse.equals(claims.getStringClaim(USE))
          ? Optional.of(claims)
          : Optional.empty();
    } catch (ParseException | JOSEException | RuntimeException e) {
      // The library also throws unchecked exceptions on some hostile input.
      // Whatever the cause, input we cannot verify is simply not one of our tokens.
      return Optional.empty();
    }
  }

  private static Optional<UUID> id(JWTClaimsSet claims, String name) {
    Object value = claims.getClaim(name);
    if (!(value instanceof String text)) {
      return Optional.empty();
    }
    try {
      return Optional.of(UUID.fromString(text));
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }
}
