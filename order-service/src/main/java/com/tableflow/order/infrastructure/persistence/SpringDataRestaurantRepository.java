package com.tableflow.order.infrastructure.persistence;

import com.tableflow.order.application.RestaurantRepository;
import com.tableflow.order.domain.Restaurant;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/** Spring Data implements the port; extending only the marker exposes nothing else. */
interface SpringDataRestaurantRepository
    extends RestaurantRepository, Repository<Restaurant, UUID> {}
