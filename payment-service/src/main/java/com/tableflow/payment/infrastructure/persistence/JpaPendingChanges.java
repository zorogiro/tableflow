package com.tableflow.payment.infrastructure.persistence;

import com.tableflow.messaging.outbox.PendingChanges;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

/**
 * Flushes the persistence context before an event is written. A repository, so that persistence
 * errors found only now are translated like any other.
 */
@Repository
class JpaPendingChanges implements PendingChanges {

  private final EntityManager entityManager;

  JpaPendingChanges(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  @Override
  public void flush() {
    entityManager.flush();
  }
}
