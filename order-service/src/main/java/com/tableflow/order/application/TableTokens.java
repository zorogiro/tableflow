package com.tableflow.order.application;

import java.util.Optional;

/**
 * Signs and verifies the two tokens of ADR 0008. Reading returns nothing for any token that is not
 * authentic, of the expected kind and, for a session token, still within its lifetime.
 */
public interface TableTokens {

  String issueTableCode(TableCode code);

  Optional<TableCode> readTableCode(String token);

  String issueSessionToken(SessionGrant grant);

  Optional<SessionGrant> readSessionToken(String token);
}
