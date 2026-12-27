# Tomato Live

A food delivery backend that dispatches paid orders to nearby riders and streams delivery progress to customers. The contest deployment runs on AWS EC2 in Mumbai. Open Swagger to try the API without a frontend.

**[Live API](https://tomato-live-api.duckdns.org)** · **[Architecture & diagrams](ARCHITECTURE.md)** · [Swagger UI](https://tomato-live-api.duckdns.org/docs) · [OpenAPI JSON](https://tomato-live-api.duckdns.org/v3/api-docs) · [Health](https://tomato-live-api.duckdns.org/api/health)

**300 orders delivered in 95.281 seconds** with 100 moving riders. PostgreSQL verified all 300 deliveries with zero duplicate assignments and zero capacity violations. [Production report](simulator/results/evaluation-709481c4-48e4-4e80-a07d-255887e9ee35.json)

[Test logins](#test-logins) · [Local setup](#run-locally) · [API contract](#feature-status-and-api-contract) · [Tests](#integration-tests) · [Bonus evidence](#bonus-features-and-evidence) · [AI usage](#ai-usage-log)

## Try the live API

### Test logins

Create fresh test identities with `POST /api/eval/actors`. The contest instance enables this endpoint with `ENABLE_EVAL=true`. Use synthetic data only. Check `GET /api/health` for `{"status":"UP"}`. The following PowerShell example creates one customer, one restaurant and two riders. It verifies the customer login without printing any tokens.

```powershell
$api = 'https://tomato-live-api.duckdns.org'
$seed = '{"riders":2,"restaurants":1,"customers":1,"near":{"lat":12.9716,"lng":77.5946},"rider_capacity":2}'
$actors = Invoke-RestMethod -Method Post -Uri "$api/api/eval/actors" -ContentType 'application/json' -Body $seed
$customer = $actors.customers[0]
$shop = $actors.restaurants[0]
$rider = $actors.riders[0]
$headers = @{ Authorization = "Bearer $($customer.token)" }
Invoke-RestMethod -Uri "$api/api/auth/me" -Headers $headers
```

Each actor has `id` and `token`. Riders also have `capacity`. JWTs last 24 hours. In Swagger, run the same seed request and paste the desired actor's raw token into **Authorize**. Switch tokens when changing roles.

| Role | Test access | What to try |
|---|---|---|
| Customer | `$customer.token` | Place, read and track an order or ask about it |
| Restaurant | `$shop.token` | Accept paid orders and mark food ready |
| Rider | `$rider.token` | Send GPS pings, poll offers and accept deliveries |
| Admin | [Local provisioning](backend/AUTH.md) | `GET /api/admin/counts`, `GET /api/admin/riders/nearby` and delay reasons |

Public registration creates customers only. For email/password access, post the same `email` and `password` fields to `POST /api/auth/register` and `POST /api/auth/login`. The evaluation endpoint never issues admin credentials.

### Place an order and open the tracking stream

Continue in the same PowerShell session. Reuse the same key and body to retry safely. Changing the body under that key returns HTTP 409.

```powershell
$headers['Idempotency-Key'] = [guid]::NewGuid().ToString()
$body = @{
    restaurant_id = $shop.id
    total = 125
    delivery = @{ lat = 12.977; lng = 77.601 }
} | ConvertTo-Json -Depth 4 -Compress
$order = Invoke-RestMethod -Method Post -Uri "$api/api/orders" -Headers $headers -ContentType 'application/json' -Body $body
$order | Select-Object id, status, total
curl.exe -N -H "Authorization: Bearer $($customer.token)" -H "Accept: text/event-stream" "$api/api/orders/$($order.id)/track"
```

Expect a `PLACED` snapshot. Press Ctrl+C to disconnect. Keep the same PowerShell session open. The next two examples use this order before and after payment.

### Ask why the order is late

Before paying, ask as the customer who placed the order. The support tool can identify a pending payment even before a rider or ETA exists.

```powershell
$auth = @{ Authorization = "Bearer $($customer.token)" }
$question = @{ order_id = $order.id; question = 'Why is my order late?' } | ConvertTo-Json -Compress
$support = Invoke-RestMethod -Method Post -Uri "$api/api/support/ask" -Headers $auth -ContentType 'application/json' -Body $question
$support | ConvertTo-Json -Depth 5
```

Example from the live API with the order ID replaced. A local instance without a Groq key returns `"mode": "local"`.

```json
{
  "order_id": "00000000-0000-4000-8000-000000000001",
  "status": "PLACED",
  "payment_status": "PENDING",
  "eta_minutes": null,
  "delay_reason": "PAYMENT_PENDING",
  "answer": "Your order was placed. Payment confirmation is pending. The restaurant can accept it once payment is confirmed.",
  "tracking": {
    "order_id": "00000000-0000-4000-8000-000000000001",
    "status": "PLACED",
    "rider_id": null,
    "online": null,
    "lat": null,
    "lng": null,
    "last_seen_ms": null,
    "eta_seconds": null,
    "eta_minutes": null
  },
  "tool": "explain_delay",
  "mode": "groq"
}
```

### Sign a mock payment in PowerShell

Use a fresh unpaid `PLACED` order. At the hidden prompt, enter the evaluator webhook secret from the contest brief for the live instance, or the `WEBHOOK_SECRET` value from your ignored root `.env` for a local instance. Keep the key private. Only the signature goes to the API.

```powershell
$event = [ordered]@{
    id = [guid]::NewGuid().ToString()
    type = 'payment.succeeded'
    data = [ordered]@{ order_id = $order.id; amount = $order.total }
}
$raw = $event | ConvertTo-Json -Depth 4 -Compress
$utf8 = [System.Text.Encoding]::UTF8
$secret = Read-Host 'Webhook signing secret' -AsSecureString
$hmac = [System.Security.Cryptography.HMACSHA256]::new()
try {
    $hmac.Key = $utf8.GetBytes([System.Net.NetworkCredential]::new('', $secret).Password)
    $timestamp = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $digest = $hmac.ComputeHash($utf8.GetBytes("$timestamp.$raw"))
    $hex = [BitConverter]::ToString($digest).Replace('-', '').ToLowerInvariant()
} finally {
    $hmac.Dispose()
    $secret.Dispose()
}
$signature = @{ 'X-Signature' = "t=$timestamp,v1=$hex" }
Invoke-RestMethod -Method Post -Uri "$api/api/payments/webhook" -Headers $signature -ContentType 'application/json' -Body ($utf8.GetBytes($raw))
```

Expect HTTP 200 with the same `order_id` and `payment_status` set to `PAID`. The order stays `PLACED` until the restaurant accepts it. The script serializes the JSON once so the signed bytes match the submitted body. A changed body fails signature verification (401). Replaying a valid payment within the time window returns 409. See the [webhook contract](backend/PAYMENTS.md).

### Clean up the example

The customer can cancel the order while it remains `PLACED`, even if you skipped the support or payment example. This mock flow does not issue a refund.

```powershell
Invoke-RestMethod -Method Post -Uri "$api/api/orders/$($order.id)/status" -Headers @{Authorization="Bearer $($customer.token)"} -ContentType 'application/json' -Body '{"status":"CANCELLED"}'
```

For a complete paid delivery including webhook signing, movement and live ETA, run the [local integration tests](#integration-tests).

## Run locally

Use Git, JDK 21, Docker Desktop with Compose v2 and Node.js 22.9 or newer. The Maven Wrapper downloads Maven. Start Docker Desktop and open a fresh PowerShell window so deployment environment variables cannot override local values.

```powershell
git clone https://github.com/avi2924/tomato-live.git
Set-Location tomato-live
node scripts/setup-local.mjs
node --test scripts/setup-local.test.mjs
docker compose up -d --wait
Set-Location backend
.\mvnw.cmd clean verify
.\mvnw.cmd spring-boot:run
```

Use a dedicated development database. Flyway applies migrations automatically. On Linux or macOS, use `sh mvnw` in place of `.\mvnw.cmd`. Check [local health](http://localhost:8080/api/health) for `{"status":"UP"}` and open [local Swagger](http://localhost:8080/docs). To repeat the PowerShell demo locally, set `$api` to `http://localhost:8080` before seeding actors.

### Environment

The initializer reads [`.env.example`](.env.example) and creates a private root `.env`. Running it again preserves valid credentials. Keep this file out of Git. If reusing a database or broker volume, retain its original password.

| Setting | Local behaviour |
|---|---|
| `POSTGRES_PASSWORD`, `RABBITMQ_DEFAULT_PASS` | Generated separately for Compose and Spring Boot |
| `JWT_SECRET` | Random signing key, minimum 32 bytes |
| `WEBHOOK_SECRET` | Generated mock signing key shared by the API and local tests. Configure the specified evaluator secret privately on the contest host |
| `ENABLE_EVAL` | Defaults to true for new local setups. Disable outside testing and judging |
| `GROQ_API_KEY`, `GROQ_MODEL` | Blank key enables local routing. Set a private key and restart for Groq. Default model is `openai/gpt-oss-20b` |

See [setup and upgrades](backend/README.md) for existing installations.

## Feature status and API contract

All seven mandatory backend features, both testing requirements and three bonus features are implemented. The optional frontend is deferred. Use `Authorization: Bearer <JWT>` unless the endpoint has a separate authentication mechanism. Validation and authorization failures use `{"error":{"code":403,"message":"Access denied"}}` with the corresponding HTTP status.

| Area | Endpoint or behaviour | Details |
|---|---|---|
| M1 · Auth | `POST /api/eval/actors`, `GET /api/auth/me`, role and ownership checks | [JWT and roles](backend/AUTH.md) |
| M2 · Orders | `POST /api/orders` with `Idempotency-Key`, `GET /api/orders/{id}`, `POST /api/orders/{id}/status` | [Order schema](backend/ORDERS.md) |
| M3 · Locations | `POST /api/riders/{id}/location` with `lat` and `lng` every five seconds. Read back with `GET /api/riders/{id}/location` | [Redis GEO](backend/RIDERS.md) |
| M4 · Dispatch | `GET /api/riders/{id}/offers`, `POST /api/riders/{id}/offers/{offerId}/accept` | [Dispatch](backend/DISPATCH.md) |
| M5 · Tracking | `GET /api/orders/{id}/track` with `Accept: text/event-stream` | [SSE and ETA](backend/TRACKING.md) |
| M6 · Payments | `POST /api/payments/webhook` signed with `X-Signature` | [Payment contract](backend/PAYMENTS.md) |
| M7 · Support | `POST /api/support/ask`, `GET /api/admin/orders/{id}/delay` | [Tools and delay classification](backend/SUPPORT.md) |

### Order lifecycle

```text
PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED
```

1. A customer supplies `restaurant_id` and either a positive `total` or priced `items`. Include `delivery.lat` and `delivery.lng` for ETA and route compatibility. The response includes `id`, `status` and `total`.
2. The mock provider sends `{"id":"evt-1","type":"payment.succeeded","data":{"order_id":"<uuid>","amount":125}}`. Sign the exact bytes of `<unix_seconds>.<raw_body>` using HMAC-SHA256. Send `X-Signature: t=<unix_seconds>,v1=<hex>`. The API checks the amount, a five-minute timestamp window and replay protection.
3. Payment leaves the order `PLACED`. Its restaurant sends `{"status":"ACCEPTED"}`, then `{"status":"READY"}`. A rider must ping to become available. Seeding alone does not put the rider online.
4. The rider polls for `{"offers":[{"offer_id":"…","order_id":"…"}]}` and accepts within 30 seconds with an empty JSON object. The assigned rider updates the order to `PICKED_UP` and then `DELIVERED`.
5. Cancellation is terminal. Customers can cancel while placed, restaurants while accepted, and admins up to and including ready.

### Architecture and dispatch guarantees

```mermaid
flowchart LR
    Client[API client] -->|HTTPS| Caddy
    Caddy -->|HTTP and SSE| API[Spring Boot API]
    API --> DB[(PostgreSQL 16)]
    DB -->|Due outbox rows| Publisher
    Publisher --> Queue[RabbitMQ 4]
    Queue --> Worker[Dispatch worker]
    Worker -->|Lock and reserve| DB
    Worker --> Redis[(Redis 7)]
    API -->|Locations and limits| Redis
    API -->|Tool selection| Groq
```

Spring Boot hosts the API, publisher and asynchronous worker in one Java 21 application. The [EC2 Compose configuration](vps/compose.yaml) also runs PostgreSQL, Redis, RabbitMQ and Caddy. Only Caddy publishes application ports. The deployment uses one EC2 host, so host failure affects every component.

- **Double assignment.** A PostgreSQL trigger records dispatch work in the same transaction as `READY`. RabbitMQ consumers lock the order and candidate rider and recount active reservations. Partial unique indexes protect one live offer and one accepted assignment per order. Retried messages can safely revisit the order.
- **Late acceptance.** An expired offer returns 409. The worker expires the reservation and retries another eligible rider within 5 km. An outbox lease lets work resume after a failed publish.
- **Location scale.** Redis GEO handles movement and proximity searches. A timestamp cutoff excludes riders after 60 seconds of silence. Location pings avoid a PostgreSQL write for each movement.
- **Tracking.** The owner or an admin receives a snapshot, status and location updates, and idle heartbeats. Reconnecting returns current state. ETA uses distance, a 1.3 road factor, 25 km/h and stage buffers. Missing destination or stale GPS can yield a null ETA. The estimate excludes live traffic and extra batch stops.
- **Support.** Send `{"order_id":"<uuid>","question":"Why is my order late?"}`. After authorization, Groq selects `get_order_tracking`, `explain_delay` or `reject_out_of_scope`. Java supplies the caller and order ID, reads current evidence and renders the answer. The classifier can return `UNKNOWN`. Only the question and tool definitions go to Groq. Keep personal data out of questions.

## Integration tests

Keep Spring Boot running. Open another PowerShell window in the repository root. Use a clean shell with no `TOMATO_API_URL` or `WEBHOOK_SECRET` override. The scripts create synthetic records.

```powershell
node --env-file=.env backend/test-dispatch.mjs
node --env-file=.env backend/test-tracking.mjs
```

The [dispatch test](backend/test-dispatch.mjs) races eight accepts for one offer, checks capacity release and waits for the 30-second expiry and reassignment. The [tracking test](backend/test-tracking.mjs) covers idempotency, payment signatures, authorization, dispatch, movement, offline recovery, support and terminal events. Add `--require-groq` to the tracking command to require live model selection with a configured key.

### Simulator and database verification

Run one profile at a time from the root against a dedicated local database. The simulator leaves test data for inspection. The [SQL audit](simulator/audit.sql) scopes checks to the run ID and reconstructs overlapping assignments per rider.

```powershell
node --env-file=.env simulator/run.mjs standard
node --env-file=.env simulator/run.mjs evaluation
node simulator/summary.mjs
```

`standard` creates 200 orders and 100 moving riders. `evaluation` schedules 10 orders every three seconds until 300 orders have arrived. Riders ping every five seconds and poll for offers every 1.5 seconds. The simulator signs mock payments, accepts offers, simulates pickup and delivery, then checks final order ownership, status and payment.

### EC2 results · 27 December 2026

The simulator ran on a Windows client against the public HTTPS endpoint. The server was a single `c7i-flex.large` with 2 vCPUs and 4 GiB RAM. The clock started after actor creation and initial pings and ended after delivery verification. The subsequent read-only PostgreSQL audit ran over SSH.

| Measurement | Observed |
|---|---:|
| Created / assigned / delivered / SQL verified | 300 / 300 / 300 / 300 |
| Moving riders / riders assigned at least once | 100 / 30 |
| GPS updates / offer polls | 2,000 / 6,352 |
| Final create response / all deliveries verified | 87.107 s / 95.281 s |
| READY to accepted assignment, P50 / P95 / P99 | 1.103 s / 1.742 s / 1.867 s |
| Maximum observed assignment latency | 1.886 s |
| Request errors / duplicate assignments / riders over capacity | 0 / 0 / 0 |
| Outstanding offers / outbox rows | 0 / 0 |

Assignment latency includes network time and polling. The 120-second target applies to this synthetic workload. The run did not trigger batching or surge. Separate tests below cover both.

[EC2 run](simulator/results/evaluation-709481c4-48e4-4e80-a07d-255887e9ee35.json) · [Simulator methodology](simulator/README.md) · [Earlier local performance work](simulator/DISPATCH-PERFORMANCE.md)

## Bonus features and evidence

| Feature | Decision rule | Live observation |
|---|---|---|
| Two-order batching | Two READY orders at one restaurant can pair when their destinations are within 1.5 km and the detour is at most 600 m and 25% of the longer trip. Capacity is capped at two. | [SQL audit](simulator/bonus-results/bonus-audit-0ef0b27b-aa8f-46ab-95cc-6379c396d99d.json) verified one overlapping pair, four deliveries and no capacity violations. |
| Surge-aware dispatch | When paid READY demand without an assignment or active offer exceeds idle supply within 1 km, the compatible-pair distance preference increases from 100 m to 500 m. | With a 250 m distance gap, the [normal case](simulator/bonus-results/bonus-dispatch-0ef0b27b-aa8f-46ab-95cc-6379c396d99d.json) used two riders and the surge case used one. |
| Redis rate limiting | An atomic Lua operation counts requests by actor and route group. Login and registration share an IP quota. | [Support test](simulator/bonus-results/bonus-limits-de05d14e-cc5c-4fbf-83f5-a49ebeb70e2b.json) received 429 on request 16, a 47-second retry interval, independent access for another actor and recovery after expiry. |

The rider can read the suggested drop sequence at `GET /api/riders/{id}/offers/route`. Orders without delivery coordinates cannot form a planned pair. See [controlled production tests](simulator/BONUS-LIVE.md) for the two distance scenarios.

<details>
<summary>Rate limits and operational trade-offs</summary>

Default quotas use 60-second fixed windows. Set `TOMATO_LIMITS_SECONDS` to change the duration. Replicas need the same Redis database and policy. The deployment test used one application instance.

| Request group | Requests per window | Setting |
|---|---:|---|
| Login and registration combined | 30 per IP | `TOMATO_LIMITS_AUTH` |
| Order creation | 600 per actor | `TOMATO_LIMITS_ORDERS` |
| Location updates | 120 per actor | `TOMATO_LIMITS_LOCATION` |
| Support questions | 15 per actor | `TOMATO_LIMITS_SUPPORT` |
| Other authenticated requests including offer polls and SSE opens | 1,800 per actor | `TOMATO_LIMITS_GENERAL` |

Quota checks precede body validation. Health, docs, evaluation actors, payment webhooks, preflight requests and individual SSE events are exempt. On 429, wait the `Retry-After` seconds and reuse the original idempotency key. Fixed windows permit short bursts around boundaries. The limiter logs Redis access failures and allows requests through. GPS-dependent operations still need Redis.

</details>

## AI usage log

| Stage | Use |
|---|---|
| Development | ChatGPT and Codex assisted with implementation, including Redis Lua limits, route ranking, SQL migrations, concurrency tests and query optimization. |
| Testing and deployment | Codex assisted with test scripts, Docker Compose, Caddy configuration, live checks, benchmark analysis and the repository audit. The EC2 database checks ran via the operator's SSH access. |
| Documentation | AI assistance included setup instructions, PR descriptions, this README and walkthrough preparation. |
| Runtime | Groq selects an allowed support tool. The backend owns authorization, data access, delay classification and response text. [Support design](backend/SUPPORT.md) documents local and fallback behaviour. |

[avi2924](https://github.com/avi2924) · [Repository](https://github.com/avi2924/tomato-live) · [Contributing](CONTRIBUTING.md)
