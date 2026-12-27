# Tomato Live architecture

[Run the API](README.md) · [Dispatch](#dispatch-and-concurrency) · [Rider locations](#rider-locations) · [Evidence](#what-the-tests-establish)

**PostgreSQL decides who owns an order. Redis tells the worker where riders are. RabbitMQ carries requests to try dispatch.** These responsibilities let a worker retry after a crash without relying on exactly-once message delivery.

| Walkthrough question | Short answer |
|---|---|
| Can two riders win the same order? | The worker locks the order before reserving an offer. Acceptance conditionally updates the unassigned order in one transaction. Two partial unique indexes enforce one live offer and one historical winner. |
| What if the rider taps Accept at 31 seconds? | PostgreSQL checks the deadline during the update. The original rider gets HTTP 409 even if the retry worker has yet to mark the offer expired. |
| How do location writes scale? | Each ping updates three Redis structures in one Lua call. At a five-second cadence, 100 riders generate about 20 writes per second at the API. PostgreSQL stores no per-ping history. |

## Deployment and ownership

The [contest deployment](vps/compose.yaml) runs five containers on one EC2 host in Mumbai. Caddy terminates HTTPS, redirects HTTP and proxies REST and Server-Sent Events (SSE). The API, publisher, workers and tracking gateway share one Java 21 Spring Boot process. They share a release and a failure domain.

```mermaid
flowchart TB
    Client[Customers, restaurants, riders and evaluators]
    Client -->|HTTPS| Edge
    subgraph Host["EC2 · Docker Compose"]
        Edge[Caddy] -->|REST and SSE| API
        subgraph JVM["Spring Boot"]
            API[HTTP controllers]
            Relay[Outbox publisher]
            Worker[Dispatch consumers]
            Feed[Tracking gateway]
            API --> Feed
        end
        API -->|Orders and payments| DB[(PostgreSQL 16)]
        API -->|Pings and quotas| Cache[(Redis 7)]
        Relay -->|Lease due rows| DB
        Relay -->|Order IDs| MQ[RabbitMQ 4]
        MQ --> Worker
        Worker -->|Find online riders| Cache
        Worker -->|Reserve offers| DB
        Feed --> DB
        Feed --> Cache
    end
    API -->|Question and tool definitions| Groq[Groq]
```

Only Caddy publishes application ports. The service stores, broker and JVM communicate through the Compose network. Named volumes retain database, Redis, broker and certificate state across container replacement. Restart policies help after a process exit. A host or disk failure can still take the entire service offline.

## Data model

Flyway owns the [schema and indexes](backend/src/main/resources/db/migration). The diagram shows selected fields. The three actor links on an order represent different roles. A restaurant is an actor with pickup coordinates. The order retains the submitted price and destination data in its request snapshot.

```mermaid
erDiagram
    actors ||--o{ orders : places
    actors ||--o{ orders : prepares
    actors o|--o{ orders : delivers
    actors ||--o{ order_history : changes
    actors ||--o{ rider_offers : receives
    orders ||--|{ order_history : records
    orders ||--o| payment_events : confirms
    orders ||--o| dispatch_outbox : schedules
    orders ||--o{ rider_offers : generates
    orders o|--o{ rider_offers : companion
    actors {
        uuid id PK
        text role
        text email UK
        int capacity
        float lat
        float lng
    }
    orders {
        uuid id PK
        uuid customer_id FK
        uuid restaurant_id FK
        uuid rider_id FK
        varchar idempotency_key
        jsonb request_body
        numeric total
        text status
        text payment_status
    }
    order_history {
        bigint seq PK
        uuid order_id FK
        uuid actor_id FK
        text status
        timestamptz changed_at
    }
    payment_events {
        varchar event_id PK
        uuid order_id FK, UK
        numeric amount
    }
    dispatch_outbox {
        uuid order_id PK, FK
        timestamptz due_at
    }
    rider_offers {
        uuid offer_id PK
        uuid order_id FK
        uuid rider_id FK
        uuid paired_order_id FK
        text status
        timestamptz expires_at
        timestamptz accepted_at
        boolean own_drop_first
        boolean surge
    }
```

- **Creation.** A unique constraint on `(customer_id, idempotency_key)` arbitrates concurrent inserts. The winner creates the order and initial history row. A retry compares the parsed request as JSONB and returns the existing order with HTTP 200. Reusing the key with a different body returns 409.
- **Payment.** The [webhook](backend/PAYMENTS.md) verifies HMAC-SHA256 over the timestamp, a period and the original body bytes, allowing 300 seconds of clock skew. The transaction locks the order, checks the exact amount and inserts a unique event before marking payment `PAID`. Uniqueness on both event ID and order ID prevents a second successful payment. A duplicate returns 409 without applying the effect twice.
- **Transitions.** The [state machine](backend/src/main/java/com/tomato/live/order/State.java) checks role, ownership through the controller, payment and current state under the order lock. Each successful transition appends history. A paid order stays `PLACED` until the restaurant accepts it.

```mermaid
stateDiagram-v2
    [*] --> PLACED
    PLACED --> ACCEPTED : Restaurant after payment
    ACCEPTED --> READY : Restaurant
    READY --> PICKED_UP : Assigned rider
    PICKED_UP --> DELIVERED : Assigned rider
    PLACED --> CANCELLED : Customer or admin
    ACCEPTED --> CANCELLED : Restaurant or admin
    READY --> CANCELLED : Admin
    DELIVERED --> [*]
    CANCELLED --> [*]
```

**Restaurant acceptance and rider acceptance are separate events.** The first changes the order to `ACCEPTED`. The second accepts an offer and fills `orders.rider_id` while the order stays `READY`. This distinction allows a second compatible reservation before pickup.

## Dispatch and concurrency

### From READY to a reserved offer

```mermaid
sequenceDiagram
    participant Shop as Restaurant
    participant API as Order API
    participant DB as PostgreSQL
    participant Pub as Publisher
    participant MQ as RabbitMQ
    participant W as Worker
    participant R as Redis
    Shop->>API: Set status READY
    API->>DB: Lock order, validate and update status
    Note over DB: Trigger inserts outbox row in the same transaction
    API->>DB: Append history and commit
    API-->>Shop: READY
    Pub->>DB: Lease due rows using SKIP LOCKED
    DB-->>Pub: Order IDs
    Pub->>MQ: Publish each ID
    MQ->>W: Dispatch attempt
    W->>DB: Lock eligible order and check live offers
    W->>R: Find fresh riders within 5 km
    W->>DB: Rank candidates and recheck capacity under rider lock
    alt Eligible rider
        W->>DB: Reserve offer and schedule retry at expiry
    else No eligible rider
        W->>DB: Schedule retry in one second
    end
```

The [V5 trigger](backend/src/main/resources/db/migration/V5__dispatch.sql) closes the failure window between committing `READY` and requesting dispatch. The HTTP handler can return without waiting for a nearby rider, the broker or the worker.

[DispatchQueue](backend/src/main/java/com/tomato/live/dispatch/DispatchQueue.java) checks for due rows with a 250 ms fixed delay. It leases up to 100 rows for five seconds, then publishes order IDs to the durable `tomato.dispatch.v1` queue. Three consumers process attempts. If publishing fails after the lease commits, the row becomes due again. A failed consumer rejects the message without immediate requeue. The outbox schedules another attempt.

The row acts as a retry timer. Publishing leaves it in place. A reservation moves `due_at` to the offer deadline. Assignment or cancellation removes the row through the order trigger. A delayed message finds an assigned, cancelled or already reserved order and does no additional work.

### Order and rider locks

| Race | What [DispatchService](backend/src/main/java/com/tomato/live/dispatch/DispatchService.java) does |
|---|---|
| Two messages for one order | Lock the paid, unassigned READY order. Expire old offers and check for an existing live offer at the same statement timestamp. The `one_live_offer` index also rejects a second pending or accepted offer. |
| Two orders competing for the last rider slot | Lock the rider's actor row with `FOR UPDATE SKIP LOCKED`. Recount accepted and still-valid pending offers in a fresh statement. Skip a busy row or a rider at `min(capacity, 2)`. Recheck location freshness before insertion. |
| Multiple taps on Accept | Lock the order and rider. Conditionally accept a pending, unexpired offer and update the still-unassigned paid READY order. Failure rolls the transaction back. The `one_assignment` index covers every offer with a non-null acceptance time, even after delivery. |

**Capacity is reserved when the offer is issued.** Acceptance converts that reservation into active work. A pending offer consumes capacity until expiry. Delivery and cancellation update the relevant offer through the database trigger, releasing its slot. The [V7 index](backend/src/main/resources/db/migration/V7__live_rider_work.sql) keeps completed and expired history out of active-work scans.

### The 30-second boundary

```mermaid
sequenceDiagram
    participant A as Rider A
    participant API as Offer API
    participant DB as PostgreSQL
    participant W as Retry worker
    participant B as Rider B
    A->>API: Accept reserved offer
    API->>DB: Lock order and rider, then test expiry
    alt Pending and before deadline
        DB-->>API: Offer accepted and rider assigned
        API-->>A: 200
    else Deadline reached or offer unavailable
        DB-->>API: Conditional update fails
        API-->>A: 409
        W->>DB: Expire old reservation and rank again
        B->>API: Poll offers
        API-->>B: New offer if selected
        B->>API: Accept before new deadline
    end
```

The diagram shows a late tap arriving before cleanup. PostgreSQL requires `expires_at > clock_timestamp()` when accepting. At equality the offer has already expired. A request that waits on a lock can miss the deadline. Polling also hides expired offers. The worker excludes a recently expired candidate for two seconds and prefers previously untried riders. Reassignment depends on queue latency and eligible supply.


## Batching and surge

[RoutePlanner](backend/src/main/java/com/tomato/live/dispatch/RoutePlanner.java) ranks fresh candidates within 5 km. An idle rider can take a solo order. To join a known route, two READY orders must share a restaurant. Let `a` and `b` be the pickup-to-drop distances and `g` the distance between drops, in kilometres.

- Visit the nearer drop first. The extra distance is `min(a,b) + g − max(a,b)`.
- Require `g ≤ 1.5` and extra distance no greater than both 0.6 km and 25% of the longer direct trip.
- Two orders without destinations can use independent capacity slots. A mixed known/unknown pair cannot share a route. Pickup closes the pairing window.

The worker counts paid READY orders at this restaurant that lack an assignment and a current offer. **Surge begins when that count exceeds the number of eligible idle riders within 1 km.** At equal retry priority, subtract 100 m from a compatible rider's pickup distance, or 500 m in surge. Lower scores win. Actual distance and rider ID break ties.

| [Controlled run](simulator/BONUS-LIVE.md) | Idle rider | Compatible rider | Adjusted distance | Second assignment |
|---|---:|---:|---:|---|
| Normal | 300 m | 550 m | 450 m | Idle rider |
| Surge | 1,200 m | 1,450 m | 950 m | Compatible rider |

The same 250 m gap produces different choices. Surge changes preference while retaining the route, freshness and capacity checks. Under the rider lock the worker rechecks the companion and locks its READY order with `SKIP LOCKED`. [V6](backend/src/main/resources/db/migration/V6__dispatch_routes.sql) stores the companion ID, suggested drop sequence and surge flag on the second offer. Both acceptances are required for route visibility. Delivery order is advisory.

## Rider locations

A rider authenticates each ping with a bearer token. [RiderLocations](backend/src/main/java/com/tomato/live/rider/RiderLocations.java) uses Redis server time so application clocks cannot disagree about freshness. A Lua script updates these keys atomically. The shared `{riders}` tag places all three in one Redis Cluster slot.

| Key | Write | Read |
|---|---|---|
| `tomato:{riders}:geo` | `GEOADD` longitude, latitude and rider ID | `GEOSEARCH` finds candidates and distances |
| `tomato:{riders}:seen` | `ZADD` with server time in milliseconds | Reject timestamps at or before now minus 60 seconds |
| `tomato:{riders}:positions` | `HSET` with the supplied coordinates | Return the latest position for tracking |

An evaluation actor's seed coordinates do not establish online presence. A fresh ping does. Both lookup and proximity search enforce the cutoff, even between cleanup runs. A scheduled script prunes at most 500 stale IDs per pass with a five-second fixed delay. A new ping restores visibility.

### Streaming and ETA

[TrackingController](backend/src/main/java/com/tomato/live/tracking/TrackingController.java) authorizes the owning customer or an admin and sends an immediate SSE snapshot. A scheduler groups clients by order every 500 ms after the preceding refresh. It reads watched orders together and computes one snapshot per watched order per refresh. Virtual threads write changes. Busy clients skip refreshes instead of accumulating queued writes.

The stream emits `order_status` or `rider_location` on change and an idle heartbeat every 15 seconds. It closes on a terminal order, JWT expiry or a 30-minute emitter timeout. A reconnect obtains the latest snapshot. Intermediate movements can coalesce. [Wire format and client example](backend/TRACKING.md)

[ETA](backend/src/main/java/com/tomato/live/tracking/Eta.java) estimates travel seconds as `ceil(distance_km × 1.3 × 3600 / 25)`. Before pickup, distance includes both legs via the restaurant, plus a 120-second allowance. After pickup, only the remaining leg and a 30-second allowance apply. Missing or stale location or a missing destination yields a null travel estimate. Delivery gives zero. This approximation omits traffic, road routing and any companion stop.

## Trust boundaries

- **Identity.** [Spring Security](backend/src/main/java/com/tomato/live/auth/SecurityConfig.java) authenticates JWTs. Controllers bind operations to actor IDs and roles. Public registration issues customer identities. The flag-controlled evaluation endpoint issues synthetic customers, restaurants and riders. Use only test data while this endpoint and the shared contest webhook key are active.
- **Rate limits.** [RateLimits](backend/src/main/java/com/tomato/live/auth/RateLimits.java) runs before body validation. One Lua script checks and updates a fixed-window counter keyed by group and subject, or remote IP for public auth. The first request starts the TTL. Rejections return 429 with `Retry-After` and leave expiry unchanged. Shared Redis coordinates replicas. Boundary bursts remain possible.
- **AI support.** The [support controller](backend/src/main/java/com/tomato/live/support/SupportController.java) checks access before routing. Groq receives the question and definitions for `get_order_tracking`, `explain_delay` and `reject_out_of_scope`. The application supplies the verified caller and order ID, checks access again and formats facts from tracking and payment data. Delay classification considers stage duration, rider availability and offer expiry. Insufficient evidence yields `UNKNOWN`. The admin delay endpoint runs classification directly. [Tool contract](backend/SUPPORT.md)

## Failure behaviour and growth

| Event | Observable effect and recovery |
|---|---|
| Broker unavailable or duplicate delivery | READY work remains in PostgreSQL. Lease expiry allows retry. Worker transactions recheck eligibility before writing. |
| Redis access failure | The rate limiter logs the error and allows the request. Live location and dispatch still depend on Redis. Refresh failures close tracking streams. Clients reconnect after recovery. |
| Groq unavailable or malformed selection | The router falls back to local keyword selection. A blank API key uses local routing directly. The same application tools produce the answer. |
| PostgreSQL unavailable | Durable state changes cannot commit. Check `/api/health` and restore database access. Retry order creation with the original idempotency key. |
| Application restart | SSE subscriptions are process-local. Reconnect for current state. Outstanding dispatch work remains in PostgreSQL. |

At 50,000 orders per day the arithmetic mean is about 0.58 orders per second. Peak demand, candidate density and the number of distinct tracked orders matter more for sizing. With `N` active riders, expected ping traffic is `N / 5` requests per second. Each location update touches a fixed number of structures, while proximity and ranking work grows with the nearby population.

Before adding replicas, measure the oldest overdue outbox row, READY-to-acceptance percentiles, PostgreSQL lock waits, Redis latency and tracking refresh duration. Dense zones can make the candidate query expensive while a worker holds an order lock. All rider data also shares one Redis slot. City-based partitioning and an event-driven tracking feed are possible next steps. Multiple API replicas would still need per-instance stream recovery, consistent quota settings and a shared database connection budget.

## What the tests establish

| Evidence | Result and scope |
|---|---|
| [Race tests](backend/src/test/java/com/tomato/live/DispatchTest.java) and [end-to-end dispatch script](backend/test-dispatch.mjs) | Exercise concurrent acceptance, capacity contention, duplicate dispatch, deadline rejection and reassignment. |
| [EC2 evaluation](simulator/results/evaluation-709481c4-48e4-4e80-a07d-255887e9ee35.json) | 300 paid deliveries verified in 95.281 s with 100 moving riders, 30 assigned riders and 2,000 pings. Assignment P95 was 1.742 s. Zero duplicate orders or over-capacity riders. |
| [Separate route audit](simulator/bonus-results/bonus-audit-0ef0b27b-aa8f-46ab-95cc-6379c396d99d.json) | Four deliveries, one overlapping pair, two surge assignments and peak load two. The 300-order run did not exercise these cases. |
| [Support quota check](simulator/bonus-results/bonus-limits-de05d14e-cc5c-4fbf-83f5-a49ebeb70e2b.json) | Request 16 returned 429. A second customer remained unaffected and the first recovered after expiry. The live deployment used one application instance. |

The [simulator](simulator/README.md) starts timing after seeding and initial pings and stops after delivery verification. Assignment latency includes HTTPS and polling. The [read-only audit](simulator/audit.sql) then checks accepted offers and reconstructs concurrent loads within that run. This evidence describes a bounded workload on one host. It does not establish sustained city-wide throughput or high availability.
