package com.tableflow.order.infrastructure.persistence;

import static com.tableflow.order.domain.Fixtures.aMenuItem;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tableflow.order.application.MenuItemRepository;
import com.tableflow.order.application.RestaurantRepository;
import com.tableflow.order.domain.MenuItem;
import com.tableflow.order.domain.Restaurant;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase.Replace;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Changing a menu item while an order is being placed with it. Needs real transactions. */
@DataJpaTest(properties = "ORDERS_DB_LOCK_TIMEOUT_MS=500")
@AutoConfigureTestDatabase(replace = Replace.NONE)
@Import(PostgresTestConfiguration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MenuItemLockIT {

  @Autowired private RestaurantRepository restaurants;
  @Autowired private MenuItemRepository menu;
  @Autowired private PlatformTransactionManager transactionManager;

  private Restaurant restaurant;
  private MenuItem item;
  private TransactionTemplate ordering;
  private TransactionTemplate other;

  @BeforeEach
  void anItem() {
    restaurant = restaurants.save(aRestaurant());
    item = menu.save(aMenuItem(restaurant).build());
    ordering = new TransactionTemplate(transactionManager);
    other = new TransactionTemplate(transactionManager);
    other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @Test
  void findForOrdering_whileHeld_makesAChangeWait() {
    ordering.executeWithoutResult(
        status -> {
          lockForOrdering();

          assertThatThrownBy(() -> other.executeWithoutResult(inner -> sellOut()))
              .isInstanceOf(PessimisticLockingFailureException.class);
        });

    assertThat(reread().isAvailable()).isTrue();
  }

  @Test
  void findForOrdering_twoOrdersOfOneItem_doNotBlockEachOther() {
    ordering.executeWithoutResult(
        status -> {
          lockForOrdering();

          Integer found = other.execute(inner -> lockForOrdering().size());

          assertThat(found).isEqualTo(1);
        });
  }

  @Test
  void findForOrdering_afterTheOrderCommitted_allowsTheChange() {
    ordering.executeWithoutResult(status -> lockForOrdering());

    other.executeWithoutResult(status -> sellOut());

    assertThat(reread().isAvailable()).isFalse();
  }

  private List<MenuItem> lockForOrdering() {
    return menu.findForOrdering(restaurant.id(), List.of(item.id()));
  }

  private void sellOut() {
    menu.findByIdAndRestaurantId(item.id(), restaurant.id()).orElseThrow().markSoldOut();
  }

  private MenuItem reread() {
    return menu.findByIdAndRestaurantId(item.id(), restaurant.id()).orElseThrow();
  }
}
