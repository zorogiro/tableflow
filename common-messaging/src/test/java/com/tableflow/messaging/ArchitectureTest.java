package com.tableflow.messaging;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class ArchitectureTest {

  /**
   * The rules of a service do not scan this library (ADR 0011): only its retry and, later, outbox
   * packages may hold anything that sends.
   */
  @Test
  void onlyTheSendingPackages_maySendToKafka() {
    var classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.tableflow.messaging");

    noClasses()
        .that()
        .resideOutsideOfPackages("..messaging.retry..", "..messaging.outbox..")
        .should()
        .dependOnClassesThat(
            assignableTo("org.springframework.kafka.core.KafkaOperations")
                .or(assignableTo("org.springframework.kafka.core.ProducerFactory"))
                .or(assignableTo("org.apache.kafka.clients.producer.Producer")))
        .check(classes);
  }
}
