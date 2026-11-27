package com.tableflow.order.application;

import java.time.Duration;

/**
 * Rules for the access a customer gets.
 *
 * @param tokenLifetime how long a session token is valid, while the table stays open
 */
public record SessionPolicy(Duration tokenLifetime) {}
