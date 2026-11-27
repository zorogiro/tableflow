package com.tableflow.order.application;

import java.util.UUID;

/** What the printed QR code of a table says. */
public record TableCode(UUID restaurantId, UUID tableId) {}
