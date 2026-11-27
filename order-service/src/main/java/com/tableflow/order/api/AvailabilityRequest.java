package com.tableflow.order.api;

import jakarta.validation.constraints.NotNull;

record AvailabilityRequest(@NotNull Boolean available) {}
