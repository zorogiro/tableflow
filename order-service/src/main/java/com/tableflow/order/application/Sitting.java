package com.tableflow.order.application;

import java.util.Currency;
import java.util.UUID;

/** A customer's view of the session they joined. */
public record Sitting(
    UUID sessionId, String restaurantName, String tableLabel, Currency currency) {}
