package com.tableflow.order.application;

import java.time.Instant;
import java.util.UUID;

/** What a session token says: which sitting, and until when. */
public record SessionGrant(UUID restaurantId, UUID tableId, UUID sessionId, Instant expiresAt) {}
