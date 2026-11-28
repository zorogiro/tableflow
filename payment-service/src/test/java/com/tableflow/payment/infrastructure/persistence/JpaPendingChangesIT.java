package com.tableflow.payment.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.tableflow.messaging.outbox.PendingChanges;
import com.tableflow.payment.application.PaymentRepository;
import com.tableflow.payment.domain.Money;
import com.tableflow.payment.domain.Payment;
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
  @Autowired private PaymentRepository payments;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  void flush_aChangeHeldByJpa_isVisibleToSqlInTheSameTransaction() {
    var payment =
        payments.save(
            Payment.open(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                Money.of(900, "EUR"),
                Instant.now()));

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              payments
                  .findByOrder(payment.restaurantId(), payment.orderId())
                  .orElseThrow()
                  .succeed(Instant.now());
              assertThat(statusOf(payment.id())).isEqualTo("PENDING");

              pendingChanges.flush();

              assertThat(statusOf(payment.id())).isEqualTo("SUCCEEDED");
            });
  }

  private String statusOf(UUID paymentId) {
    return jdbc.queryForObject("select status from payment where id = ?", String.class, paymentId);
  }
}
