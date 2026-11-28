package com.tableflow.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import java.nio.file.Path;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ArchitectureRulesTest {

  private static final String FIXTURES = "com.tableflow.testsupport.fixtures";
  private static final String CLEAN = FIXTURES + ".clean";
  private static final String BARE = FIXTURES + ".bare";
  private static final String VIOLATING = FIXTURES + ".violating";
  private static final String OUTSIDER = FIXTURES + ".outsider";

  static Stream<ArchRule> rulesForCleanPackage() {
    return ArchitectureRules.all(CLEAN);
  }

  static Stream<ArchRule> rulesForBarePackage() {
    return ArchitectureRules.all(BARE);
  }

  static Stream<Arguments> forbiddenDependencies() {
    return Stream.of(
            offenders(
                ArchitectureRules::layersDependInwards,
                "ApiUsesInfrastructure",
                "ApplicationUsesApi",
                "ApplicationUsesInfrastructure",
                "DomainUsesApi",
                "DomainUsesApplication",
                "DomainUsesInfrastructure",
                "InfrastructureUsesApi"),
            offenders(
                ArchitectureRules::kafkaOnlyInInfrastructure,
                "ApiUsesKafka",
                "ApplicationUsesKafka",
                "DomainUsesSpringKafka",
                "ViolatingApplication"),
            offenders(
                ArchitectureRules::noKafkaSenders,
                "SendsWithTemplate",
                "SendsWithOperations",
                "BuildsProducer",
                "SendsWithRawProducer",
                "SendsViaReplyAnnotation",
                "SendsFromAnOutboxPackage",
                "SendsFromARetryPackage",
                "ViolatingApplication"),
            offenders(
                ArchitectureRules::outboundClientsOnlyInInfrastructure,
                "ApplicationUsesStripe",
                "ApiUsesRestClient",
                "ApiUsesUrlConnection",
                "DomainUsesHttpClient"),
            offenders(
                ArchitectureRules::domainFreeOfWebTypes,
                "DomainUsesHttp",
                "DomainUsesWebClient",
                "DomainUsesServlet"),
            offenders(
                ArchitectureRules::everyClassInALayer, "Stray", "NestedApplication", "Outsider"))
        .flatMap(Function.identity());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("rulesForCleanPackage")
  void rule_cleanPackage_passes(ArchRule rule) {
    JavaClasses classes = importPackages(CLEAN);

    assertThat(classes).hasSizeGreaterThanOrEqualTo(6);
    assertThat(rule.evaluate(classes).getFailureReport().getDetails()).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("rulesForBarePackage")
  void rule_serviceWithOnlyAnApplicationClass_passes(ArchRule rule) {
    JavaClasses classes = importPackages(BARE);

    assertThat(classes).hasSize(1);
    assertThat(rule.evaluate(classes).getFailureReport().getDetails()).isEmpty();
  }

  @ParameterizedTest(name = "{1}")
  @MethodSource("forbiddenDependencies")
  void rule_forbiddenDependency_reportsTheOffender(
      Function<String, ArchRule> rule, String offender) {
    var result = rule.apply(VIOLATING).evaluate(importPackages(VIOLATING, OUTSIDER));

    // The surrounding delimiters keep one fixture name from matching inside another.
    assertThat(result.getFailureReport().getDetails())
        .anySatisfy(detail -> assertThat(detail).containsPattern("\\." + offender + "[.>]"));
  }

  @Test
  void all_anyBasePackage_returnsEveryRule() {
    assertThat(ArchitectureRules.all(CLEAN)).hasSize(6);
  }

  @Test
  void mainClassesOf_classOfThisModule_importsItsProductionCodeOnly() {
    var classes = ArchitectureRules.mainClassesOf(ArchitectureRules.class);

    assertThat(classes.contain(ArchitectureRules.class)).isTrue();
    assertThat(classes.contain(ArchitectureRulesTest.class)).isFalse();
  }

  @Test
  void classesAt_locationWithoutClasses_fails(@TempDir Path emptyDirectory) throws Exception {
    var location = emptyDirectory.toUri().toURL();

    // Otherwise every rule would pass without looking at anything.
    assertThatThrownBy(() -> ArchitectureRules.classesAt(location))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageStartingWith("No classes found");
  }

  private static Stream<Arguments> offenders(
      Function<String, ArchRule> rule, String... offenderNames) {
    return Stream.of(offenderNames).map(offender -> Arguments.of(rule, offender));
  }

  private static JavaClasses importPackages(String... packages) {
    return new ClassFileImporter().importPackages(packages);
  }
}
