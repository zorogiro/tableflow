# Phase 1 review: open items for later tasks

Reviewed on 2026-11-27 after T06-T10 (event flow and security). Fixed in T10: an
unsendable event stopping the whole outbox, an anonymous form request exhausting
memory, and three libraries with advisories.

## Design gaps
| # | Gap | Tasks |
|---|---|---|
| 1 | A fully paid order can be cancelled with no refund: order-service may cancel while payment-service has already completed the payment. payment-service must arbitrate under its per-order lock and refund on a late cancellation; order-service must never silently drop `payment.completed` for a cancelled order. | T14, T17, T19 |
| 2 | `order.accepted`, `order.ready`, `order.rejected` and `refund.completed` can arrive early or out of order, which the strict state machine rejects. Define for each event and state: apply, jump forward, ignore or defer. Also: the refund that follows a cancellation or expiry (ADR 0010) reaches an order already `CANCELLED`, where `completeRefund` is rejected even in perfect order: make it a no-op there, or do not emit it. | T17, T14, T19 |
| 3 | `order.cancelled` can reach payment-service before `order.created`: store it, so that no payable payment is opened later. T31 produces it (ADR 0012). Deferred by T11: it needs its own table, as a payment requires a total. | T14 |

## What T11 must do
- Declare retry and dead-letter topics, named per consumer, in
  `infrastructure.retry`, with at least as many partitions as the source.
- Declare `order.created` in its tests; do not rely on order-service having done so.
- `auto.offset.reset=earliest`; acknowledge after commit.
- Read the envelope as a tree and dispatch on type and version; mapping failures
  and unknown versions are not retried; unknown fields are ignored; refuse
  fractional values for integers; check that key, `correlationId` and
  `payload.orderId` agree.
- Store the processed event ID with the side effects; keep it longer than the
  7-day topic retention; make the payment unique per restaurant and order.
- Never use the `requestId` header for anything but logs.
- Sent outbox rows are removed after 7 days: nothing can replay older events.

## From the T11 reviews
| Item | Tasks |
|---|---|
| A database outage longer than the retries dead-letters every event that arrives. Hold the partition for infrastructure errors, or pause the listeners; add the scenario to the failure suite. Must be settled before customers can pay. | T18, T21 |
| One consumer group serves the main and retry listeners, so each rebalance stops all of them. Choose the cooperative assignor or separate groups before deployment. | T18 |
| Dead letters raise no alert; a retried failure logs no cause until the last one; error lines lack the order ID. | T18, T24 |
| order-service and `common-messaging` both declare a silent producer listener under the same bean name: keep one when the relay moves, or the default one logs whole events. | T13 |
| Each consumer needs a business unique key besides processed events, which expire. | T13, T15, T17 |

## Other
| Item | Tasks |
|---|---|
| Export the outbox lag metrics and alert on them. | T24 |
| Kafka needs TLS, authentication and per-service topic permissions outside a developer machine: anyone who can write to it could forge events. | T27 |
| config-server and discovery-server still read form bodies. | T23 |
