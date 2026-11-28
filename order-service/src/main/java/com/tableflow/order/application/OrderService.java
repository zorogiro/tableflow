package com.tableflow.order.application;

import com.tableflow.messaging.outbox.Outbox;
import com.tableflow.order.application.security.CustomerPrincipal;
import com.tableflow.order.domain.BusinessRuleException;
import com.tableflow.order.domain.DiningTable;
import com.tableflow.order.domain.MenuItem;
import com.tableflow.order.domain.Order;
import com.tableflow.order.domain.RequestedItem;
import com.tableflow.order.domain.TableSession;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Taking orders. */
@Service
public class OrderService {

  private final TableSessionRepository sessions;
  private final DiningTableRepository tables;
  private final MenuItemRepository menu;
  private final OrderRepository orders;
  private final IdempotencyStore idempotency;
  private final Outbox outbox;
  private final Clock clock;
  private final TransactionTemplate transaction;

  public OrderService(
      TableSessionRepository sessions,
      DiningTableRepository tables,
      MenuItemRepository menu,
      OrderRepository orders,
      IdempotencyStore idempotency,
      Outbox outbox,
      Clock clock,
      PlatformTransactionManager transactionManager) {
    this.sessions = sessions;
    this.tables = tables;
    this.menu = menu;
    this.orders = orders;
    this.idempotency = idempotency;
    this.outbox = outbox;
    this.clock = clock;
    this.transaction = new TransactionTemplate(transactionManager);
  }

  /**
   * Creates an order once per key: repeating a request returns what the first one returned. The
   * order, the key and the {@code order.created} event are committed together or not at all.
   *
   * @param requestId the HTTP request, stored with the event
   */
  public OrderView place(
      CustomerPrincipal customer, String idempotencyKey, NewOrder request, String requestId) {
    String fingerprint = request.fingerprint();
    try {
      return transaction.execute(
          status -> placeOnce(customer, idempotencyKey, fingerprint, request, requestId));
    } catch (DuplicateRequestException | BusinessRuleException e) {
      // A request with the same key may have committed while this one ran: it then owns the key,
      // or an item or the table changed after it succeeded. Everything here is rolled back.
      return transaction.execute(
          status -> replay(customer, idempotencyKey, fingerprint).orElseThrow(() -> e));
    }
  }

  /** An order of the customer's own sitting. */
  @Transactional(readOnly = true)
  public OrderView get(CustomerPrincipal customer, UUID orderId) {
    return orders
        .findByIdAndRestaurantId(orderId, customer.restaurantId())
        .filter(order -> order.sessionId().equals(customer.sessionId()))
        .map(OrderView::current)
        .orElseThrow(() -> new ResourceNotFoundException("Order", orderId));
  }

  private OrderView placeOnce(
      CustomerPrincipal customer,
      String key,
      String fingerprint,
      NewOrder request,
      String requestId) {
    var earlier = replay(customer, key, fingerprint);
    if (earlier.isPresent()) {
      return earlier.get();
    }
    Instant now = clock.instant();
    // The locked reads: the table cannot close, and no item can change price or sell out, between
    // being checked here and the order being committed.
    TableSession session =
        sessions
            .findForOrdering(customer.sessionId(), customer.restaurantId())
            .orElseThrow(
                () -> new ResourceNotFoundException("Table session", customer.sessionId()));
    Order order =
        Order.place(UUID.randomUUID(), session, requested(customer.restaurantId(), request), now);
    orders.save(order);
    if (!idempotency.claim(
        customer, key, new IdempotencyStore.Record(fingerprint, order.id()), now)) {
      throw new DuplicateRequestException();
    }
    outbox.append(OrderEvents.created(order, tableLabel(session)), requestId);
    return OrderView.asCreated(order);
  }

  private Optional<OrderView> replay(CustomerPrincipal customer, String key, String fingerprint) {
    return idempotency
        .find(customer, key)
        .map(
            record -> {
              if (!record.requestHash().equals(fingerprint)) {
                throw new IdempotencyKeyReusedException();
              }
              return orders
                  .findByIdAndRestaurantId(record.orderId(), customer.restaurantId())
                  .map(OrderView::asCreated)
                  .orElseThrow(() -> new ResourceNotFoundException("Order", record.orderId()));
            });
  }

  private String tableLabel(TableSession session) {
    return tables
        .findByIdAndRestaurantId(session.tableId(), session.restaurantId())
        .map(DiningTable::label)
        .orElseThrow(() -> new ResourceNotFoundException("Table", session.tableId()));
  }

  private List<RequestedItem> requested(UUID restaurantId, NewOrder request) {
    var ids = request.items().stream().map(NewOrder.Item::menuItemId).distinct().toList();
    Map<UUID, MenuItem> found =
        menu.findForOrdering(restaurantId, ids).stream()
            .collect(Collectors.toMap(MenuItem::id, Function.identity()));
    return request.items().stream()
        .map(
            item -> {
              MenuItem menuItem = found.get(item.menuItemId());
              if (menuItem == null) {
                throw new BusinessRuleException("Unknown menu item " + item.menuItemId());
              }
              return new RequestedItem(menuItem, item.quantity());
            })
        .toList();
  }
}
