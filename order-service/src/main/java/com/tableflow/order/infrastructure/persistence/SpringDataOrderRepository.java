package com.tableflow.order.infrastructure.persistence;

import com.tableflow.order.application.OrderRepository;
import com.tableflow.order.domain.Order;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.repository.Repository;

/** Spring Data implements the port; extending only the marker exposes nothing else. */
interface SpringDataOrderRepository extends OrderRepository, Repository<Order, UUID> {

  @Override
  @EntityGraph(attributePaths = "lines")
  Optional<Order> findByIdAndRestaurantId(UUID id, UUID restaurantId);
}
