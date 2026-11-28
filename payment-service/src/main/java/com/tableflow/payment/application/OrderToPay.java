package com.tableflow.payment.application;

import com.tableflow.payment.domain.Money;
import java.util.UUID;

/**
 * A submitted order, as order-service announced it.
 *
 * @param eventId identifies the announcement, so that a repeated delivery changes nothing
 */
public record OrderToPay(
    UUID eventId, UUID restaurantId, UUID orderId, UUID tableId, UUID sessionId, Money total) {}
