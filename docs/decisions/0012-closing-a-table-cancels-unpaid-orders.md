# 0012. Closing a table cancels its unpaid orders

- Status: accepted (the rule); the points marked "proposed" await T31 and T14
- Date: 2026-11-28
- Amends: 0008

## Context
Staff open and close table sessions (ADR 0008). Closing only records the time, so
an unpaid order stays `AWAITING_PAYMENT`. payment-service owns payments, has its
own database and is told nothing about sessions, while a customer's session token
lasts up to 4 hours. Once customers can pay (T14), someone who has left could be
charged for an order of a closed table, and a partly paid bill would keep money
for an order that never reaches the kitchen (ADR 0010).

## Decision
Decided by the owner: **closing a table cancels its unpaid orders.**

- order-service cancels every `AWAITING_PAYMENT` order of the session and writes
  one `order.cancelled` per order to its outbox, in the transaction that closes
  the session.
- payment-service consumes `order.cancelled`: the order can no longer be paid,
  and money already taken for it is returned.

## Proposed, to meet that rule (confirm in T31 and T14)
- Closing and ordering lock the same session row, so that no order is created
  while the table is being closed and then survives it.
- payment-service cancels the open Stripe PaymentIntents and refunds the
  succeeded shares. A success that arrives later is refunded (ADR 0010).
- `order.cancelled` may arrive before `order.created`: payment-service remembers
  it and opens nothing payable.
- A payment may complete just before the cancellation reaches payment-service. It
  decides under its lock on the order and refunds; order-service does not silently
  drop the `payment.completed` of a cancelled order.
- kitchen-service records a cancellation even when it has no ticket yet.
- Asking staff to confirm is the job of the staff screen. There is no front end
  yet.

## Alternatives considered
- Publish only "table session closed" and let payment-service refuse payments:
  less to build, but unpaid orders stay open for ever and paid shares need the
  same refunds.
- Refuse to close a table with unpaid orders until staff cancel each one: nothing
  is cancelled by accident, at the price of one more staff action and endpoint.
  The owner preferred a single action.
- payment-service asks order-service whether the session is open: a synchronous
  call that stops payments whenever order-service is down.

## Consequences
- No unpaid order outlives its sitting.
- Closing the wrong table cancels its orders for good: customers order again, and
  paid shares are refunded.
- For a few seconds, an order that was just paid in full can still be cancelled.
  The money is returned, but the kitchen may already have started.
- `order.cancelled` gets a producer (T31) and must be consumed by payment-service
  (T14) and kitchen-service (T15).
- No new infrastructure cost.
