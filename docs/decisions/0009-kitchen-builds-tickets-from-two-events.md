# 0009. The kitchen builds tickets from order.created and payment.completed

- Status: proposed
- Date: 2026-11-27

## Context
The kitchen must only prepare paid orders, so tickets start with
`payment.completed`. It also needs the order lines, their stations and the table,
which order-service owns, and services do not call each other synchronously.

## Decision
kitchen-service consumes both `order.created` (lines, stations, table label) and
`payment.completed`. It stores what each tells it and creates the tickets once it
has both, in whichever order they arrive. `payment.completed` carries payment
facts only.

The two topics can be processed at the same moment, and two transactions would
each store their half without seeing the other's: no ticket, and no redelivery.
So both consumers first upsert one kitchen row per restaurant and order
(`INSERT ... ON CONFLICT ... DO UPDATE`), which locks it. The second transaction
waits, sees both halves and creates the tickets. Tickets are unique per order and
station.

## Alternatives considered
- payment-service copies the lines into `payment.completed`: one trigger for the
  kitchen, but payment-service would store and forward data it does not own, and
  every change to order lines would change two contracts.
- The kitchen asks order-service for the lines: couples availability, and needs
  an ADR for a second synchronous call.

## Consequences
- The two events are on different topics, so either may arrive first. A payment
  without its order must be stored, not dropped or dead-lettered.
- Concurrent delivery needs its own test.
- A half that never arrives (dead-lettered or skipped) leaves a paid order
  waiting: alert on payments unmatched after a few minutes, then replay or refund.
- Both consumers must start from the earliest offset.
- The kitchen keeps data for orders that are never paid; it needs a clean-up.
- `order.cancelled` must also be handled before or after the other two.
