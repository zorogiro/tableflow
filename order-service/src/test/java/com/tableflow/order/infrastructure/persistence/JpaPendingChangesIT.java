package com.tableflow.order.infrastructure.persistence;

import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static org.assertj.core.api.Assertions.assertThat;

import com.tableflow.messaging.outbox.PendingChanges;
import com.tableflow.order.application.DiningTableRepository;
import com.tableflow.order.application.RestaurantRepository;
import com.tableflow.order.application.TableSessionRepository;
import com.tableflow.order.domain.TableSession;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** What the outbox asks for before it adds a row: the change reaches the database first. */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class JpaPendingChangesIT {

  @Autowired private PendingChanges pendingChanges;
  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private TableSessionRepository sessions;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  void flush_aChangeHeldByJpa_isVisibleToSqlInTheSameTransaction() {
    var restaurant = restaurants.save(aRestaurant());
    var table = tables.save(aTable(restaurant));
    var session = sessions.save(TableSession.open(UUID.randomUUID(), table, Instant.now()));

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              sessions
                  .findByIdAndRestaurantId(session.id(), restaurant.id())
                  .orElseThrow()
                  .close(Instant.now());
              assertThat(isClosed(session.id())).isFalse();

              pendingChanges.flush();

              assertThat(isClosed(session.id())).isTrue();
            });
  }

  private boolean isClosed(UUID sessionId) {
    return jdbc.queryForObject(
        "select closed_at is not null from table_session where id = ?", Boolean.class, sessionId);
  }
}
