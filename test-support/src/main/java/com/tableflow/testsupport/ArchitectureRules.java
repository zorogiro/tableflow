package com.tableflow.testsupport;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.conditions.ArchPredicates.are;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import java.net.URL;
import java.util.stream.Stream;

/**
 * Architecture rules shared by the services: {@code api → application → domain}, with {@code
 * infrastructure} implementing the ports of the inner layers.
 *
 * <p>Every rule takes the service base package, for example {@code com.tableflow.order}. Empty
 * layers are allowed, so rules must be checked against {@link #mainClassesOf(Class)}, which refuses
 * to return nothing.
 */
public final class ArchitectureRules {

  private static final String API = "api";
  private static final String APPLICATION = "application";
  private static final String DOMAIN = "domain";
  private static final String INFRASTRUCTURE = "infrastructure";

  /** The only places allowed to send to Kafka: the outbox relay and retry/dead-letter setup. */
  private static final String OUTBOX = "infrastructure.outbox";

  private static final String RETRY = "infrastructure.retry";

  private static final String SPRING_BOOT_APPLICATION =
      "org.springframework.boot.autoconfigure.SpringBootApplication";

  private ArchitectureRules() {}

  /** All compiled production classes of the module that contains {@code applicationClass}. */
  public static JavaClasses mainClassesOf(Class<?> applicationClass) {
    return classesAt(applicationClass.getProtectionDomain().getCodeSource().getLocation());
  }

  static JavaClasses classesAt(URL location) {
    JavaClasses imported = new ClassFileImporter().importUrl(location);
    if (imported.isEmpty()) {
      throw new IllegalStateException("No classes found at " + location);
    }
    return imported;
  }

  /** Every rule a service must respect. */
  public static Stream<ArchRule> all(String basePackage) {
    return Stream.of(
        layersDependInwards(basePackage),
        kafkaOnlyInInfrastructure(basePackage),
        kafkaProducersOnlyInOutbox(basePackage),
        outboundClientsOnlyInInfrastructure(basePackage),
        domainFreeOfWebTypes(basePackage),
        everyClassInALayer(basePackage));
  }

  /** Dependencies between layers only point inwards. */
  public static ArchRule layersDependInwards(String basePackage) {
    return layeredArchitecture()
        .consideringOnlyDependenciesInLayers()
        .withOptionalLayers(true)
        .layer(API)
        .definedBy(subPackages(basePackage, API))
        .layer(APPLICATION)
        .definedBy(subPackages(basePackage, APPLICATION))
        .layer(DOMAIN)
        .definedBy(subPackages(basePackage, DOMAIN))
        .layer(INFRASTRUCTURE)
        .definedBy(subPackages(basePackage, INFRASTRUCTURE))
        .whereLayer(API)
        .mayNotBeAccessedByAnyLayer()
        .whereLayer(INFRASTRUCTURE)
        .mayNotBeAccessedByAnyLayer()
        .whereLayer(APPLICATION)
        .mayOnlyBeAccessedByLayers(API, INFRASTRUCTURE)
        .whereLayer(DOMAIN)
        .mayOnlyBeAccessedByLayers(API, APPLICATION, INFRASTRUCTURE);
  }

  /** Only infrastructure may know that Kafka exists. */
  public static ArchRule kafkaOnlyInInfrastructure(String basePackage) {
    return noClasses()
        .that()
        .resideOutsideOfPackage(subPackages(basePackage, INFRASTRUCTURE))
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("org.apache.kafka..", "org.springframework.kafka..")
        .allowEmptyShould(true);
  }

  /**
   * Business code writes to the outbox and never publishes (CLAUDE.md rule 1). A Kafka sender
   * elsewhere in infrastructure could be called through a port, which would bypass the outbox.
   */
  public static ArchRule kafkaProducersOnlyInOutbox(String basePackage) {
    DescribedPredicate<JavaClass> kafkaSender =
        assignableTo("org.springframework.kafka.core.KafkaOperations")
            .or(assignableTo("org.springframework.kafka.core.ProducerFactory"))
            .or(assignableTo("org.apache.kafka.clients.producer.Producer"))
            // A listener with @SendTo publishes its return value without naming any sender type.
            .or(assignableTo("org.springframework.messaging.handler.annotation.SendTo"));
    return noClasses()
        .that()
        .resideOutsideOfPackages(subPackages(basePackage, OUTBOX), subPackages(basePackage, RETRY))
        .should()
        .dependOnClassesThat(kafkaSender)
        .as("only the outbox relay and retry setup may send to Kafka")
        .allowEmptyShould(true);
  }

  /**
   * Calls to other systems (Stripe, HTTP) are made by adapters: the inner layers see only their own
   * ports.
   */
  public static ArchRule outboundClientsOnlyInInfrastructure(String basePackage) {
    DescribedPredicate<JavaClass> outboundClient =
        resideInAnyPackage(
                "com.stripe..",
                "java.net.http..",
                "org.apache.hc..",
                "okhttp3..",
                "org.springframework.http.client..",
                "org.springframework.web.client..",
                "org.springframework.web.reactive.function.client..",
                "org.springframework.web.service..",
                "org.springframework.cloud.openfeign..")
            .or(assignableTo("java.net.URLConnection"));
    return noClasses()
        .that()
        .resideOutsideOfPackage(subPackages(basePackage, INFRASTRUCTURE))
        .should()
        .dependOnClassesThat(outboundClient)
        .as("only infrastructure calls other systems")
        .allowEmptyShould(true);
  }

  /** The domain model does not depend on HTTP or servlet types. */
  public static ArchRule domainFreeOfWebTypes(String basePackage) {
    return noClasses()
        .that()
        .resideInAPackage(subPackages(basePackage, DOMAIN))
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "org.springframework.web..", "org.springframework.http..", "jakarta.servlet..")
        .allowEmptyShould(true);
  }

  /**
   * Nothing escapes the other rules by living outside a layer, or outside the base package. The one
   * exception is the Spring Boot application class, directly in the base package.
   */
  public static ArchRule everyClassInALayer(String basePackage) {
    DescribedPredicate<JavaClass> theApplicationClass =
        resideInAPackage(basePackage)
            .and(
                DescribedPredicate.describe(
                    "annotated with @SpringBootApplication",
                    javaClass -> javaClass.isAnnotatedWith(SPRING_BOOT_APPLICATION)));
    return classes()
        .that(are(DescribedPredicate.not(theApplicationClass)))
        .should()
        .resideInAnyPackage(
            subPackages(basePackage, API),
            subPackages(basePackage, APPLICATION),
            subPackages(basePackage, DOMAIN),
            subPackages(basePackage, INFRASTRUCTURE))
        .allowEmptyShould(true);
  }

  private static String subPackages(String basePackage, String name) {
    return basePackage + "." + name + "..";
  }
}
