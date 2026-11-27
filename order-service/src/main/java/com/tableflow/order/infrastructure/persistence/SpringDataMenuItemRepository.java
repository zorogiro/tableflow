package com.tableflow.order.infrastructure.persistence;

import com.tableflow.order.application.MenuItemRepository;
import com.tableflow.order.domain.MenuItem;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Spring Data implements the port; extending only the marker exposes nothing else. */
interface SpringDataMenuItemRepository extends MenuItemRepository, Repository<MenuItem, UUID> {

  /**
   * Shared locks: orders do not block each other, but a change to an item waits for them. Taken in
   * ID order, which any future writer of several items must follow too.
   */
  @Override
  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query(
      "select m from MenuItem m where m.restaurantId = :restaurantId and m.id in :ids order by m.id")
  List<MenuItem> findForOrdering(
      @Param("restaurantId") UUID restaurantId, @Param("ids") Collection<UUID> ids);
}
