package com.tableflow.messaging.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tableflow.events.EventEnvelope;
import com.tableflow.events.OrderCreated;
import java.time.Instant;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class EventReaderTest {

  private static final String ORDER = "6f1c2a30-1111-4222-8333-944444444444";
  private static final String EVENT = "7a2d3b41-1111-4222-8333-944444444444";
  private static final String RESTAURANT = "8b3e4c52-1111-4222-8333-944444444444";

  private static final String VALID =
      """
      {"eventId":"%s","eventType":"order.created","eventVersion":1,
       "occurredAt":"2026-11-28T12:00:00.5Z","restaurantId":"%s","correlationId":"%s",
       "payload":{"orderId":"%s",
                  "tableId":"9c4f5d63-1111-4222-8333-944444444444","tableLabel":"SECRET-7",
                  "sessionId":"ad506e74-1111-4222-8333-944444444444",
                  "totalMinorUnits":1300,"currency":"EUR",
                  "lines":[{"lineNumber":1,"menuItemId":"be617f85-1111-4222-8333-944444444444",
                            "name":"SECRET-soup","unitPriceMinorUnits":650,"quantity":2,
                            "station":"KITCHEN"}]}}
      """
          .formatted(EVENT, RESTAURANT, ORDER, ORDER);

  private final EventReader reader = new EventReader();

  @Test
  void read_validEvent_returnsTheEnvelopeAndItsPayload() {
    EventEnvelope<OrderCreated> event = read(ORDER, VALID);

    assertThat(event.eventId()).isEqualTo(UUID.fromString(EVENT));
    assertThat(event.restaurantId()).isEqualTo(UUID.fromString(RESTAURANT));
    assertThat(event.occurredAt()).isEqualTo(Instant.parse("2026-11-28T12:00:00.5Z"));
    assertThat(event.payload().totalMinorUnits()).isEqualTo(1300);
    assertThat(event.payload().lines()).singleElement().extracting("quantity").isEqualTo(2);
  }

  @Test
  void read_fieldsAddedLater_areIgnored() {
    String extended =
        VALID
            .replace("\"eventVersion\":1,", "\"eventVersion\":1,\"later\":{\"a\":1},")
            .replace("\"currency\":\"EUR\",", "\"currency\":\"EUR\",\"note\":\"no onions\",")
            .replace("\"quantity\":2,", "\"quantity\":2,\"options\":[],");

    assertThat(read(ORDER, extended).payload().totalMinorUnits()).isEqualTo(1300);
  }

  static Stream<Arguments> unreadableEvents() {
    return Stream.of(
        broken("not JSON", json -> "SECRET not json"),
        broken("empty", json -> ""),
        broken("an array", json -> "[" + json + "]"),
        broken("truncated", json -> json.substring(0, json.length() / 2)),
        broken("trailing text", json -> json + "{}"),
        broken("duplicate field", replacing("\"quantity\":2", "\"quantity\":2,\"quantity\":1")),
        broken("no event ID", replacing("\"eventId\":\"" + EVENT + "\",", "")),
        broken("event ID not a UUID", replacing(EVENT, "SECRET")),
        broken("no restaurant", replacing("\"restaurantId\":\"" + RESTAURANT + "\",", "")),
        broken("no time", replacing("\"occurredAt\":\"2026-11-28T12:00:00.5Z\",", "")),
        broken("time as a number", replacing("\"2026-11-28T12:00:00.5Z\"", "1800000000")),
        broken("time as a quoted number", replacing("2026-11-28T12:00:00.5Z", "1800000000")),
        broken("time in words", replacing("2026-11-28T12:00:00.5Z", "SECRET noon")),
        broken("another type", replacing("\"order.created\"", "\"order.cancelled\"")),
        broken("no type", replacing("\"eventType\":\"order.created\",", "")),
        broken("a later version", replacing("\"eventVersion\":1", "\"eventVersion\":2")),
        broken("version as text", replacing("\"eventVersion\":1", "\"eventVersion\":\"1\"")),
        broken("version as a fraction", replacing("\"eventVersion\":1", "\"eventVersion\":1.0")),
        broken("no payload", json -> json.substring(0, json.indexOf(",\n \"payload\"")) + "}"),
        broken("fraction for an amount", replacing(":1300", ":1300.4")),
        broken("text for an amount", replacing(":1300", ":\"1300\"")),
        broken("no total", replacing("\"totalMinorUnits\":1300,", "")),
        broken("no price on a line", replacing("\"unitPriceMinorUnits\":650,", "")),
        broken(
            "a null price",
            replacing("\"unitPriceMinorUnits\":650", "\"unitPriceMinorUnits\":null")),
        broken("a fraction of a portion", replacing("\"quantity\":2", "\"quantity\":2.5")),
        broken("a number for a text", replacing("\"EUR\"", "978")),
        broken("a total that is not the sum", replacing(":1300", ":1400")),
        broken("a null line", replacing("\"lines\":[", "\"lines\":[null,")),
        broken(
            "another order in the payload",
            replacing("\"orderId\":\"" + ORDER, "\"orderId\":\"" + EVENT)),
        broken(
            "another order as correlation",
            replacing("\"correlationId\":\"" + ORDER, "\"correlationId\":\"" + EVENT)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unreadableEvents")
  void read_unusableEvent_isRefusedWithoutRepeatingItsContent(
      String name, UnaryOperator<String> damage) {
    String json = damage.apply(VALID);
    assertThat(json).isNotEqualTo(VALID);

    assertThatThrownBy(() -> read(ORDER, json))
        .isInstanceOf(UnreadableEventException.class)
        // The cause could quote the event, and would be logged with the exception.
        .hasNoCause()
        .hasMessageNotContaining("SECRET");
  }

  @ParameterizedTest
  @MethodSource("wrongKeys")
  void read_keyNotTheOrder_isRefused(String key) {
    assertThatThrownBy(() -> read(key, VALID))
        .isInstanceOf(UnreadableEventException.class)
        .hasMessageContaining("key");
  }

  static Stream<String> wrongKeys() {
    return Stream.of(null, "", EVENT);
  }

  @Test
  void read_noValue_isRefused() {
    assertThatThrownBy(() -> read(ORDER, null)).isInstanceOf(UnreadableEventException.class);
  }

  private EventEnvelope<OrderCreated> read(String key, String json) {
    return reader.read(key, json, OrderCreated.TYPE, OrderCreated.VERSION, OrderCreated.class);
  }

  private static Arguments broken(String name, UnaryOperator<String> damage) {
    return Arguments.of(name, damage);
  }

  private static UnaryOperator<String> replacing(String old, String replacement) {
    return json -> json.replace(old, replacement);
  }
}
