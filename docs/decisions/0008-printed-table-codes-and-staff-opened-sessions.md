# 0008. Printed table codes, sessions opened by staff

- Status: accepted
- Date: 2026-11-27
- Amends: 0003

## Context
ADR 0003 says that scanning the QR code creates a table session, and also that a
photographed QR code stays usable only for the current session. With a code
printed on the table, both cannot hold: a scan that creates sessions works from a
photograph on any later day.

## Decision
Two kinds of signed token, both HMAC-SHA256 (JWS `HS256`) with a key ID, and
distinguishable by a `use` claim so that one cannot pass as the other.

| Token | Content | Lifetime | Obtained |
|---|---|---|---|
| Table code | `restaurantId`, `tableId` | none | printed on the table by staff |
| Session token | `restaurantId`, `tableId`, `sessionId`, `exp` | 4 hours | in exchange for a table code, only while a session is open |

- Staff open and close table sessions.
- The printed QR code carries the table code. Scanning exchanges it for a session
  token; without an open session the exchange is refused.
- Every customer request verifies signature and expiry, and reads the session to
  check that it is still open.

## Alternatives considered
- The first scan creates the session: no staff step, but a photographed code
  orders to that table from anywhere, at any time.
- A new QR code for each sitting, holding the session token: a photograph expires
  with the sitting, but codes cannot be printed once on the tables.

## Consequences
- Nobody can order to a table that staff have not opened, at the price of one
  staff action per sitting.
- A photographed table code works again whenever that table is open. Orders still
  have to be paid before they reach the kitchen.
- A sitting that staff forget to close stays joinable, including by an earlier
  guest who kept the code, who would then see that table's later orders. There is no
  automatic closing yet.
- Table codes do not expire. Revoking one means rotating the signing key and
  reprinting the codes signed with the old one; revoking a single table would
  need a per-table version.
- Checking the session costs one primary-key read per customer request. ADR 0003
  chose signed tokens to avoid a lookup; revocation on close requires it.
- Keys come from the environment (Secrets Manager in deployment): a current key
  that signs, and an optional previous one that still verifies.
