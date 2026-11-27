package com.tableflow.payment;

import com.tableflow.testsupport.ArchitectureRules;
import com.tngtech.archunit.lang.ArchRule;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ArchitectureTest {

  static Stream<ArchRule> rules() {
    return ArchitectureRules.all(PaymentServiceApplication.class.getPackageName());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("rules")
  void mainCode_architectureRule_isRespected(ArchRule rule) {
    rule.check(ArchitectureRules.mainClassesOf(PaymentServiceApplication.class));
  }
}
