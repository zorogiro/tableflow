package com.tableflow.order.application;

import com.tableflow.order.application.security.CustomerPrincipal;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Decides whether a session token still gives access. */
@Service
public class CustomerAuthenticator {

  private final TableTokens tokens;
  private final TableSessionRepository sessions;

  public CustomerAuthenticator(TableTokens tokens, TableSessionRepository sessions) {
    this.tokens = tokens;
    this.sessions = sessions;
  }

  /**
   * The customer behind a token that is authentic, unexpired and belongs to a session that is still
   * open in that restaurant, for that table.
   */
  @Transactional(readOnly = true)
  public Optional<CustomerPrincipal> authenticate(String token) {
    return tokens
        .readSessionToken(token)
        .filter(
            grant ->
                sessions
                    .findByIdAndRestaurantId(grant.sessionId(), grant.restaurantId())
                    .filter(
                        session -> session.isOpen() && session.tableId().equals(grant.tableId()))
                    .isPresent())
        .map(
            grant ->
                new CustomerPrincipal(grant.restaurantId(), grant.tableId(), grant.sessionId()));
  }
}
