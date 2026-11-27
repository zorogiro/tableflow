package com.tableflow.order.infrastructure.persistence;

import static com.tableflow.order.domain.Fixtures.NOW;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static com.tableflow.order.domain.Fixtures.anOpenSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tableflow.order.application.DiningTableRepository;
import com.tableflow.order.application.RestaurantRepository;
import com.tableflow.order.application.TableSessionRepository;
import com.tableflow.order.domain.Restaurant;
import com.tableflow.order.domain.TableSession;
import com.tableflow.testsupport.PostgresTestConfiguration;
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

/** Closing a table while an order is being placed on it. Needs real transactions. */
@DataJpaTest(properties = "ORDERS_DB_LOCK_TIMEOUT_MS=500")
@AutoConfigureTestDatabase(replace = Replace.NONE)
@Import(PostgresTestConfiguration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TableSessionLockIT {

  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private TableSessionRepository sessions;
  @Autowired private PlatformTransactionManager transactionManager;

  private Restaurant restaurant;
  private TableSession session;
  private TransactionTemplate ordering;
  private TransactionTemplate other;

  @BeforeEach
  void openATable() {
    restaurant = restaurants.save(aRestaurant());
    session = sessions.save(anOpenSession(tables.save(aTable(restaurant))));
    ordering = new TransactionTemplate(transactionManager);
    // A second connection, while the first transaction is still open.
    other = new TransactionTemplate(transactionManager);
    other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @Test
  void findForOrdering_whileHeld_makesClosingWait() {
    ordering.executeWithoutResult(
        status -> {
          sessions.findForOrdering(session.id(), restaurant.id()).orElseThrow();

          // The close cannot proceed, so it gives up after the lock timeout.
          assertThatThrownBy(() -> other.executeWithoutResult(inner -> close()))
              .isInstanceOf(PessimisticLockingFailureException.class);
        });

    assertThat(reread().isOpen()).isTrue();
  }

  @Test
  void findForOrdering_twoOrdersOfOneTable_doNotBlockEachOther() {
    ordering.executeWithoutResult(
        status -> {
          sessions.findForOrdering(session.id(), restaurant.id()).orElseThrow();

          boolean secondOrderGotIt =
              Boolean.TRUE.equals(
                  other.execute(
                      inner ->
                          sessions.findForOrdering(session.id(), restaurant.id()).isPresent()));

          assertThat(secondOrderGotIt).isTrue();
        });
  }

  @Test
  void findForOrdering_afterTheOrderCommitted_allowsClosing() {
    ordering.executeWithoutResult(
        status -> sessions.findForOrdering(session.id(), restaurant.id()).orElseThrow());

    other.executeWithoutResult(status -> close());

    assertThat(reread().isOpen()).isFalse();
  }

  @Test
  void findForOrdering_anotherRestaurant_findsNothing() {
    var stranger = restaurants.save(aRestaurant());

    var found = ordering.execute(status -> sessions.findForOrdering(session.id(), stranger.id()));

    assertThat(found).isEmpty();
  }

  private void close() {
    sessions
        .findByIdAndRestaurantId(session.id(), restaurant.id())
        .orElseThrow()
        .close(NOW.plusSeconds(60));
  }

  private TableSession reread() {
    return sessions.findByIdAndRestaurantId(session.id(), restaurant.id()).orElseThrow();
  }
}
