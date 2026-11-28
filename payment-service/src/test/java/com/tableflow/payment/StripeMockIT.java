package com.tableflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tableflow.payment.application.Charge;
import com.tableflow.payment.application.PaymentProvider;
import com.tableflow.payment.domain.Money;
import com.tableflow.testsupport.PostgresTestConfiguration;
import com.tableflow.testsupport.StripeMockContainer;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The wired adapter against stripe-mock, which refuses requests Stripe's API would refuse. */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class StripeMockIT {

  @Autowired private PaymentProvider provider;
  @Autowired private PlatformTransactionManager transactionManager;

  @DynamicPropertySource
  static void useStripeMock(DynamicPropertyRegistry registry) {
    registry.add("tableflow.stripe.api-base", StripeMockContainer::baseUrl);
  }

  @Test
  void createIntent_insideAServiceTransaction_isRefused() {
    var charge = aCharge();
    var transaction = new TransactionTemplate(transactionManager);

    assertThatThrownBy(() -> transaction.execute(status -> provider.createIntent(charge)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("transaction");
  }

  @Test
  void createIntent_aValidCharge_isAcceptedByTheApiDescription() {
    var intent = provider.createIntent(aCharge());

    assertThat(intent.id()).startsWith("pi_");
    assertThat(intent.clientSecret()).isNotBlank();
  }

  private static Charge aCharge() {
    return new Charge(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Money.of(2450, "EUR"));
  }
}
