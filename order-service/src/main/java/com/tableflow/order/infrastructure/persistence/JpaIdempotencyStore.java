package com.tableflow.order.infrastructure.persistence;

import com.tableflow.order.application.IdempotencyStore;
import com.tableflow.order.application.security.CustomerPrincipal;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Idempotency records in PostgreSQL. */
@Repository
class JpaIdempotencyStore implements IdempotencyStore {

  /**
   * A taken key is an expected outcome, not an error: nothing is inserted and nothing is logged as
   * a failure. An uncommitted holder is waited for.
   */
  private static final String CLAIM =
      """
      insert into order_idempotency
          (restaurant_id, session_id, idempotency_key, request_hash, order_id, created_at)
      values (:restaurantId, :sessionId, :key, :requestHash, :orderId, :createdAt)
      on conflict (restaurant_id, session_id, idempotency_key) do nothing
      """;

  private final EntityManager entityManager;

  JpaIdempotencyStore(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<Record> find(CustomerPrincipal customer, String key) {
    var id = new OrderIdempotencyEntity.Key(customer.restaurantId(), customer.sessionId(), key);
    return Optional.ofNullable(entityManager.find(OrderIdempotencyEntity.class, id))
        .map(entity -> new Record(entity.requestHash(), entity.orderId()));
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean claim(CustomerPrincipal customer, String key, Record record, Instant now) {
    // The order this row refers to must be written first.
    entityManager.flush();
    return entityManager
            .createNativeQuery(CLAIM)
            .setParameter("restaurantId", customer.restaurantId())
            .setParameter("sessionId", customer.sessionId())
            .setParameter("key", key)
            .setParameter("requestHash", record.requestHash())
            .setParameter("orderId", record.orderId())
            .setParameter("createdAt", now.atOffset(ZoneOffset.UTC))
            .executeUpdate()
        == 1;
  }
}
