package com.tableflow.order.application.security;

import java.util.UUID;

/** An anonymous customer, known only by what the verified session token says. */
public record CustomerPrincipal(UUID restaurantId, UUID tableId, UUID sessionId) {}
