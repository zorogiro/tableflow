package com.tableflow.order.application;

import com.tableflow.order.application.security.CustomerPrincipal;
import com.tableflow.order.application.security.StaffPrincipal;
import com.tableflow.order.domain.DiningTable;
import com.tableflow.order.domain.IllegalStateTransitionException;
import com.tableflow.order.domain.Restaurant;
import com.tableflow.order.domain.TableSession;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Opening and closing sittings, and letting customers in. */
@Service
public class TableSessionService {

  private static final String ONE_OPEN_SESSION_INDEX = "table_session_one_open_per_table";

  private final RestaurantRepository restaurants;
  private final DiningTableRepository tables;
  private final TableSessionRepository sessions;
  private final TableTokens tokens;
  private final Clock clock;
  private final SessionPolicy policy;
  private final TransactionTemplate transaction;

  public TableSessionService(
      RestaurantRepository restaurants,
      DiningTableRepository tables,
      TableSessionRepository sessions,
      TableTokens tokens,
      Clock clock,
      SessionPolicy policy,
      PlatformTransactionManager transactionManager) {
    this.restaurants = restaurants;
    this.tables = tables;
    this.sessions = sessions;
    this.tokens = tokens;
    this.clock = clock;
    this.policy = policy;
    this.transaction = new TransactionTemplate(transactionManager);
  }

  public TableSession open(StaffPrincipal staff, UUID tableId) {
    try {
      return transaction.execute(status -> openInTransaction(staff.restaurantId(), tableId));
    } catch (DataIntegrityViolationException e) {
      // Another request opened the table between our check and our commit. The unique index
      // decides; this is caught outside the transaction, which is already rolled back.
      if (String.valueOf(e.getMostSpecificCause().getMessage()).contains(ONE_OPEN_SESSION_INDEX)) {
        throw alreadyOpen(tableId);
      }
      throw e;
    }
  }

  @Transactional
  public void close(StaffPrincipal staff, UUID sessionId) {
    sessions
        .findByIdAndRestaurantId(sessionId, staff.restaurantId())
        .orElseThrow(() -> new ResourceNotFoundException("Table session", sessionId))
        .close(clock.instant());
  }

  @Transactional(readOnly = true)
  public TableSession session(StaffPrincipal staff, UUID sessionId) {
    return sessions
        .findByIdAndRestaurantId(sessionId, staff.restaurantId())
        .orElseThrow(() -> new ResourceNotFoundException("Table session", sessionId));
  }

  /** The sitting going on at a table, so that any member of staff can close it. */
  @Transactional(readOnly = true)
  public TableSession openSession(StaffPrincipal staff, UUID tableId) {
    table(staff.restaurantId(), tableId);
    return sessions
        .findByRestaurantIdAndTableIdAndClosedAtIsNull(staff.restaurantId(), tableId)
        .orElseThrow(() -> new ResourceNotFoundException("Open session of table", tableId));
  }

  /** The code to print on a table. */
  @Transactional(readOnly = true)
  public String tableCode(StaffPrincipal staff, UUID tableId) {
    DiningTable table = table(staff.restaurantId(), tableId);
    return tokens.issueTableCode(new TableCode(table.restaurantId(), table.id()));
  }

  /** Exchanges a scanned table code for a session token, while the table is open. */
  @Transactional(readOnly = true)
  public IssuedToken join(String tableCode) {
    TableCode code = tokens.readTableCode(tableCode).orElseThrow(InvalidTableCodeException::new);
    // A signed code for a table that no longer exists is as useless as a forged one.
    tables
        .findByIdAndRestaurantId(code.tableId(), code.restaurantId())
        .orElseThrow(InvalidTableCodeException::new);
    TableSession session =
        sessions
            .findByRestaurantIdAndTableIdAndClosedAtIsNull(code.restaurantId(), code.tableId())
            .orElseThrow(NoOpenSessionException::new);
    var grant =
        new SessionGrant(
            session.restaurantId(),
            session.tableId(),
            session.id(),
            // A token carries whole seconds; report exactly what it says.
            clock.instant().plus(policy.tokenLifetime()).truncatedTo(ChronoUnit.SECONDS));
    return new IssuedToken(tokens.issueSessionToken(grant), grant.expiresAt());
  }

  /** What the customer's phone shows about the sitting it joined. */
  @Transactional(readOnly = true)
  public Sitting sitting(CustomerPrincipal customer) {
    TableSession session =
        sessions
            .findByIdAndRestaurantId(customer.sessionId(), customer.restaurantId())
            .orElseThrow(
                () -> new ResourceNotFoundException("Table session", customer.sessionId()));
    Restaurant restaurant =
        restaurants
            .findById(customer.restaurantId())
            .orElseThrow(
                () -> new ResourceNotFoundException("Restaurant", customer.restaurantId()));
    DiningTable table = table(customer.restaurantId(), session.tableId());
    return new Sitting(session.id(), restaurant.name(), table.label(), restaurant.currency());
  }

  private TableSession openInTransaction(UUID restaurantId, UUID tableId) {
    DiningTable table = table(restaurantId, tableId);
    if (sessions.findByRestaurantIdAndTableIdAndClosedAtIsNull(restaurantId, tableId).isPresent()) {
      throw alreadyOpen(tableId);
    }
    return sessions.save(TableSession.open(UUID.randomUUID(), table, clock.instant()));
  }

  private DiningTable table(UUID restaurantId, UUID tableId) {
    return tables
        .findByIdAndRestaurantId(tableId, restaurantId)
        .orElseThrow(() -> new ResourceNotFoundException("Table", tableId));
  }

  private static IllegalStateTransitionException alreadyOpen(UUID tableId) {
    return new IllegalStateTransitionException("Table", tableId, "already has an open session");
  }
}
