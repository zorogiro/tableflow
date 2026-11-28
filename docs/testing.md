# Testing

Rules: `.claude/rules/testing.md`. This page says how to apply them in this repo.

## Running tests
| Command | Runs |
|---|---|
| `./mvnw clean verify` | unit, architecture and integration tests, coverage and format gates |
| `./mvnw -pl <module> -am verify` | the same for one module and what it depends on |
| `./mvnw -pl <module> -am test -DskipITs` | unit and architecture tests only |

`*Test` classes run in surefire, `*IT` classes in failsafe. Integration tests need
Docker.

## Containers
`test-support` provides two configurations. Import what the test needs:

```java
@SpringBootTest
@Import({PostgresTestConfiguration.class, KafkaTestConfiguration.class})
class CreateOrderIT {}
```

`@ServiceConnection` points the datasource and Kafka clients at the containers, so
tests set no URLs. Postgres uses a database named after `spring.application.name`.
Image versions match `docker-compose.yml`; change both together.

### Containers are reused
They stay running after the build, which makes the next run start in about a
second. In return:

- **Never assume an empty database or topic.** Give each test its own data: a new
  `restaurantId`, new order IDs, a unique consumer group per run. Pick out your own
  records by ID. Never `deleteAll()` to get a clean slate.
- **All services share one Kafka broker**, because its configuration is identical
  for each. Topics such as `order.created` hold records from other services and
  earlier runs. Postgres is separate per service.
- **Leftover outbox rows** in a reused database can be published by a later run.
- **A changed, not yet committed migration** fails Flyway validation against the
  old schema. Remove the Postgres container and run again.
- **Old containers stay behind** after an image or setting changes. List this
  project's containers with `docker ps --filter label=com.tableflow.test=true` and
  remove them by name.
- **They keep test credentials**, so their ports are published on 127.0.0.1 only.

Only the Maven property turns reuse off:
`./mvnw verify -Dtestcontainers.reuse.enable=false`. It overrides the
`TESTCONTAINERS_REUSE_ENABLE` variable and `~/.testcontainers.properties`. Runs
started from an IDE may follow that file instead, depending on whether the IDE
applies the surefire settings. With reuse off, every distinct cached
Spring context starts its own containers, which costs memory.

## Consumers
Services switch the listeners off in tests; a consumer test switches them on and:

- takes a new consumer group per run and `auto-offset-reset=latest`, then waits
  for every running listener container to be assigned its partitions;
- declares the consumed topic itself, standing in for its producer;
- shortens the retry delays (`tableflow.messaging.retry.*`);
- finds its dead letters by value, as the topic holds those of earlier runs.

`OrderCreatedConsumerIT` in payment-service is the example. Every consumer covers a
duplicate delivery, an unreadable record that must not block its partition, a
retried failure, and the events that can arrive out of order for it.

## Outbox
The writer and relay are tested in `common-messaging` (failures, ordering,
competing relays, clean-up, a real broker) on a copy of the table,
`src/test/resources/outbox-event.sql`. Keep it in step with the services'
migrations. A service with an outbox tests on its own schema that an event is
published after the commit and not after a rollback (`OrderOutboxIT`).

## Architecture tests
Each service has an `ArchitectureTest` using `ArchitectureRules` from
`test-support`:

| Rule | Meaning |
|---|---|
| `layersDependInwards` | `api` → `application` → `domain`; nothing depends on `api` or `infrastructure` |
| `kafkaOnlyInInfrastructure` | nothing outside `infrastructure` depends on Kafka |
| `noKafkaSenders` | no class of a service sends to Kafka, `@SendTo` included; events go through the outbox, and `common-messaging` sends |
| `outboundClientsOnlyInInfrastructure` | only `infrastructure` uses Stripe, HTTP clients or Feign |
| `domainFreeOfWebTypes` | no HTTP or servlet types in `domain` |
| `everyClassInALayer` | every class is in a layer under the service package, except the application class in that package |

These check dependencies between classes. They cannot see reflection or a send
hidden behind a library that wraps Kafka. They do not scan `common-messaging`,
which has its own test that only its retry and outbox packages send, and keeps
the sending classes package-private.

A new rule needs a violating fixture in `test-support` proving that it fails.

## Test data builders
- One builder per aggregate, named `<Type>Builder`, in the test sources of the
  module that owns the type, in the same package.
- Static factory `a<Type>()` / `an<Type>()`; `with<Property>()` methods; `build()`.
  A type that a test never needs to vary can be a plain factory method.
- Parts that cannot be defaulted, such as the owning restaurant, are arguments of
  the factory. An aggregate needing content (an order) requires it to be added.
- Defaults produce a valid object. A test sets only what it is about.
- Identifiers default to random values, so tests do not collide in a reused
  database. Time comes from a fixed `Clock`.
- Builders go through the domain's constructors and transition methods, never
  reflection, so they cannot build states the application cannot reach.

```java
var order = anOrder().forRestaurant(restaurantId).withLine(anOrderLine().quantity(2)).build();
```

## Naming and style
`methodName_condition_expectedResult`, AssertJ only, Awaitility for anything
asynchronous, no `Thread.sleep`.

## "Unresolved compilation problem" in a test
An IDE compiler wrote into `target/` (the VS Code Java extension does this) and
Maven reused its class files. Run the build with `clean`.
