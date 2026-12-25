# Rider locations

From backend, run the Maven tests with Compose up. Start Spring Boot with ENABLE_EVAL=true for local testing and run `node test-riders.mjs` in another terminal. Use `--quick` to skip the 61-second offline check. Each run creates two riders and a customer. The last ping ages out automatically.

## API

All endpoints require a bearer token. Only the rider matching the path ID may send or read their own coordinates.

- POST /api/riders/{id}/location with JSON `{"lat":12.9716,"lng":77.5946}` every five seconds. Use numeric latitude within ±85.05112878 and longitude within ±180, the Redis GEO bounds.
- GET /api/riders/{id}/location returns the same snapshot. A rider without a recent ping gets online=false and null coordinates and time. Seed coordinates alone never mark riders online.
- GET /api/admin/riders/nearby?lat=12.9716&lng=77.5946&radius_m=3000&limit=50 returns online riders sorted by approximate straight-line distance in meters. Admin role required. Maximum radius 20000 m and result count 1000.

Example online response

    {"id":"11111111-1111-4111-8111-111111111111","online":true,"lat":12.9716,"lng":77.5946,"last_seen_ms":1760000000000}

## Dispatch integration

RiderLocations.nearest(lat, lng, radiusMeters, limit) returns distance-ordered online candidates. Dispatch must check capacity and reservations separately and expand the candidate count if nearer riders are full. RiderLocations.current(id) rechecks freshness. Authorization for customer tracking belongs in the order tracking endpoint.

## Storage and expiry

Each ping executes one Redis script using Redis server time. GEOADD updates the spatial index, ZADD records last seen in milliseconds and HSET retains the exact submitted latitude and longitude. The keys tomato:{riders}:geo, tomato:{riders}:seen and tomato:{riders}:positions share a cluster slot. No PostgreSQL writes or GPS history are required per ping. The latest arrival wins.

Each lookup excludes pings aged 60000 ms or more. A scheduled script removes up to 500 stale riders every five seconds without racing a fresh write. The GEO index can still contain expired entries between sweeps. A raw GEOSEARCH alone does not enforce freshness. Searches sort matches within the radius before filtering, so very dense areas increase Redis work. The concurrent test exercises correctness, not a production throughput guarantee.
