package com.tableflow.order.infrastructure.persistence;

import static com.tableflow.order.domain.Fixtures.NOW;
import static com.tableflow.order.domain.Fixtures.aMenuItem;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static com.tableflow.order.domain.Fixtures.anOpenSession;
import static com.tableflow.order.domain.Fixtures.anOrder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tableflow.order.application.DiningTableRepository;
import com.tableflow.order.application.MenuItemRepository;
import com.tableflow.order.application.OrderRepository;
import com.tableflow.order.application.RestaurantRepository;
import com.tableflow.order.application.TableSessionRepository;
import com.tableflow.order.domain.CancellationReason;
import com.tableflow.order.domain.Order;
import com.tableflow.order.domain.OrderStatus;
import com.tableflow.testsupport.PostgresTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase.Replace;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Two writers of one order. Needs real commits, so the test runs outside a transaction. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
@Import(PostgresTestConfiguration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OptimisticLockingIT {

  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private MenuItemRepository menu;
  @Autowired private TableSessionRepository sessions;
  @Autowired private OrderRepository orders;
  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  void save_orderChangedSinceItWasRead_isRefused() {
    var restaurant = restaurants.save(aRestaurant());
    var session = sessions.save(anOpenSession(tables.save(aTable(restaurant))));
    var item = menu.save(aMenuItem(restaurant).build());
    var id = orders.save(anOrder(session).withItem(item, 1).build()).id();
    var transaction = new TransactionTemplate(transactionManager);

    Order stale = read(transaction, id, restaurant.id());
    transaction.executeWithoutResult(
        status -> orders.findByIdAndRestaurantId(id, restaurant.id()).orElseThrow().markPaid(NOW));

    stale.cancelUnpaid(CancellationReason.CANCELLED_BEFORE_PAYMENT, NOW);

    assertThatThrownBy(() -> transaction.execute(status -> orders.save(stale)))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    assertThat(read(transaction, id, restaurant.id()).status()).isEqualTo(OrderStatus.PAID);
  }

  private Order read(TransactionTemplate transaction, java.util.UUID id, java.util.UUID tenant) {
    return transaction.execute(status -> orders.findByIdAndRestaurantId(id, tenant).orElseThrow());
  }
}
