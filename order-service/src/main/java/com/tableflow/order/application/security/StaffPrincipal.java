package com.tableflow.order.application.security;

import java.util.UUID;

/** A member of staff, acting for exactly one restaurant. */
public record StaffPrincipal(UUID restaurantId) {}
