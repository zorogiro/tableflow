package com.tableflow.messaging.outbox;

/**
 * Writes what the current transaction has changed but not yet sent to the database. The outbox does
 * this before it adds a row: the changed record is then locked first, so that the positions of its
 * events follow the order of its transactions. A service using JPA flushes the persistence context;
 * one that writes SQL directly has nothing to do.
 */
@FunctionalInterface
public interface PendingChanges {

  void flush();
}
