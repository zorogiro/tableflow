package com.tableflow.order.infrastructure.persistence;

import com.tableflow.order.application.TableSessionRepository;
import com.tableflow.order.domain.TableSession;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Spring Data implements the port; extending only the marker exposes nothing else. */
interface SpringDataTableSessionRepository
    extends TableSessionRepository, Repository<TableSession, UUID> {

  /** A shared lock: orders of one table do not block each other, but closing waits for them. */
  @Override
  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query("select s from TableSession s where s.id = :id and s.restaurantId = :restaurantId")
  Optional<TableSession> findForOrdering(
      @Param("id") UUID id, @Param("restaurantId") UUID restaurantId);
}
