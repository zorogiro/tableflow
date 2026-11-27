package com.tableflow.order.application;

import com.tableflow.order.application.security.CustomerPrincipal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Which order each Idempotency-Key of a sitting created. */
public interface IdempotencyStore {

  Optional<Record> find(CustomerPrincipal customer, String key);

  /**
   * Takes the key in the current transaction. Returns false if another transaction already has it;
   * if that one has not committed yet, this call waits for its outcome.
   */
  boolean claim(CustomerPrincipal customer, String key, Record record, Instant now);

  /**
   * @param requestHash fingerprint of the request that used the key first
   * @param orderId the order it created
   */
  record Record(String requestHash, UUID orderId) {}
}
