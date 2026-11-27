package com.tableflow.order.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

/**
 * The order created with one Idempotency-Key of one sitting. Rows are only read through this class;
 * they are inserted by {@link JpaIdempotencyStore}.
 */
@Entity
@Table(name = "order_idempotency")
class OrderIdempotencyEntity {

  @EmbeddedId private Key key;

  @Column(name = "request_hash", nullable = false, updatable = false, length = 64)
  private String requestHash;

  @Column(name = "order_id", nullable = false, updatable = false)
  private UUID orderId;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  protected OrderIdempotencyEntity() {}

  String requestHash() {
    return requestHash;
  }

  UUID orderId() {
    return orderId;
  }

  @Embeddable
  record Key(
      @Column(name = "restaurant_id", nullable = false) UUID restaurantId,
      @Column(name = "session_id", nullable = false) UUID sessionId,
      @Column(name = "idempotency_key", nullable = false, length = 64) String idempotencyKey)
      implements Serializable {}
}
