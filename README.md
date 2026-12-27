# 🍅 Tomato Live

A real-time food delivery and rider dispatch platform designed to handle
high-frequency location updates, concurrent order assignments, live delivery
tracking, and AI-powered customer support.

## Overview

Tomato Live is designed for a food delivery platform processing 50,000
orders per day within a single city.

The system aims to assign the nearest available rider when an order is
ready, prevent duplicate assignments, enforce rider capacity limits,
and provide customers with real-time delivery updates.

## Engineering Goals

- Prevent duplicate rider assignments under concurrent requests.
- Enforce rider capacity at the database level.
- Process order dispatch asynchronously through a message queue.
- Support high-frequency rider location updates.
- Provide real-time tracking with dynamic ETA calculations.
- Ensure idempotent order creation and payment processing.
- Generate AI-assisted responses grounded in actual order data.

## Technology Stack

| Layer | Technology |
|---|---|
| Language | Java 21 |
| Backend | Spring Boot |
| Security | Spring Security, JWT |
| Database | PostgreSQL 16 |
| Geospatial Storage | Redis GEO |
| Message Broker | RabbitMQ |
| Real-time Communication | Server-Sent Events (SSE) |
| AI Integration | Groq API, GPT-OSS 20B, Function Calling |
| Frontend | React, TypeScript, Tailwind CSS |
| Build Tool | Maven |
| Database Migrations | Flyway |
| Containerization | Docker, Docker Compose |
| Testing | JUnit 5, Mockito, Testcontainers |
| API Documentation | OpenAPI, Swagger UI |
| CI/CD | GitHub Actions |

## System Architecture

Tomato Live follows a modular, event-driven architecture with an
asynchronous dispatch worker.

```mermaid
flowchart TD
    Customer[Customer]
    Restaurant[Restaurant]
    Rider[Rider]
    Admin[Admin]

    Customer --> UI
    Restaurant --> UI
    Rider --> UI
    Admin --> UI

    UI[React Frontend] --> API[Spring Boot API]

    API --> Auth[Authentication]
    API --> Orders[Order Management]
    API --> Payments[Payment Processing]
    API --> Riders[Rider Management]
    API --> Tracking[Live Tracking]
    API --> AI[AI Support]

    Auth --> DB[(PostgreSQL)]
    Orders --> DB
    Payments --> DB
    Riders --> DB

    Riders --> Redis[(Redis GEO)]
    Orders --> Outbox[Transactional Outbox]
    Outbox --> Queue[RabbitMQ]

    Queue --> Worker[Dispatch Worker]
    Worker --> Redis
    Worker --> DB

    Redis --> Tracking
    Tracking -->|SSE| UI

    AI --> Orders
    AI --> Tracking
```

### Architectural Decisions

- **PostgreSQL** provides transactional consistency for orders,
  payments, rider capacity, and assignments.
- **Redis GEO** supports efficient nearest-rider searches and
  high-frequency location updates.
- **RabbitMQ** decouples order processing from rider dispatch.
- **Transactional Outbox** supports reliable event publication.
- **Server-Sent Events** deliver live status and location updates.
- **Database locking and constraints** protect against concurrent
  assignment conflicts.

## Order Lifecycle

```mermaid
stateDiagram-v2
    [*] --> PLACED
    PLACED --> ACCEPTED: Payment confirmed and restaurant accepts
    ACCEPTED --> READY: Food prepared
    READY --> PICKED_UP: Assigned rider collects order
    PICKED_UP --> DELIVERED: Delivery completed

    PLACED --> CANCELLED
    ACCEPTED --> CANCELLED
    READY --> CANCELLED: Admin intervention

    DELIVERED --> [*]
    CANCELLED --> [*]
```

## Development Roadmap

### Phase 1 — Project Foundation

- [x] Initialize GitHub repository
- [x] Set up Java development environment
- [x] Configure Docker Desktop
- [x] Configure PostgreSQL, Redis and RabbitMQ
- [x] Initialize Spring Boot application
- [x] Configure database migrations
- [x] Configure API documentation

### Phase 2 — Authentication and Authorization

- [x] JWT authentication
- [x] Role-based access control
- [x] Customer, restaurant, rider and admin roles
- [x] Request validation
- [x] Global exception handling
- [x] Evaluation actor generation

### Phase 3 — Order Management

- [x] Order creation
- [x] Idempotency key support
- [x] Order state machine
- [x] Order cancellation
- [x] Order history

### Phase 4 — Payment Processing

- [x] Payment webhook integration
- [x] HMAC-SHA256 signature verification
- [x] Replay protection
- [x] Payment amount validation
- [x] Payment-gated restaurant acceptance

### Phase 5 — Rider Management

- [x] Rider location ingestion
- [x] Redis GEO integration
- [x] Nearest-rider search
- [x] Offline rider detection
- [x] Rider availability management

### Phase 6 — Dispatch Engine

- [x] Asynchronous order dispatch
- [x] RabbitMQ integration
- [x] Transactional outbox
- [x] Nearest available rider selection
- [x] Atomic capacity reservation
- [x] Rider offer generation
- [x] Offer acceptance
- [x] 30-second offer expiration
- [x] Automatic reassignment
- [x] Concurrent assignment protection
- [x] Capacity release after delivery
- [x] Cancellation cleanup
- [x] Dispatch integration tests

### Phase 7 — Real-Time Tracking

- [x] Server-Sent Events
- [x] Customer ownership validation
- [x] Live rider location updates
- [x] Dynamic ETA calculation
- [x] Order status notifications
- [x] SSE connection heartbeats
- [x] Reconnection support
- [x] Offline rider handling
- [x] Automatic stream cleanup
- [x] End-to-end tracking simulation

### Phase 8 — AI Support

- [x] AI-powered order assistance
- [x] Order data tool calling
- [x] Delay reason classification
- [x] Grounded response validation

### Phase 9 — Advanced Features

- [x] Multi-order batching
- [x] Surge-aware assignment
- [x] API rate limiting

### Phase 10 — Frontend

- [ ] Customer dashboard
- [ ] Restaurant dashboard
- [ ] Rider dashboard
- [ ] Admin dashboard
- [ ] Interactive delivery tracking map

### Phase 11 — Testing and Deployment

- [x] Unit tests
- [x] Integration tests
- [x] Dispatch race-condition tests
- [x] Rider and order simulator
- [x] Performance testing
- [x] Historical capacity verification
- [x] Benchmark reports
- [ ] CI/CD pipeline
- [ ] Production deployment

## Planned API Endpoints

| Method | Endpoint | Description |
|---|---|---|
| POST | `/api/auth/register` | Register a user |
| POST | `/api/auth/login` | Authenticate a user |
| POST | `/api/orders` | Create an order |
| GET | `/api/orders/{id}` | Retrieve order details |
| POST | `/api/orders/{id}/status` | Update order status |
| POST | `/api/riders/{id}/location` | Update rider location |
| GET | `/api/riders/{id}/offers` | Retrieve pending offers |
| POST | `/api/riders/{id}/offers/{offerId}/accept` | Accept a delivery offer |
| GET | `/api/orders/{id}/track` | Stream live tracking events |
| POST | `/api/payments/webhook` | Process payment events |
| POST | `/api/support/ask` | Request AI assistance |
| POST | `/api/eval/actors` | Generate evaluation actors |
| GET | `/docs` | Interactive API documentation |

## Design Targets

| Metric | Target |
|---|---|
| Daily order volume | 50,000 |
| Concurrent simulation | 100 riders |
| Simulation workload | 300 orders in 2 minutes |
| Rider location frequency | Every 5 seconds |
| Rider offline threshold | 60 seconds |
| Offer expiration | 30 seconds |
| Duplicate assignments | 0 |
| Rider capacity violations | 0 |

These are engineering targets. Benchmark results will be published
after performance testing.

## Prerequisites

- Java Development Kit 21
- Git
- Docker Desktop
- Docker Compose
- Node.js LTS
- VS Code or IntelliJ IDEA

## Getting Started

Clone the repository.

```bash
git clone https://github.com/avi2924/tomato-live.git
cd tomato-live
```

With Docker Desktop running, use JDK 21 and Node.js 22.9+ from the repository root.
Run each command in PowerShell and stop if it fails.

```powershell
node scripts/setup-local.mjs
docker compose up -d --wait
Set-Location backend
.\mvnw.cmd clean verify
.\mvnw.cmd spring-boot:run
```

Open [Swagger](http://localhost:8080/docs) and [health](http://localhost:8080/api/health).
The setup script creates an ignored root `.env` for local development. It generates
credentials for blank fields, enables evaluation actors for new installs and leaves
Groq optional. Keep existing volume passwords. See [local configuration](backend/README.md)
for the upgrade path and tests. Use synthetic data with evaluation enabled.

### Payment Webhook Testing

Local setup generates a mock `WEBHOOK_SECRET` shared by the backend and payment script.

Start the Spring Boot backend and run the mock payment provider
from the backend directory.

```bash
node --env-file=../.env test-payment.mjs
```

The simulator verifies signature validation, replay protection,
payment recording and restaurant acceptance.

See [Payment Documentation](backend/PAYMENTS.md) for details.

## Rider Location Management

Rider coordinates are stored in Redis using a geospatial index,
a last-seen sorted set and a latest-position hash.

Location updates use atomic Lua scripts. Riders become offline
after 60 seconds of inactivity and are excluded from nearby
rider searches.

Run the location verification script from the backend directory.

```bash
node test-riders.mjs
```

See [Rider Location Documentation](backend/RIDERS.md)
for implementation details.

## Dispatch Engine

Orders entering the READY state create a transactional outbox
entry. A background publisher forwards due order IDs to RabbitMQ.

Dispatch workers use Redis GEO to locate nearby online riders
and PostgreSQL row-level locking to reserve rider capacity.

### Dispatch Guarantees

- One active offer per order.
- One successful assignment per order.
- Pending offers reserve rider capacity.
- Offers expire after 30 seconds.
- Late acceptance is rejected using database time.
- Offline riders are excluded.
- Delivery and cancellation release capacity.
- Failed dispatch attempts are retried.

### Running the Dispatch Simulator

Start all infrastructure dependencies and the Spring Boot API.

From the backend directory, run:

```bash
node --env-file=../.env test-dispatch.mjs
```

The simulator verifies nearest-rider selection, concurrent
acceptance, capacity enforcement, timeout handling and reassignment.

See [Dispatch Documentation](backend/DISPATCH.md) for details.

## Real-Time Order Tracking

Tomato Live uses Server-Sent Events (SSE) to stream order status,
rider coordinates and dynamic delivery estimates to customers.

### Endpoint

```http
GET /api/orders/{id}/track
Authorization: Bearer <customer-token>
Accept: text/event-stream
```

### Supported Events

| Event | Description |
|---|---|
| snapshot | Current order state on connection |
| order_status | Order lifecycle updates |
| rider_location | Rider position, availability and ETA |

### ETA Calculation

Delivery estimates use the Haversine formula, a configurable
design assumption of 25 km/h average speed, a road-distance
multiplier and stage-specific operational buffers.

### Tracking Features

- Authenticated customer access
- Shared tracking snapshots
- Dynamic ETA recalculation
- Offline rider detection
- Connection heartbeats
- Automatic cleanup
- Reconnection with current state

### Testing

From the backend directory, run:

```bash
node --env-file=../.env test-tracking.mjs
```

See [Tracking Documentation](backend/TRACKING.md)
for additional details.

## Performance Benchmarks

Tomato Live has been tested with concurrent order creation,
signed payment webhooks, moving riders, asynchronous dispatch,
offer acceptance, pickup and delivery workflows.

### Measured Results

| Metric | Standard | Evaluation |
|---|---:|---:|
| Orders | 200 | 300 |
| Moving riders | 100 | 100 |
| Rider capacity | 2 | 2 |
| Successfully delivered | 200 | 300 |
| Duplicate assignments | 0 | 0 |
| Capacity violations | 0 | 0 |
| Failed requests | 0 | 0 |
| Assignment P50 | 1.477s | 1.261s |
| Assignment P95 | 2.892s | 2.778s |
| Assignment P99 | 3.290s | 4.412s |
| Total execution time | 35.783s | 95.469s |
| Success rate | 100% | 100% |

### Testing Methodology

- 100 independently moving riders.
- GPS updates scheduled every five seconds.
- Concurrent order creation.
- HMAC-signed payment confirmation.
- RabbitMQ-based asynchronous dispatch.
- Rider offer polling and acceptance.
- Accelerated pickup and delivery.
- Historical PostgreSQL capacity verification.
- Duplicate assignment detection.

The evaluation profile completed 300 deliveries within
the two-minute target.

Results were measured in a Cloud development environment using
paced arrivals, a shared restaurant pickup location and
accelerated delivery timings. Performance varies by environment.

### Running the Simulator

Start the backend and infrastructure, then execute from the
repository root.

```bash
node --env-file=.env simulator/run.mjs smoke
node --env-file=.env simulator/run.mjs standard
node --env-file=.env simulator/run.mjs evaluation
```

Compare generated reports:

```bash
node simulator/summary.mjs
```

### Reports

- [Benchmark Results](simulator/BENCHMARK.md)
- [Testing Methodology](simulator/README.md)
- [Raw Benchmark Reports](simulator/results/)
- [Database Correctness Audit](simulator/audit.sql)

## Project Status

🚧 Active Development

## Contributing

Please read [CONTRIBUTING.md](CONTRIBUTING.md) for development
guidelines, branching conventions, and contribution instructions.

## Redis distributed rate limiting (Step 12A)

Each application replica must use the same Redis database and configuration. Spring MVC
charges a request after Spring Security and before body validation. Invalid payloads and
idempotent retries consume quota. A rejected request never reaches the controller.

| Requests | Identity | Requests per 60 seconds | Environment override |
|---|---|---:|---|
| POST login and registration combined | Remote IP | 30 | TOMATO_LIMITS_AUTH |
| POST /api/orders | JWT subject | 600 | TOMATO_LIMITS_ORDERS |
| POST /api/riders/{id}/location | JWT subject | 120 | TOMATO_LIMITS_LOCATION |
| POST /api/support/ask | JWT subject | 15 | TOMATO_LIMITS_SUPPORT |
| Remaining authenticated API calls combined, including offer polling and opening SSE streams | JWT subject | 1800 | TOMATO_LIMITS_GENERAL |

Set TOMATO_LIMITS_SECONDS to change the window or TOMATO_LIMITS_ENABLED=false to
disable the interceptor. Use positive integers for quotas and duration. Health checks,
docs, payment webhooks, evaluation actor creation, preflight and individual SSE events
are exempt. Keep the evaluation flag off outside evaluation. Configure trusted proxy
handling at deployment if clients share a reverse proxy. The limiter uses the servlet
remote address and never parses client-supplied forwarding headers itself.

One Redis Lua script checks and increments a counter atomically. Its TTL starts with
the first request and retries never extend it. Fixed windows use one expiring key per
active identity and group, but allow bursts across a window boundary. A Redis data
access failure logs a warning and allows the request through, so protection can lapse
during outages. Endpoints that rely on Redis themselves still require it.

On HTTP 429 the body is `{"error":{"code":429,"message":"Too many requests"}}`.
Wait the number of seconds in Retry-After before retrying. Keep the same Idempotency-Key
when retrying an order. To test with the Compose services running, from backend run
`.\mvnw.cmd "-Dtest=RateLimitsTest" test` against a disposable development database.

AI usage log (Step 12A) — Codex assisted with the interceptor, Lua script, integration
tests and documentation.

## Author

[avi2924](https://github.com/avi2924)

## Two-order routing and surge dispatch

The RabbitMQ worker uses Redis GEO for the nearest online candidates within 5 km.
PostgreSQL owns reservation and acceptance state. The V6 Flyway migration records
the companion order, drop sequence and surge decision on each new offer.

* Two geocoded orders can share one pickup if both are READY at the same restaurant.
  The nearer delivery comes first. The drops must be within 1.5 km and the extra
  distance over the longer direct trip must fit both 600 m and 25% of that trip.
  Distances use the same great-circle calculation as ETA. Delivery order is advice.
  The status API does not block independent delivery or cancellation.
* A rider can have at most two concurrent reservations, bounded by actor capacity.
  Two orders lacking delivery coordinates retain independent capacity-based
  assignment. They never produce a route. Mixed known and unknown routes cannot pair.
* Demand counts paid READY orders at this restaurant without an assignment or
  current offer. Supply counts eligible idle riders within 1 km. When demand exceeds
  supply the maximum pickup distance preference for a compatible pair rises from
  100 m to 500 m. Within the same retry priority, lowest adjusted distance wins.
  This can favor a slightly farther shared pickup and preserve an idle rider.
  The search radius, timeout, capacity and compatibility checks stay fixed.
* Ranking is a snapshot. Under the rider lock the worker checks active reservations
  again and locks the companion READY row without waiting. The outbox retries skipped
  work. Each offer still expires after 30 seconds and is accepted separately.
* GET /api/riders/{id}/offers/route with that rider's bearer token returns a
  batches array. Each entry contains restaurant_id, first_order_id and second_order_id.
  Only accepted active pairs are visible. When either finishes or is cancelled
  the pair disappears. The existing offers endpoint and its shape are unchanged.
  ETA remains per order and does not model time spent at the other door.

From the repository root with the development stack and evaluation flag enabled,
run `node --env-file=.env simulator/run.mjs rush` and then
`node --env-file=.env simulator/run.mjs evaluation`. The rush profile sends eight
orders to one restaurant with four riders and requires at least one overlapping
accepted pair and one surge assignment. Both profiles audit assignments in SQL.
Use a disposable development database. The simulator retains its test orders.

AI usage log (12B–D) — Codex assisted with routing, surge ranking, migration,
race tests, benchmark instrumentation and documentation.

## Dispatch performance (Step 12E)

Flyway V7 adds a partial covering index on pending and accepted offers. The
worker groups nearby riders' active work and the current order's retry history.
It still takes the rider lock and recounts work before creating a reservation.
The offer deadline and outbox retry time come from the same INSERT statement.
See [query measurements and simulator results](simulator/DISPATCH-PERFORMANCE.md).

AI usage log — Codex assisted with query profiling, SQL changes, regression tests,
benchmark execution and documentation for this step.
