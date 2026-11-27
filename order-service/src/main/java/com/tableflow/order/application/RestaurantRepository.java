package com.tableflow.order.application;

import com.tableflow.order.domain.Restaurant;
import java.util.Optional;
import java.util.UUID;

/** The tenants. The ID of a restaurant is its {@code restaurantId}. */
public interface RestaurantRepository {

  Restaurant save(Restaurant restaurant);

  Optional<Restaurant> findById(UUID restaurantId);
}
