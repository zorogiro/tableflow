package com.tableflow.order.application;

import static com.tableflow.order.domain.Fixtures.NOW;
import static com.tableflow.order.domain.Fixtures.aMenuItem;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static com.tableflow.order.domain.Fixtures.anOpenSession;
import static com.tableflow.order.domain.Fixtures.anOrder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tableflow.messaging.outbox.Outbox;
import com.tableflow.order.application.security.CustomerPrincipal;
import com.tableflow.order.domain.BusinessRuleException;
import com.tableflow.order.domain.MenuItem;
import com.tableflow.order.domain.Order;
import com.tableflow.order.domain.Restaurant;
import com.tableflow.order.domain.TableSession;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** The races between two requests with one key, which cannot be forced against a real database. */
class OrderServiceTest {

  private final TableSessionRepository sessions = mock(TableSessionRepository.class);
  private final MenuItemRepository menu = mock(MenuItemRepository.class);
  private final OrderRepository orders = mock(OrderRepository.class);
  private final IdempotencyStore idempotency = mock(IdempotencyStore.class);
  private final Outbox outbox = mock(Outbox.class);
  private final OrderService service =
      new OrderService(
          sessions,
          mock(DiningTableRepository.class),
          menu,
          orders,
          idempotency,
          outbox,
          Clock.fixed(NOW, ZoneOffset.UTC),
          mock(PlatformTransactionManager.class));

  private Restaurant restaurant;
  private TableSession session;
  private MenuItem soup;
  private CustomerPrincipal customer;
  private NewOrder request;
  private Order winner;

  @BeforeEach
  void aCustomerAndTheOrderAnotherRequestCreates() {
    restaurant = aRestaurant();
    session = anOpenSession(aTable(restaurant));
    soup = aMenuItem(restaurant).build();
    customer = new CustomerPrincipal(restaurant.id(), session.tableId(), session.id());
    request = new NewOrder(List.of(new NewOrder.Item(soup.id(), 1)));
    winner = anOrder(session).withItem(soup, 1).build();
    when(sessions.findForOrdering(session.id(), restaurant.id())).thenReturn(Optional.of(session));
    when(menu.findForOrdering(any(), any())).thenReturn(List.of(soup));
    when(orders.findByIdAndRestaurantId(winner.id(), restaurant.id()))
        .thenReturn(Optional.of(winner));
  }

  @Test
  void place_keyTakenWhileRunning_answersWithTheWinnersOrder() {
    theKeyAppearsAfterTheFirstLookup();
    when(idempotency.claim(any(), any(), any(), any())).thenReturn(false);

    var view = service.place(customer, "key", request, "req");

    assertThat(view.id()).isEqualTo(winner.id());
    verify(outbox, never()).append(any(), any());
  }

  @Test
  void place_itemSoldOutAfterTheWinnerCommitted_answersWithTheWinnersOrder() {
    theKeyAppearsAfterTheFirstLookup();
    soup.markSoldOut();

    var view = service.place(customer, "key", request, "req");

    assertThat(view.id()).isEqualTo(winner.id());
  }

  @Test
  void place_businessRuleBrokenAndKeyUnused_reportsTheRule() {
    when(idempotency.find(customer, "key")).thenReturn(Optional.empty());
    soup.markSoldOut();

    assertThatThrownBy(() -> service.place(customer, "key", request, "req"))
        .isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void place_keyTakenByADifferentOrder_isRefused() {
    var otherRecord = new IdempotencyStore.Record("another-fingerprint", UUID.randomUUID());
    when(idempotency.find(customer, "key"))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of(otherRecord));
    when(idempotency.claim(any(), any(), any(), any())).thenReturn(false);

    assertThatThrownBy(() -> service.place(customer, "key", request, "req"))
        .isInstanceOf(IdempotencyKeyReusedException.class);
  }

  private void theKeyAppearsAfterTheFirstLookup() {
    var record = new IdempotencyStore.Record(request.fingerprint(), winner.id());
    when(idempotency.find(customer, "key"))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of(record));
  }
}
