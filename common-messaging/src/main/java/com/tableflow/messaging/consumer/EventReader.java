package com.tableflow.messaging.consumer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tableflow.events.EventEnvelope;
import com.tableflow.events.OrderEvent;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Reads the value of a record as an event (docs/events.md). The caller names the type and version
 * it understands; no class name is ever taken from the wire. Fields added later are ignored, but
 * nothing is coerced or assumed: an amount that is not a whole number, or is missing, must fail
 * rather than become some other amount.
 */
public final class EventReader {

  private final ObjectMapper mapper = strictMapper();

  /** The envelope without the payload, whose type depends on the version. */
  private record Header(UUID eventId, Instant occurredAt, UUID restaurantId, UUID correlationId) {}

  /**
   * @param key the record key, which must be the order of the event
   * @param value the record value
   * @throws UnreadableEventException if the record is not such an event
   */
  public <T extends OrderEvent> EventEnvelope<T> read(
      String key, String value, String eventType, int eventVersion, Class<T> payloadType) {
    JsonNode tree = parse(value);
    requireTypeAndVersion(tree, eventType, eventVersion);
    requireTime(tree);
    Header header = convert(tree, Header.class, "envelope");
    T payload = convert(tree.get("payload"), payloadType, "payload");
    if (header.eventId() == null
        || header.restaurantId() == null
        || header.correlationId() == null
        || payload == null) {
      throw new UnreadableEventException("The envelope is incomplete");
    }
    if (!header.correlationId().toString().equals(key)) {
      throw new UnreadableEventException(
          "Event %s: the record key is not its correlation ID".formatted(header.eventId()));
    }
    if (!header.correlationId().equals(payload.orderId())) {
      throw new UnreadableEventException(
          "Event %s: the payload belongs to another order".formatted(header.eventId()));
    }
    return new EventEnvelope<>(
        header.eventId(),
        eventType,
        eventVersion,
        header.occurredAt(),
        header.restaurantId(),
        header.correlationId(),
        payload);
  }

  private JsonNode parse(String value) {
    if (value == null) {
      throw new UnreadableEventException("The record has no value");
    }
    try {
      JsonNode tree =
          mapper
              .readerFor(JsonNode.class)
              .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
              .readValue(value);
      if (tree == null || !tree.isObject()) {
        throw new UnreadableEventException("The record is not a JSON object");
      }
      return tree;
    } catch (JsonProcessingException e) {
      // Not chained: the parser's message quotes the record.
      throw new UnreadableEventException("The record is not well-formed JSON");
    }
  }

  private static void requireTypeAndVersion(JsonNode tree, String eventType, int eventVersion) {
    if (!eventType.equals(tree.path("eventType").textValue())) {
      throw new UnreadableEventException("Expected an event of type " + eventType);
    }
    JsonNode version = tree.path("eventVersion");
    if (!version.isInt() || version.intValue() != eventVersion) {
      throw new UnreadableEventException(
          "Unsupported version of %s; this consumer reads version %d"
              .formatted(eventType, eventVersion));
    }
  }

  /** Jackson would also read a number, quoted or not, as a time. */
  private static void requireTime(JsonNode tree) {
    String time = tree.path("occurredAt").textValue();
    if (time != null) {
      try {
        Instant.parse(time);
        return;
      } catch (DateTimeParseException e) {
        // Not chained: the message quotes the record.
      }
    }
    throw new UnreadableEventException("The event has no time in ISO-8601");
  }

  private <T> T convert(JsonNode node, Class<T> type, String part) {
    try {
      return mapper.treeToValue(node, type);
    } catch (JsonMappingException e) {
      throw new UnreadableEventException(
          "The event %s cannot be read at '%s'".formatted(part, pathOf(e)));
    } catch (JsonProcessingException | IllegalArgumentException e) {
      throw new UnreadableEventException("The event %s cannot be read".formatted(part));
    }
  }

  /** Field names and positions only, which are the contract's and not the event's content. */
  private static String pathOf(JsonMappingException error) {
    return error.getPath().stream()
        .map(step -> step.getFieldName() != null ? step.getFieldName() : "" + step.getIndex())
        .collect(Collectors.joining("."));
  }

  private static ObjectMapper strictMapper() {
    ObjectMapper mapper =
        JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();
    var text = mapper.coercionConfigFor(LogicalType.Textual);
    text.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
    text.setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
    text.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
    return mapper;
  }
}
