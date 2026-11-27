package com.tableflow.order.api;

import com.tableflow.order.application.OrderService;
import com.tableflow.order.application.TraceId;
import com.tableflow.order.application.security.CustomerPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A customer's orders. */
@RestController
@RequestMapping("/api/v1/orders")
class OrderController {

  private final OrderService orders;

  OrderController(OrderService orders) {
    this.orders = orders;
  }

  @PostMapping
  @Operation(summary = "Customer: submit an order; prices and total come from the menu")
  @ApiResponse(responseCode = "201", description = "Created, or the response of an earlier try")
  @ApiResponse(responseCode = "400", description = "Invalid body or Idempotency-Key")
  @ApiResponse(responseCode = "401", description = "Missing, invalid, expired or closed token")
  @ApiResponse(responseCode = "403", description = "Not a customer")
  @ApiResponse(responseCode = "409", description = "The data changed at the same moment; retry")
  @ApiResponse(
      responseCode = "422",
      description =
          "Unknown or unavailable item, a table closed meanwhile, or a key used for another order")
  ResponseEntity<OrderResponse> place(
      @AuthenticationPrincipal CustomerPrincipal customer,
      @Parameter(description = "A random UUID, new for each order and repeated on retries")
          @RequestHeader("Idempotency-Key")
          @Pattern(regexp = "[A-Za-z0-9._-]{16,64}")
          String idempotencyKey,
      @RequestAttribute(TraceId.REQUEST_ATTRIBUTE) String requestId,
      @Valid @RequestBody CreateOrderRequest request) {
    var order =
        OrderResponse.of(orders.place(customer, idempotencyKey, request.toNewOrder(), requestId));
    return ResponseEntity.created(URI.create("/api/v1/orders/" + order.id())).body(order);
  }

  @GetMapping("/{orderId}")
  @Operation(summary = "Customer: an order of this sitting, with its current status")
  @ApiResponse(responseCode = "200", description = "The order")
  @ApiResponse(responseCode = "401", description = "Missing, invalid, expired or closed token")
  @ApiResponse(responseCode = "403", description = "Not a customer")
  @ApiResponse(responseCode = "404", description = "No such order in this sitting")
  OrderResponse get(
      @AuthenticationPrincipal CustomerPrincipal customer, @PathVariable UUID orderId) {
    return OrderResponse.of(orders.get(customer, orderId));
  }
}
