# Dispatch

V5 adds rider_offers and dispatch_outbox. Restart the API after migration. The Spring process runs three RabbitMQ consumers on the durable tomato.dispatch.v1 queue by default. Use dispatch.enabled=false to disable publishing and consuming. Keep PostgreSQL, Redis and RabbitMQ running.

Run Maven tests against development services with the app stopped. The default test profile disables background dispatch to let race tests control delivery. For a live queue check, start the API with evaluation enabled and run from backend

    node --env-file=../.env test-dispatch.mjs

The simulator creates two capacity-one riders, a customer, a restaurant and three paid orders at a randomized location on localhost. It leaves the records for inspection. Use --quick to skip expiry. Simulations need the same WEBHOOK_SECRET as the server.

## HTTP contract

With the matching rider bearer token, GET /api/riders/{id}/offers returns {"offers":[{"offer_id":"...","order_id":"..."}]}. POST /api/riders/{id}/offers/{offerId}/accept requires no body. A success returns order_id, offer_id, rider_id and status ACCEPTED referring to the offer. The order stays READY until pickup. Expired, offline and already processed offers return 409. A different rider's path returns 403 and an unknown or unowned offer ID returns 404. Send a location ping every five seconds.

## Why it works

1. An order trigger creates the outbox entry in the transaction that sets READY. Matching never runs in the HTTP request. Existing unassigned READY orders are backfilled.
2. A publisher leases up to 100 due IDs every 250 ms with SKIP LOCKED. The five-second lease recovers from a crash or lost delivery. The outbox remains until assignment or cancellation, so RabbitMQ duplicate deliveries are expected.
3. The consumer locks the paid READY order, expires old offers and skips an existing pending one. Redis returns riders within 5 km of the restaurant, closest first. Untried riders have priority. After exhaustion, previously timed-out riders rotate oldest first with a two-second cooldown. Full, offline or currently locked riders are skipped. With no candidate the order retries after one second.
4. Each reservation locks the actor and recounts accepted plus unexpired pending offers in a fresh PostgreSQL READ COMMITTED statement. All application reservation writers must follow this protocol. Acceptance locks order then rider, validates freshness and uses database time for the strict expiry condition. It converts the same reserved slot to active work. Unique partial indexes restrict each order to one live offer and one historical acceptance.
5. Expiry is scheduled through the outbox. Expired offers cannot be accepted or consume capacity even before cleanup. The order trigger releases active or reserved slots on delivery or cancellation. For operations, inspect the outbox and worker logs if offers stop arriving.

The dispatch radius is fixed. A contended rider may be skipped in favor of the next available one. Capacity two permits concurrent deliveries, without route optimization. The queue must be private to the deployment and all workers must share the same database and Redis index.
