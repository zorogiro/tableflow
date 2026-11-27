package com.tableflow.order.application;

import com.tableflow.order.domain.TableSession;
import java.util.Optional;
import java.util.UUID;

/** Table sessions, always read within one restaurant. */
public interface TableSessionRepository {

  TableSession save(TableSession session);

  Optional<TableSession> findByIdAndRestaurantId(UUID id, UUID restaurantId);

  /**
   * The session, locked against closing until the current transaction ends. Order placement must
   * use this: an order inserted beside a concurrent close would otherwise join a closed session.
   */
  Optional<TableSession> findForOrdering(UUID id, UUID restaurantId);

  /** The open session of a table, if there is one. */
  Optional<TableSession> findByRestaurantIdAndTableIdAndClosedAtIsNull(
      UUID restaurantId, UUID tableId);
}
