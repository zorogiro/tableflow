# Local development

## Requirements
- JDK 21 or newer, with `JAVA_HOME` pointing at it.
- Docker with Compose v2.

## Environment variables
Compose reads a `.env` file in the project root. Git ignores it. Choose your own
local values; Compose refuses to start while a required one is missing.

| Variable | Required | Default | Purpose |
|---|---|---|---|
| `POSTGRES_PASSWORD` | yes | — | Postgres superuser, used for administration only |
| `ORDERS_DB_PASSWORD` | yes | — | role `orders`, database `orders` |
| `PAYMENTS_DB_PASSWORD` | yes | — | role `payments`, database `payments` |
| `KITCHEN_DB_PASSWORD` | yes | — | role `kitchen`, database `kitchen` |
| `KEYCLOAK_ADMIN_PASSWORD` | with `--profile auth` | — | Keycloak bootstrap administrator |
| `KEYCLOAK_ADMIN_USERNAME` | no | `admin` | Keycloak bootstrap administrator |
| `POSTGRES_PORT` | no | `5432` | host port |
| `KAFKA_PORT` | no | `19092` | host port |
| `STRIPE_MOCK_PORT` | no | `12111` | host port |
| `KEYCLOAK_PORT` | no | `8180` | host port |

## Infrastructure
| Command | Effect |
|---|---|
| `docker compose up -d --wait` | Postgres, Redpanda, stripe-mock; returns when healthy |
| `docker compose --profile auth up -d --wait` | the same plus Keycloak |
| `docker compose --profile auth down` | stop and remove containers; keep Postgres and Redpanda data |
| `docker compose --profile auth down -v` | also delete all local data |

| From your machine | Address |
|---|---|
| Postgres | `localhost:5432` (databases `orders`, `payments`, `kitchen`) |
| Kafka API (Redpanda) | `localhost:19092` (`redpanda:9092` between containers) |
| Stripe mock | `http://localhost:12111` |
| Keycloak | `http://localhost:8180` |

Keycloak has no volume: its realms and users are lost when its container is
removed. Anything that must survive belongs in an imported realm file (T22).

The database script in `docker/postgres/init/` runs only when the Postgres volume
is empty. Changing a database password afterwards has no effect until you reset
the data with `down -v`. Do the same if that script failed part way, which leaves
Postgres reporting unhealthy.

## Application ports
| Application | Port |
|---|---|
| gateway | 8080 |
| order-service | 8081 |
| payment-service | 8082 |
| kitchen-service | 8083 |
| discovery-server | 8761 |
| config-server | 8888 |

Each application reads `SERVER_PORT`, so set it if a port is already taken.
