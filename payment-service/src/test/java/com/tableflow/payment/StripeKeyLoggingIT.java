package com.tableflow.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.tableflow.payment.application.Charge;
import com.tableflow.payment.application.PaymentProvider;
import com.tableflow.payment.domain.Money;
import com.tableflow.testsupport.PostgresTestConfiguration;
import com.tableflow.testsupport.StripeMockContainer;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Whoever turns debug logging on to look into a payment must not find the Stripe key in it: the
 * JDK's HTTP client prints request headers at that level.
 */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
    properties = {"logging.level.root=DEBUG", "tableflow.stripe.api-key=sk_test_canary"})
@Import(PostgresTestConfiguration.class)
class StripeKeyLoggingIT {

  @Autowired private PaymentProvider provider;

  @DynamicPropertySource
  static void useStripeMock(DynamicPropertyRegistry registry) {
    registry.add("tableflow.stripe.api-base", StripeMockContainer::baseUrl);
  }

  @Test
  void createIntent_atDebugLevel_logsNeitherTheKeyNorTheClientSecret(CapturedOutput output) {
    var intent =
        provider.createIntent(
            new Charge(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Money.of(100, "EUR")));

    assertThat(output)
        .contains(intent.id())
        .doesNotContain("sk_test_canary", intent.clientSecret());
  }
}
