package com.tableflow.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One sitting at a table, from opening to closing. Orders belong to a session, and a table has at
 * most one open session.
 */
@Entity
@Table(name = "table_session")
public class TableSession {

  @Id private UUID id;

  @Column(name = "restaurant_id", nullable = false, updatable = false)
  private UUID restaurantId;

  @Column(name = "table_id", nullable = false, updatable = false)
  private UUID tableId;

  @Column(name = "opened_at", nullable = false, updatable = false)
  private Instant openedAt;

  @Column(name = "closed_at")
  private Instant closedAt;

  @Version private Long version;

  protected TableSession() {}

  private TableSession(UUID id, UUID restaurantId, UUID tableId, Instant openedAt) {
    this.id = id;
    this.restaurantId = restaurantId;
    this.tableId = tableId;
    this.openedAt = openedAt;
  }

  public static TableSession open(UUID id, DiningTable table, Instant now) {
    Objects.requireNonNull(id, "id");
    return new TableSession(id, table.restaurantId(), table.id(), Require.time(now));
  }

  public void close(Instant now) {
    Instant time = Require.time(now);
    if (!isOpen()) {
      throw new IllegalStateTransitionException("Table session", id, "already closed");
    }
    if (time.isBefore(openedAt)) {
      throw new BusinessRuleException("A session cannot close before it opened");
    }
    closedAt = time;
  }

  public boolean isOpen() {
    return closedAt == null;
  }

  public UUID id() {
    return id;
  }

  public UUID restaurantId() {
    return restaurantId;
  }

  public UUID tableId() {
    return tableId;
  }

  public Instant openedAt() {
    return openedAt;
  }

  public Optional<Instant> closedAt() {
    return Optional.ofNullable(closedAt);
  }
}
