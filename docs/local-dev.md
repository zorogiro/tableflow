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

## Running the applications
Build once with `./mvnw clean verify`, then start in this order, each in its own
terminal: `config-server`, `discovery-server`, then the gateway and services, for
example `java -jar order-service/target/order-service-0.1.0-SNAPSHOT.jar`.

| Variable | Default | Purpose |
|---|---|---|
| `CONFIG_SERVER_URL` | `http://localhost:8888` | where clients fetch configuration |
| `CONFIG_FAIL_FAST` | `false` | `true`: refuse to start without the config server |
| `CONFIG_CONNECT_TIMEOUT_MS`, `CONFIG_READ_TIMEOUT_MS` | `2000`, `5000` | config client timeouts |
| `EUREKA_CONNECT_TIMEOUT_MS`, `EUREKA_READ_TIMEOUT_MS` | `2000`, `5000` | registry client timeouts |
| `EUREKA_URL` | `http://localhost:8761/eureka/` | registry address |
| `CONFIG_SEARCH_LOCATIONS` | the packaged `config/repo/` folder | config server only. To edit without rebuilding give both entries: `file:<repo>/config/repo/shared/,file:<repo>/config/repo/{application}/` |
| `LOG_LEVEL`, `APP_LOG_LEVEL` | `INFO` | log levels, applied through the config server |
| `EUREKA_FETCH_SECONDS`, `EUREKA_RENEWAL_SECONDS`, `EUREKA_EXPIRATION_SECONDS`, `EUREKA_PREFER_IP` | `5`, `10`, `30`, `false` | registry client tuning, applied through the config server |
| `SERVER_ADDRESS` | `127.0.0.1` | interface each application listens on; containers use `0.0.0.0` |
| `EUREKA_INSTANCE_HOSTNAME` | `localhost` | name registered for others to reach the application |

Shared settings are in `config/repo/shared/application.yml`, per-service settings
in `config/repo/<service>/application.yml`; the latter win. They are copied into
the config server jar at build time. Never put secrets there. A single service
also starts without the two platform servers, using its own defaults.

Keep those files two levels below `config/`: Spring Boot loads
`./config/application.yml` and `./config/*/application.yml` from the working
directory by itself, which would bypass the config server.

## Calling the API
Everything public goes through the gateway on port 8080. Every response carries
`X-Correlation-Id`. Nothing outside these routes is forwarded:

| Path | Service |
|---|---|
| `/api/v1/menu/**`, `/api/v1/orders/**`, `/api/v1/table-sessions/**`, `/api/v1/tables/**` | order-service |
| `/api/v1/payments/**`, `POST /api/v1/webhooks/stripe` | payment-service |
| `/api/v1/kitchen/**` | kitchen-service |

| Variable | Default | Purpose |
|---|---|---|
| `ORDER_SERVICE_URI`, `PAYMENT_SERVICE_URI`, `KITCHEN_SERVICE_URI` | `lb://<service>` | route targets; plain URLs work without Eureka |
| `GATEWAY_CONNECT_TIMEOUT_MS` | `2000` | time to connect to a service |
| `GATEWAY_RESPONSE_TIMEOUT` | `10s` | time to wait for its response headers |
| `GATEWAY_READ_IDLE_TIMEOUT` | `30s` | longest silence while reading the response |
| `GATEWAY_MAX_REQUEST_SIZE` | `256KB` | largest request body accepted |

## order-service database
Start the infrastructure first. Compose reads `.env`, but Java applications do
not: set `ORDERS_DB_PASSWORD` in the terminal that starts order-service, to the
same value. Flyway creates the schema at startup.

| Variable | Default | Purpose |
|---|---|---|
| `ORDERS_DB_URL` | `jdbc:postgresql://localhost:5432/orders` | database address |
| `ORDERS_DB_USER` | `orders` | database role |
| `ORDERS_DB_PASSWORD` | none | its password |
| `ORDERS_DB_POOL_SIZE` | `10` | connection pool size |
| `ORDERS_DB_CONNECTION_TIMEOUT_MS` | `2000` | wait for a pooled connection |
| `ORDERS_DB_SOCKET_TIMEOUT_SECONDS` | `30` | longest wait for a database answer |
| `ORDERS_DB_STATEMENT_TIMEOUT_MS`, `ORDERS_DB_LOCK_TIMEOUT_MS`, `ORDERS_DB_IDLE_TX_TIMEOUT_MS` | `5000`, `2000`, `10000` | server-side limits (not applied to migrations) |

## Table tokens and staff stand-in
order-service refuses to start without a signing key. Generate one with
`openssl rand -base64 48` and keep it out of the repository.

| Variable | Default | Purpose |
|---|---|---|
| `TABLE_TOKEN_KEY_ID`, `TABLE_TOKEN_KEY` | none | current signing key: a name and at least 32 characters |
| `TABLE_TOKEN_PREVIOUS_KEY_ID`, `TABLE_TOKEN_PREVIOUS_KEY` | none | the former key, during a rotation |
| `TABLE_TOKEN_LIFETIME` | `4h` | validity of a session token |
| `STAFF_STUB_KEY`, `STAFF_STUB_RESTAURANT_ID` | none | staff stand-in until T22 |

Planned rotation: move the current key to `PREVIOUS`, set a new current key, restart, and
reprint the table codes before removing the previous key (ADR 0008).

If a key has leaked, do **not** keep it as `PREVIOUS`: set only a new current key
and reprint every code. Tokens signed with the leaked key then stop working.

Until Keycloak arrives (T22), staff endpoints accept the header `X-Staff-Key`
with the value of `STAFF_STUB_KEY` (at least 32 characters) and act for the
restaurant `STAFF_STUB_RESTAURANT_ID`. The service refuses to start with the
stand-in while listening on anything but loopback.
No endpoint creates restaurants or tables yet: insert them with SQL.

## Kafka and the outbox
Topics are not created automatically; each producer declares its own.

| Variable | Default | Purpose |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:19092` | broker address |
| `OUTBOX_RELAY_ENABLED` | `true` | publish the outbox |
| `OUTBOX_POLL_INTERVAL`, `OUTBOX_BATCH_SIZE` | `200ms`, `100` | relay pace |
| `OUTBOX_SEND_TIMEOUT` | `8s` | time budget of a pass, 100 ms to 30 s; above `max.block.ms` plus `delivery.timeout.ms` |
| `OUTBOX_RETENTION`, `OUTBOX_CLEANUP_INTERVAL` | `7d`, `1h` | removal of published rows and idempotency records |
| `KAFKA_TOPIC_PARTITIONS`, `KAFKA_TOPIC_REPLICAS`, `KAFKA_TOPIC_RETENTION` | `3`, `1`, `7d` | declared topics |

The broker's health check switches automatic creation off, including on an
existing volume. order-service looks for missing topics every
`OUTBOX_TOPIC_CHECK_INTERVAL` (`30s`), so it may start before Kafka.

## payment-service
It needs its database (the same way as order-service: set `PAYMENTS_DB_PASSWORD`
in its terminal), a Stripe test-mode key and Kafka. It may start before
order-service has created `order.created`.

stripe-mock accepts any test-mode key: for local work set `STRIPE_API_KEY` to
`sk_test_123`. The start stops on a live key, and on any address other than
`https://api.stripe.com` or the local mock over HTTP.

| Variable | Default | Purpose |
|---|---|---|
| `STRIPE_API_KEY` | none | test-mode secret key |
| `STRIPE_API_BASE` | `http://localhost:12111` | Stripe or the mock |
| `STRIPE_CONNECT_TIMEOUT`, `STRIPE_READ_TIMEOUT` | `2s`, `10s` | limits of one call |
| `STRIPE_RETRY_ATTEMPTS`, `STRIPE_RETRY_INITIAL_DELAY` | `3`, `200ms` | repeats after a failed connection |
| `STRIPE_BREAKER_WINDOW`, `STRIPE_BREAKER_MINIMUM_CALLS`, `STRIPE_BREAKER_FAILURE_RATE`, `STRIPE_BREAKER_OPEN_FOR` | `20`, `10`, `50`, `30s` | when calls stop, and for how long |
| `STRIPE_BREAKER_SLOW_AFTER`, `STRIPE_BREAKER_SLOW_RATE` | `5s`, `80` | slow calls stop them too |

Do not set the log level of `sun.net.www.protocol.http.HttpURLConnection`: at
debug it prints the key.

Database, consumer and topic settings:

| Variable | Default | Purpose |
|---|---|---|
| `PAYMENTS_DB_URL`, `PAYMENTS_DB_USER` | `jdbc:postgresql://localhost:5432/payments`, `payments` | database; the other `PAYMENTS_DB_*` settings mirror order-service's |
| `KAFKA_CONSUMER_ATTEMPTS` | `4` | deliveries of a failing record before it is dead-lettered |
| `KAFKA_RETRY_INITIAL_DELAY`, `KAFKA_RETRY_MULTIPLIER`, `KAFKA_RETRY_MAX_DELAY` | `2s`, `5`, `60s` | growth of the wait between them |
| `KAFKA_TOPIC_PARTITIONS`, `KAFKA_TOPIC_REPLICAS` | `3`, `1` | retry and dead-letter topics; at least the partitions of the source |
| `TOPIC_CHECK_INTERVAL` | `30s` | look for missing retry topics |
| `PROCESSED_EVENT_RETENTION`, `PROCESSED_EVENT_CLEANUP_INTERVAL` | `30d`, `1h` | memory of consumed events; above 21 days, and raise it with the topics' retention |

A database outage longer than the retries (about a minute) dead-letters the events
that arrive during it. Dead letters can be read, and once the cause is gone sent
again; only the key and value are copied, so the attempts start afresh:

```sh
docker compose exec redpanda rpk topic consume order.created.payment-service.dlt \
  --offset start --num 10

# one record, by its partition and offset
docker compose exec redpanda sh -c "rpk topic consume \
  order.created.payment-service.dlt --partitions 0 --offset 0 --num 1 -f '%k\t%v\n' \
  | rpk topic produce order.created -f '%k\t%v\n'"
```
