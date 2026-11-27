package com.tableflow.order.api;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** The table to open. The restaurant comes from who is asking. */
record OpenSessionRequest(@NotNull UUID tableId) {}
