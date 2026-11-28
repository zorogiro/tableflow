# 0011. A shared library for the messaging plumbing

- Status: accepted
- Date: 2026-11-28

## Context
Every service consumes events and publishes them through an outbox. The rules are
the same everywhere and easy to get subtly wrong: reading the envelope strictly,
remembering processed event IDs in the right transaction, retrying and
dead-lettering, claiming outbox rows without reordering them. The reviews of the
first relay found several such faults.

## Decision
A Maven module `common-messaging` holds this plumbing. `common-events` stays the
contract between services, without framework code.

- T11 adds the consumer side: envelope reading, processed events, the retry topic
  policy and topic declaration.
- T13 moves the outbox writer and relay there, when a second service needs them.
  The writer uses plain SQL on the connection of the caller's transaction. Each
  service supplies `PendingChanges`, which flushes what JPA still holds, so that
  the changed record is locked before its event gets a position.
- Each service still owns its tables: the library expects them, the service's own
  migrations create them.
- A service switches a part on explicitly (`@Import`), nothing is automatic.
- Business code depends only on small interfaces such as `ProcessedEvents`.

## Alternatives considered
- Copy the code into each service: services stay fully independent, but each fault
  must be found and fixed three times, and the copies drift.
- A framework (for example Eventuate or Debezium with an inbox): less code of our
  own, but more to run on an 8 GB machine and less to explain.

## Consequences
- A change to the library changes every service in the same build. In this single
  repository that is wanted; with separate repositories the library would need
  versions and compatibility rules.
- The table layout the library expects is part of its interface: changing it needs
  a migration in each service.
- The architecture rules of a service do not scan the library, so the library
  checks for itself that only its sending packages send to Kafka.
