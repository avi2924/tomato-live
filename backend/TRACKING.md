# Live order tracking

GET /api/orders/{id}/track with Authorization: Bearer <JWT> and Accept: text/event-stream. The owning customer and admins can subscribe. Missing credentials return 401, unauthorized actors 403 and unknown orders 404.

In PowerShell, with a valid customer token and their order ID stored in variables:

    curl.exe -N -H "Authorization: Bearer $token" -H "Accept: text/event-stream" "http://localhost:8080/api/orders/$orderId/track"

For browsers, use streaming fetch with an Authorization header and an SSE parser. Native EventSource cannot set that header. Do not put JWTs in URLs. Disable reverse proxy buffering and allow idle times above 15 seconds.

## Wire format

Each data frame contains the complete current state. Example:

    event:rider_location
    data:{"order_id":"17a4bdd7-1966-4e52-8e5c-740baafd6d37","status":"PICKED_UP","rider_id":"11111111-1111-4111-8111-111111111111","online":true,"lat":12.97,"lng":77.6,"last_seen_ms":1760000000000,"eta_seconds":220,"eta_minutes":4}

The initial event is snapshot. Subsequent events are order_status or rider_location. Ignore heartbeat comments every 15 seconds when idle. A DELIVERED or CANCELLED snapshot closes the stream. Connections also end after 30 minutes or token expiry. On unexpected closure, reconnect with a valid token for a fresh snapshot. This is a current-state feed. Intermediate changes within a refresh interval may coalesce and there is no event replay.

## ETA

Send delivery.lat and delivery.lng at order creation. Before pickup the distance includes rider to restaurant and restaurant to destination with 120 seconds for pickup and handoff. After pickup only the remaining rider-to-destination leg and a 30-second handoff remain. Haversine distance is multiplied by 1.3 and converted at 25 km/h. Minutes round up. This estimate does not use routing, traffic or batch stops.

Before assignment or with missing destination, ETA is null. A rider silent for 60 seconds has online=false, no coordinates and no ETA. Unassigned and terminal snapshots have online=null. Delivery sets ETA to zero. Cancellation clears ETA.

## Implementation and verification

Each API instance refreshes its watched orders in one batched SQL query per cycle, then reads Redis for active assigned riders. The loop waits 500 ms between cycles. Clients watching the same order share a snapshot. Virtual threads send updates separately and busy connections skip refreshes. Actual latency depends on query, Redis and network time. No new infrastructure or migration is required.

Run Maven tests with the app stopped, then start Spring Boot with ENABLE_EVAL=true and WEBHOOK_SECRET configured in the root .env. Run from backend:

    node --env-file=../.env test-tracking.mjs

This creates test actors, a paid delivered order and a cancelled order on localhost. It uses the real dispatch worker. Add --quick to skip the one-minute offline and recovery check.
