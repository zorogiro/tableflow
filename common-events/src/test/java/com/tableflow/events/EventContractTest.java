package com.tableflow.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class EventContractTest {

  private static final UUID ID = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-27T12:00:00Z");
  private static final OrderCreated.Line SOUP =
      new OrderCreated.Line(1, ID, "Soup", 650, 2, "KITCHEN");

  @Test
  void orderCreated_linesChangedAfterwards_isUnaffected() {
    var lines = new ArrayList<>(List.of(SOUP));
    var event = new OrderCreated(ID, ID, "7", ID, 1300, "EUR", lines);

    lines.clear();

    assertThat(event.lines()).containsExactly(SOUP);
    assertThatThrownBy(() -> event.lines().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  static Stream<Executable> incompleteOrders() {
    var one = List.of(SOUP);
    return Stream.of(
        () -> new OrderCreated(null, ID, "7", ID, 1300, "EUR", one),
        () -> new OrderCreated(ID, null, "7", ID, 1300, "EUR", one),
        () -> new OrderCreated(ID, ID, null, ID, 1300, "EUR", one),
        () -> new OrderCreated(ID, ID, " ", ID, 1300, "EUR", one),
        () -> new OrderCreated(ID, ID, "7", null, 1300, "EUR", one),
        () -> new OrderCreated(ID, ID, "7", ID, 1300, null, one),
        () -> new OrderCreated(ID, ID, "7", ID, 1300, "EUR", null),
        () -> new OrderCreated(ID, ID, "7", ID, 1300, "EUR", List.of()),
        // A missing total reads as zero.
        () -> new OrderCreated(ID, ID, "7", ID, 0, "EUR", one),
        () -> new OrderCreated(ID, ID, "7", ID, 1299, "EUR", one));
  }

  @ParameterizedTest
  @MethodSource("incompleteOrders")
  void orderCreated_incompleteOrInconsistent_cannotBeBuilt(Executable construction) {
    assertThatThrownBy(construction::execute)
        .isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);
  }

  static Stream<Executable> incompleteLines() {
    return Stream.of(
        () -> new OrderCreated.Line(0, ID, "Soup", 1, 1, "BAR"),
        () -> new OrderCreated.Line(1, null, "Soup", 1, 1, "BAR"),
        () -> new OrderCreated.Line(1, ID, null, 1, 1, "BAR"),
        () -> new OrderCreated.Line(1, ID, "Soup", -1, 1, "BAR"),
        () -> new OrderCreated.Line(1, ID, "Soup", 1, 0, "BAR"),
        () -> new OrderCreated.Line(1, ID, "Soup", 1, 1, ""));
  }

  @ParameterizedTest
  @MethodSource("incompleteLines")
  void orderLine_incomplete_cannotBeBuilt(Executable construction) {
    assertThatThrownBy(construction::execute)
        .isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);
  }

  @Test
  void orderCreated_freeLineBesideAPaidOne_isAccepted() {
    var water = new OrderCreated.Line(2, ID, "Water", 0, 1, "BAR");

    var event = new OrderCreated(ID, ID, "7", ID, 1300, "EUR", List.of(SOUP, water));

    assertThat(event.lines()).hasSize(2);
  }

  @Test
  void envelope_complete_keepsItsValues() {
    var envelope = new EventEnvelope<>(ID, "order.created", 1, NOW, ID, ID, "payload");

    assertThat(envelope.eventType()).isEqualTo("order.created");
    assertThat(envelope.payload()).isEqualTo("payload");
  }

  @ParameterizedTest
  @CsvSource({"' ', 1", "order.created, 0"})
  void envelope_withoutTypeOrVersion_isRejected(String type, int version) {
    assertThatThrownBy(() -> new EventEnvelope<>(ID, type, version, NOW, ID, ID, "payload"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void envelope_withoutPayload_isRejected() {
    assertThatThrownBy(() -> new EventEnvelope<>(ID, "order.created", 1, NOW, ID, ID, null))
        .isInstanceOf(NullPointerException.class);
  }
}
