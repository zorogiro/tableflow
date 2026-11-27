package com.tableflow.order.domain;

import static com.tableflow.order.domain.CancellationReason.CANCELLED_BEFORE_PAYMENT;
import static com.tableflow.order.domain.CancellationReason.PAYMENT_FAILED;
import static com.tableflow.order.domain.CancellationReason.REJECTED_AND_REFUNDED;
import static com.tableflow.order.domain.Fixtures.NOW;
import static com.tableflow.order.domain.Fixtures.aMenuItem;
import static com.tableflow.order.domain.Fixtures.aRestaurant;
import static com.tableflow.order.domain.Fixtures.aTable;
import static com.tableflow.order.domain.Fixtures.anOpenSession;
import static com.tableflow.order.domain.Fixtures.anOrder;
import static com.tableflow.order.domain.OrderStatus.ACCEPTED;
import static com.tableflow.order.domain.OrderStatus.AWAITING_PAYMENT;
import static com.tableflow.order.domain.OrderStatus.CANCELLED;
import static com.tableflow.order.domain.OrderStatus.PAID;
import static com.tableflow.order.domain.OrderStatus.READY;
import static com.tableflow.order.domain.OrderStatus.REJECTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Every operation from every status: the legal moves succeed, all others throw. */
class OrderStateMachineTest {

  private static final Instant LATER = NOW.plusSeconds(30);

  enum Operation {
    MARK_PAID(Order::markPaid, Map.of(AWAITING_PAYMENT, PAID)),
    ACCEPT(Order::accept, Map.of(PAID, ACCEPTED)),
    MARK_READY(Order::markReady, Map.of(ACCEPTED, READY)),
    REJECT(Order::reject, Map.of(PAID, REJECTED, ACCEPTED, REJECTED)),
    CANCEL_UNPAID(
        (order, now) -> order.cancelUnpaid(CANCELLED_BEFORE_PAYMENT, now),
        Map.of(AWAITING_PAYMENT, CANCELLED)),
    COMPLETE_REFUND(Order::completeRefund, Map.of(REJECTED, CANCELLED));

    private final BiConsumer<Order, Instant> action;
    private final Map<OrderStatus, OrderStatus> legalMoves;

    Operation(BiConsumer<Order, Instant> action, Map<OrderStatus, OrderStatus> legalMoves) {
      this.action = action;
      this.legalMoves = legalMoves;
    }
  }

  static Stream<Arguments> legalMoves() {
    return Arrays.stream(Operation.values())
        .flatMap(
            operation ->
                operation.legalMoves.entrySet().stream()
                    .map(move -> Arguments.of(operation, move.getKey(), move.getValue())));
  }

  static Stream<Arguments> illegalMoves() {
    return Arrays.stream(Operation.values())
        .flatMap(
            operation ->
                Arrays.stream(OrderStatus.values())
                    .filter(from -> !operation.legalMoves.containsKey(from))
                    .map(from -> Arguments.of(operation, from)));
  }

  @ParameterizedTest(name = "{0} from {1} gives {2}")
  @MethodSource("legalMoves")
  void operation_legalStatus_movesTheOrder(Operation operation, OrderStatus from, OrderStatus to) {
    var order = orderIn(from);

    operation.action.accept(order, LATER);

    assertThat(order.status()).isEqualTo(to);
    assertThat(order.updatedAt()).isEqualTo(LATER);
    assertThat(order.cancellationReason().isPresent()).isEqualTo(to == CANCELLED);
  }

  @ParameterizedTest(name = "{0} from {1} is refused")
  @MethodSource("illegalMoves")
  void operation_illegalStatus_throwsAndChangesNothing(Operation operation, OrderStatus from) {
    var order = orderIn(from);
    var reason = order.cancellationReason();

    assertThatThrownBy(() -> operation.action.accept(order, LATER))
        .isInstanceOf(IllegalStateTransitionException.class)
        .hasMessageContaining(from.name());

    assertThat(order.status()).isEqualTo(from);
    assertThat(order.updatedAt()).isEqualTo(NOW);
    assertThat(order.cancellationReason()).isEqualTo(reason);
  }

  @Test
  void cancelUnpaid_paymentFailed_recordsThatReason() {
    var order = orderIn(AWAITING_PAYMENT);

    order.cancelUnpaid(PAYMENT_FAILED, LATER);

    assertThat(order.cancellationReason()).contains(PAYMENT_FAILED);
  }

  @Test
  void cancelUnpaid_refundReason_isRejected() {
    var order = orderIn(AWAITING_PAYMENT);

    assertThatThrownBy(() -> order.cancelUnpaid(REJECTED_AND_REFUNDED, LATER))
        .isInstanceOf(BusinessRuleException.class);
    assertThat(order.status()).isEqualTo(AWAITING_PAYMENT);
  }

  @Test
  void completeRefund_rejectedOrder_recordsTheRefundReason() {
    var order = orderIn(REJECTED);

    order.completeRefund(LATER);

    assertThat(order.cancellationReason()).contains(REJECTED_AND_REFUNDED);
  }

  @Test
  void canBecome_everyPair_matchesTheDocumentedTable() {
    var documented =
        Map.of(
            AWAITING_PAYMENT, List.of(PAID, CANCELLED),
            PAID, List.of(ACCEPTED, REJECTED),
            ACCEPTED, List.of(READY, REJECTED),
            REJECTED, List.of(CANCELLED),
            READY, List.<OrderStatus>of(),
            CANCELLED, List.<OrderStatus>of());

    for (OrderStatus from : OrderStatus.values()) {
      assertThat(Arrays.stream(OrderStatus.values()).filter(from::canBecome))
          .as("successors of %s", from)
          .containsExactlyInAnyOrderElementsOf(documented.get(from));
    }
  }

  /** Reaches a status through the public operations only. */
  private static Order orderIn(OrderStatus status) {
    var restaurant = aRestaurant();
    var order =
        anOrder(anOpenSession(aTable(restaurant)))
            .withItem(aMenuItem(restaurant).build(), 1)
            .build();
    switch (status) {
      case AWAITING_PAYMENT -> {}
      case PAID -> order.markPaid(NOW);
      case ACCEPTED -> {
        order.markPaid(NOW);
        order.accept(NOW);
      }
      case READY -> {
        order.markPaid(NOW);
        order.accept(NOW);
        order.markReady(NOW);
      }
      case REJECTED -> {
        order.markPaid(NOW);
        order.reject(NOW);
      }
      case CANCELLED -> order.cancelUnpaid(CANCELLED_BEFORE_PAYMENT, NOW);
    }
    return order;
  }
}
