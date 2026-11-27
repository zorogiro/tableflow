package com.tableflow.order.application;

import com.tableflow.order.domain.DiningTable;
import java.util.Optional;
import java.util.UUID;

/** Tables, always read within one restaurant. */
public interface DiningTableRepository {

  DiningTable save(DiningTable table);

  Optional<DiningTable> findByIdAndRestaurantId(UUID id, UUID restaurantId);
}
