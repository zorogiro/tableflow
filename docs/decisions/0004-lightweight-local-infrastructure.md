# 0004. Lightweight local infrastructure

- Status: proposed
- Date: 2026-11-27

## Context
The whole system must run on one development machine with 8 GB of RAM, next to an
IDE and up to seven JVMs. The production design (one database per service, Kafka,
Stripe, Keycloak) is too heavy, or needs real credentials, to copy exactly.

## Decision
For local development and only there:

- One PostgreSQL container holding one database per service. Each database has its
  own login role that owns it, and `CONNECT` is revoked from everyone else.
- Redpanda in `dev-container` mode, one node, 512 MB, in place of Kafka. Services
  use only the Kafka protocol.
- `stripe-mock` in place of Stripe.
- Keycloak only under the Compose profile `auth`.
- Memory limits on every container, ports bound to `127.0.0.1`, passwords taken
  from environment variables with no defaults.

## Alternatives considered
- One Postgres container per service: closest to production, but three servers
  cost memory for no behaviour the code can observe.
- Apache Kafka in KRaft mode: the real broker, but its JVM needs noticeably more
  memory than the limit available here.
- Stripe test mode over the internet: realistic, but needs an account and network
  access, and makes tests non-deterministic.
- Default passwords in `docker-compose.yml`: easier first start, but breaks the
  project rule that no secrets live in configuration.

## Consequences
- Measured on a freshly started stack: Postgres about 100 MB, Redpanda about
  105 MB, stripe-mock about 45 MB, Keycloak about 500 MB. Usage grows with load.
- Database isolation holds locally, but the services share one server's failures,
  connection limit and I/O. A noisy-neighbour problem would look different in
  production.
- Redpanda is compatible with the Kafka protocol but is not Kafka: broker
  behaviour under failure, tooling and defaults differ. A single node also hides
  replication, `min.insync.replicas` and leader elections.
- `stripe-mock` is stateless: it validates requests and returns fixed responses.
  It sends no webhooks and cannot simulate declines or idempotency replays. Tests
  must cover those with their own signed payloads and fault injection.
- `dev-container` mode turns automatic topic creation on, which can hide a
  missing retry or dead-letter topic or a wrong partition count. Since T10 the
  health check turns it off, and each producer declares its topics.
- `dev-container` mode also relaxes disk flushing, so a broker crash can lose
  acknowledged messages. Failure scenarios that depend on broker durability
  cannot be proven on this setup.
- Keycloak keeps no data between container recreations; its realm must come from
  an imported file.
- A developer must create a `.env` file before the first start.
- `.claude/rules/infra.md` still asks for one Postgres per service in Compose; it
  should be aligned with this decision when it is accepted.
