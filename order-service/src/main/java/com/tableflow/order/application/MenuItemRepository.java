package com.tableflow.order.application;

import com.tableflow.order.domain.MenuItem;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/** Menu items, always read within one restaurant. */
public interface MenuItemRepository {

  MenuItem save(MenuItem item);

  Optional<MenuItem> findByIdAndRestaurantId(UUID id, UUID restaurantId);

  /** The item, if it is still on the menu. */
  Optional<MenuItem> findByIdAndRestaurantIdAndArchivedAtIsNull(UUID id, UUID restaurantId);

  /** The menu: every item that is not archived. */
  Page<MenuItem> findByRestaurantIdAndArchivedAtIsNull(UUID restaurantId, Pageable page);

  /**
   * The requested items that exist in this restaurant, locked against changes until the current
   * transaction ends.
   */
  List<MenuItem> findForOrdering(UUID restaurantId, Collection<UUID> ids);
}
