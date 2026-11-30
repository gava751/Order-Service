# Order Service (InnoBoard)

Spring Boot microservice managing orders, their line items and catalog items.

## Stack

- Java 25 (LTS)
- Spring Boot 4.1.1 (Web MVC, Data JPA, Validation, Actuator)
- Spring Security OAuth2 Resource Server (JWT, RS256 via auth-service JWKS)
- PostgreSQL
- Redis (caching of User Service responses)
- Kafka (consumer of payment events)
- Resilience4j circuit breaker on the User Service client
- Liquibase (schema migrations)
- Lombok, MapStruct

## Security

The service acts as an OAuth2 Resource Server. Incoming `Authorization: Bearer`
tokens are validated locally against the auth-service JWKS endpoint
(`GET /.well-known/jwks.json`), including signature, expiry and the
`type: access` claim check. The `role` claim is mapped to Spring Security
authorities (`ROLE_ADMIN`, `ROLE_USER`) and enforced with method-level security:

- the order owner (`user_id`) is always taken from the JWT `user_id` claim,
  never from the request body (no BOLA/IDOR);
- `USER` can create orders for themselves and read/update/delete only own
  `NEW` orders;
- `ADMIN` can read/update/delete any order and list orders of any user.

Outgoing calls to the User Service use the public API
(`GET /api/users/{id}`) with the caller's JWT forwarded by a
`ClientHttpRequestInterceptor` — there are no shared-static-token internal
endpoints on this path.

## Schema (Task: DB Schema)

Three tables, all created exclusively by Liquibase
(`src/main/resources/db/changelog`), so Hibernate runs with
`ddl-auto: validate`:

| Table         | Columns                                                                  |
|---------------|--------------------------------------------------------------------------|
| `items`       | `id`, `name`, `price`, audit columns                                     |
| `orders`      | `id`, `user_id`, `status`, `total_price`, `deleted`, audit columns       |
| `order_items` | `id`, `order_id` FK, `item_id` FK, `quantity`, audit columns             |

Every entity table carries `created_at` / `updated_at` (`timestamptz`),
filled by JPA Auditing via the shared `Auditable` base class.

Indexes (each tied to a known access scenario):

| Index                     | Table         | Purpose                                     |
|---------------------------|---------------|---------------------------------------------|
| `idx_orders_user_id`      | `orders`      | all orders of a user                        |
| `idx_orders_status`       | `orders`      | orders filtered by status                   |
| `idx_order_items_order_id`| `order_items` | line items of an order                      |
| `idx_order_items_item_id` | `order_items` | FK support for item update/delete           |

`orders.user_id` is a logical reference to user-service data and has no
database-level FK (cross-service boundary). FKs exist only inside this
service: `order_items → orders`, `order_items → items`.

Soft delete is enforced by Hibernate, not by hand-written filters:
`@SQLDelete("UPDATE orders SET deleted = true, updated_at = now() WHERE id = ?")`
plus `@SQLRestriction("deleted = false")`, so no read path can leak a
deleted order and every `repository.delete()` writes the audit column.

## Endpoints (`/api/orders`, all authenticated)

| Method | Path | Access | Purpose |
|--------|------|--------|---------|
| POST | `/api/orders` | any user | create order; the owner comes from the JWT, items are validated against the local catalog, `total_price` is computed server-side |
| GET | `/api/orders/{id}` | owner or ADMIN | single order with items and user info; 404 when missing, 403 when it belongs to someone else |
| GET | `/api/orders?startDate=&endDate=&status=&page=&size=` | USER: own orders only, ADMIN: all | paginated and filtered listing |
| GET | `/api/orders/user/{userId}` | ADMIN only | paginated orders of a user; 404 if the user does not exist, 503 if the User Service is unavailable |
| PUT | `/api/orders/{id}` | owner or ADMIN | replace items and recalculate total; USER only while the order is `NEW` (otherwise 409) |
| DELETE | `/api/orders/{id}` | owner or ADMIN | soft delete; USER only while the order is `NEW` (otherwise 409) |

## Transactions

HTTP calls to the User Service happen outside database transactions; all
writes (create / replace items / delete with their status checks) live in
small `@Transactional` methods of a dedicated `OrderWriter` bean. This keeps
pooled connections from being held during remote calls and gives create and
update the same transactional shape.

## Resilience and graceful degradation

- `UserClient` calls the User Service through a Resilience4j circuit breaker
  (connect/read timeouts 2s/5s, breaker config in `UserCircuitBreakerConfig`).
- Reads degrade gracefully: if the User Service is unavailable, orders are
  still returned with a placeholder user (`userInfoAvailable: false`) instead
  of 503. The only path that truly needs the user — the ADMIN listing of a
  user's orders — keeps failing (404/503).
- `404` from the User Service is translated into `UserNotFoundException` and
  is ignored by the breaker (a missing user is not a service failure).

## Caching (Redis)

`CachedUserClient` caches `GET /api/users/{id}` responses in Redis
(`@Cacheable("users")`), invoked through the Spring proxy. JSON
serialization with type whitelisting, TTL 10 minutes, Redis host/port from
`REDIS_HOST`/`REDIS_PORT`. Failures are never cached: an exception propagates
through the `@Cacheable` method, so nothing is stored; a later read retries
the User Service. The per-user loop in listings is therefore served mostly
from cache; stale entries expire by TTL.

## Kafka consumer

Order Service listens to the `payment-events` topic published by Payment
Service. A `PAYMENT_COMPLETED` event (explicit `type: PAYMENT_COMPLETED`, sent
after the payment reached a final state) with status `SUCCESS` moves a `NEW`
order to `PAID`; `FAILED` moves it to `CANCELLED`. Records with unknown type,
missing orders, already processed orders, unknown statuses or unparseable
payloads are skipped with a log entry.

## Configuration

All settings are provided via environment variables. Local values live in an
ignored `.env` (see `.env.example`):

| Variable                | Default (local)                                    | Description                                        |
|-------------------------|----------------------------------------------------|----------------------------------------------------|
| `DB_URL`                | `jdbc:postgresql://localhost:5434/order_service`   | JDBC URL (host port of the dev compose)            |
| `DB_USERNAME`           | — (no default, required)                           | DB user                                            |
| `DB_PASSWORD`           | — (no default, required)                           | DB password                                        |
| `SERVER_PORT`           | `8083`                                             | HTTP port                                          |
| `AUTH_SERVICE_URL`      | `http://localhost:8081`                            | auth-service base URL (JWKS)                       |
| `USER_SERVICE_URL`      | `http://localhost:8082`                            | User Service base URL (public API + forwarded JWT) |
| `USER_SERVICE_CONNECT_TIMEOUT` | `2s`                                        | User Service connect timeout                       |
| `USER_SERVICE_READ_TIMEOUT`    | `5s`                                        | User Service read timeout                          |
| `REDIS_HOST`            | `localhost`                                        | Redis host                                         |
| `REDIS_PORT`            | `6380`                                             | Redis port (host port of the dev compose)          |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:29092`                                | Kafka brokers for PAYMENT_COMPLETED consumer (EXTERNAL listener of the dev compose) |
| `PAYMENT_EVENTS_TOPIC`  | `payment-events`                                   | Topic consumed from Payment Service                |
| `POSTGRES_USER`         | — (no default, required)                           | Postgres user for docker compose                   |
| `POSTGRES_PASSWORD`     | — (no default, required)                           | Postgres password for docker compose               |
| `POSTGRES_DB`           | — (no default, required)                           | Postgres database for docker compose               |

Profiles: `local` (default; everything is configurable via env vars),
`docker` (in-container addresses come from compose/k8s environment).

## Running locally

Start the dev infrastructure — its host ports (Postgres 5434, Redis 6380,
Kafka EXTERNAL listener 29092) are published by this dev compose so a locally
run application can reach them:

```bash
docker compose up -d order-postgres order-redis order-kafka
```

Then set the required variables (they have no defaults — the app fails fast
without them) and run the app:

```bash
cp .env.example .env
set -a; source .env; set +a   # DB_USERNAME, DB_PASSWORD, ...
export JAVA_HOME=/path/to/jdk-25
./mvnw spring-boot:run
```

`DB_URL` points at the Postgres container (localhost:5434); `AUTH_SERVICE_URL`
and `USER_SERVICE_URL` point at locally running auth-service/user-service.

## Running with docker compose

```bash
cp .env.example .env
docker compose up -d --build
```

The application itself publishes no host port — externally the system is
reachable only through the api-gateway (in the `infra` repository). The
developer ports above (5434/6380/29092) exist only so the locally run app can
reach its own infrastructure; the master compose in `infra` publishes nothing
but the gateway.

## Tests

```bash
./mvnw verify
```

- Unit tests (`OrderServiceImplTest`) run without Docker.
- Integration tests use Testcontainers (PostgreSQL, Redis, Kafka) and
  WireMock for the User Service; they need a running Docker daemon.
- Coverage of scenarios: API flows with USER/ADMIN tokens, foreign-order
  access (403), status rules (409), soft delete, cache hit/miss and
  "failures are not cached" (verified via WireMock request counts), circuit
  breaker opening and fail-fast, graceful fallback with
  `userInfoAvailable: false`, Kafka event handling.

## CI

CI is repository-level (GitHub Actions workflow in the owner's pipeline
setup): build + tests + Sonar on every push/PR; artifacts are published only
from protected branches.
