# Phase 0 review: open items for later phases

Reviewed on 2026-11-27 by the event-flow reviewer, after T01–T05. There are no
events yet, so these are design gaps to close in the task named. The plan of each
task must say how it handles its items.

## Needs the owner's decision
These change a documented design or involve money.

**Decided on 2026-11-27:**
- Items 1 to 4: an order does not proceed until it is paid in full (ADR 0010,
  which lists the proposed ways to meet that rule).
- Item 5: option A. Kafka is left out of readiness for outbox producers; the
  rule is amended.

| # | Gap | Recommendation | Tasks |
|---|---|---|---|
| 1 | `docs/flows/split-the-bill.md` marks the order PAID by re-reading shares in one transaction, but orders and shares live in different services. With a version on each share only, two final shares paid together can both see the other as pending: money taken, order never paid. | payment-service locks one row per order before summing the shares, and writes `payment.completed` to its outbox in that transaction. order-service marks PAID on consuming it. Rewrite the flow document. | T14, T17 |
| 2 | Some shares succeed, then another expires or the order is cancelled. Only `order.rejected` triggers refunds, so money is kept without an order. No task produces or consumes `order.cancelled`. | payment-service consumes `order.cancelled`, cancels open PaymentIntents and refunds succeeded shares. Define the partial-payment timeout and assign the work. | T14, T19 |
| 3 | A Stripe success can arrive after the share expired; `EXPIRED` is final, so the charge would not be recorded. | Cancel the intent at Stripe before expiring locally; a late success triggers a refund. | T13, T14 |
| 4 | `payment.failed` does not say whether one share or the whole order failed. | Emit it only for a terminal order-level failure, or give it an explicit scope. | T13, T14, T17 |
| 5 | `.claude/rules/resilience-observability.md` makes readiness fail when Kafka is down, which would stop ordering although the outbox can buffer. | Leave Kafka out of readiness for outbox producers and alert on outbox lag; amend the rule. | T10, T21 |

## To handle inside the named task
| # | Gap | What to do | Tasks |
|---|---|---|---|
| 6 | Order of events across topics is not guaranteed (the catalogue claimed it was; corrected). | Each consumer defines what premature and superseded events do; the kitchen records a cancellation even before it has a ticket. | T06, T10, T15, T17, T19 |
| 7 | No event payloads are specified. The kitchen needs lines and stations but consumes only `payment.completed`. | Specify payloads and wire format first: money in minor units with currency, order lines with station, no class-name type headers, unknown fields tolerated. Decide how the kitchen gets the lines. | T10, T11, T14, T15 |
| 8 | Kafka client settings: the default `auto.offset.reset=latest` skips earlier events, and the default address differs from Compose (`19092`). | Put bootstrap address, offset reset, ack mode, `acks`, idempotence and timeouts in each service's own `application.yml`. | T10, T11 |
| 9 | Before T18, Spring Kafka's default handler retries without delay and then skips the record. | Add backoff and a dead-letter handler with the first consumer. | T11–T18 |
| 10 | Retry and dead-letter topic names are not scoped by consumer, and "3 retry topics" and "3 attempts" disagree. | Suffix names with the consumer group; state one attempt count. | T18 |
| 11 | Topics are auto-created with default settings. | Declare topics with partitions and retention, then switch auto-creation off in Compose and the test broker. | T10 |
| 12 | The shared test broker lets listener groups interfere. | Random group per run in `test-support`, wait for assignment, assert by ID. | T11, T18 |
| 13 | A "Kafka down" test must not stop the shared broker. | Use a dedicated broker or a proxy. | T10, T21 |
| 14 | The relay is under-specified: ordering with `SKIP LOCKED`, marking sent only after the broker acknowledges, send timeout, cleanup of sent rows only. | Add to ADR 0002 and test. | T10 |
| 15 | The HTTP correlation ID (per request) and the event `correlationId` (the order ID) share a name. | Keep both under distinct names; store the correlation ID and `traceparent` in the outbox row. | T10, T24 |
| 16 | Kafka on ECS without persistent storage loses topics and offsets. | Require persistent storage or a documented replay, in an ADR. | T27 |

## Security audit
No critical or high findings. Fixed in T05: loopback binding for applications and
test containers, no exception messages in gateway logs, the `//` crash, patched
library versions, the `Connection` header strip, quiet handling of
connections aborted before the response starts, and a POST-only webhook route.

| Open item | Tasks |
|---|---|
| The config server and registry have no authentication. Served settings override each service's own, so whoever controls the config server can replace the token signing key or switch the staff stand-in on. Required before any deployment. | T23 |
| Services must not trust `X-Restaurant-Id`, `X-User-Id`, `X-HTTP-Method-Override` or `X-Real-IP` from callers; the rate limiter must not key on `X-Real-IP`. | T07, T22, T23 |
| Spring's own error line can log a query string. Never put tokens in a query (SSE); add a masking log filter. | T16, T17, T24 |
| Netty logs fragments of undecodable requests, including control characters. | T24 |
| Avoid SSE view fragments: published Spring 6.2 advisories need them, and there is no open-source fix. | T16, T17 |
| Containers must set `SERVER_ADDRESS=0.0.0.0` and `EUREKA_INSTANCE_HOSTNAME`. | T25, T27 |
| The dependency scan must fail on new advisories; remove version overrides in `pom.xml` as the BOMs catch up. | T26 |
| `infra/*.tfvars` in `.gitignore` does not cover module subfolders. | T27 |
