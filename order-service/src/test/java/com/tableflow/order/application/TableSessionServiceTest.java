package com.tableflow.order.application;

import static com.tableflow.order.domain.Fixtures.NOW;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.tableflow.order.application.security.StaffPrincipal;
import com.tableflow.order.domain.IllegalStateTransitionException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

/** The race lost at commit time, which an integration test cannot force on demand. */
class TableSessionServiceTest {

  private final DiningTableRepository tables = mock(DiningTableRepository.class);
  private final TableSessionRepository sessions = mock(TableSessionRepository.class);
  private final TableSessionService service =
      new TableSessionService(
          mock(RestaurantRepository.class),
          tables,
          sessions,
          mock(TableTokens.class),
          Clock.fixed(NOW, ZoneOffset.UTC),
          new SessionPolicy(Duration.ofHours(4)),
          mock(PlatformTransactionManager.class));

  @Test
  void open_uniqueIndexRejectsTheInsert_reportsTheTableAsAlreadyOpen() {
    var failure =
        new DataIntegrityViolationException(
            "insert failed",
            new IllegalStateException(
                "duplicate key violates \"table_session_one_open_per_table\""));

    assertThatThrownBy(() -> openFailingWith(failure))
        .isInstanceOf(IllegalStateTransitionException.class);
  }

  @Test
  void open_anotherConstraintFails_isNotDisguised() {
    var failure =
        new DataIntegrityViolationException(
            "insert failed", new IllegalStateException("violates foreign key"));

    assertThatThrownBy(() -> openFailingWith(failure)).isSameAs(failure);
  }

  private void openFailingWith(DataIntegrityViolationException failure) {
    var restaurant = aRestaurant();
    var table = aTable(restaurant);
    when(tables.findByIdAndRestaurantId(table.id(), restaurant.id()))
        .thenReturn(Optional.of(table));
    when(sessions.findByRestaurantIdAndTableIdAndClosedAtIsNull(restaurant.id(), table.id()))
        .thenReturn(Optional.empty());
    when(sessions.save(any())).thenThrow(failure);

    service.open(new StaffPrincipal(restaurant.id()), table.id());
  }
}
