package com.tableflow.order.infrastructure.persistence;

import com.tableflow.order.application.DiningTableRepository;
import com.tableflow.order.domain.DiningTable;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/** Spring Data implements the port; extending only the marker exposes nothing else. */
interface SpringDataDiningTableRepository
    extends DiningTableRepository, Repository<DiningTable, UUID> {}
