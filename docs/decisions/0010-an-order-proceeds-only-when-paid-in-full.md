# 0010. An order proceeds only when paid in full

- Status: accepted (the rule); the consequences marked "proposed" await T13/T14
- Date: 2026-11-27

## Context
A bill can be split into shares paid from several phones at different times. The
phase 0 review found ways for this to go wrong: two final shares paid together
could leave a fully paid order unrecognised, and a partly paid order could be
cancelled or expire with no way to return the money.

## Decision
Decided by the owner: **an order does not proceed until it is paid in full.**
Nothing reaches the kitchen while the succeeded shares are less than the order
total.

## Proposed, to meet that rule (confirm in T13 and T14)
- payment-service alone decides that an order is paid: it locks one row per order,
  sums the succeeded shares, and writes `payment.completed` to its outbox in the
  same transaction. order-service marks the order paid only on that event.
- If a partly paid order is cancelled or its payment window expires, every
  succeeded share is refunded.
- Before a share is expired its Stripe PaymentIntent is cancelled. A success that
  arrives anyway is refunded.
- `payment.failed` means the whole order failed, never a single share.

## Alternatives considered
- Prepare the order once a first share is paid: faster service, but the restaurant
  carries the unpaid remainder. Rejected by the owner.

## Consequences
- A table waits for its slowest payer.
- `docs/flows/split-the-bill.md` needs rewriting with T14: it describes one
  transaction across data that two services own.
- payment-service must consume `order.cancelled`, and some task must produce it.
