package com.tableflow.order.infrastructure.persistence;

import com.tableflow.order.application.MenuItemRepository;
import com.tableflow.order.domain.MenuItem;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/** Spring Data implements the port; extending only the marker exposes nothing else. */
interface SpringDataMenuItemRepository extends MenuItemRepository, Repository<MenuItem, UUID> {}
