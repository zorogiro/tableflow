package com.tableflow.order.application;

import com.tableflow.order.domain.Order;
import java.util.Optional;
import java.util.UUID;

/** Orders, always read within one restaurant. */
public interface OrderRepository {

  Order save(Order order);

  /** The order with its lines loaded. */
  Optional<Order> findByIdAndRestaurantId(UUID id, UUID restaurantId);
}
