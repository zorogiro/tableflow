package com.tableflow.order.api;

import com.tableflow.order.domain.TableSession;
import java.time.Instant;
import java.util.UUID;

/** A sitting as staff see it. {@code closedAt} is null while it is open. */
record SessionResponse(UUID id, UUID tableId, Instant openedAt, Instant closedAt) {

  static SessionResponse of(TableSession session) {
    return new SessionResponse(
        session.id(), session.tableId(), session.openedAt(), session.closedAt().orElse(null));
  }
}
