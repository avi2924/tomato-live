# Dispatch benchmark results

All three single-run Cloud profiles passed. These are measured development baselines with the Step 10 backend, not results from the external evaluator. Java 21.0.13 ran with TieredStopAtLevel=1 and three RabbitMQ consumers. Node 24.22.3 used localhost HTTP alongside PostgreSQL 16, Redis 7 and RabbitMQ 4. The evaluation profile ran first. The other profiles used the same warmed server.

| Run | Orders verified | Riders moving | Time to finish | Assignment p50 | p95 | p99 | Duplicate assignments | Riders over capacity |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 865d64ff | 300/300 | 100 | 95.469 s | 1.261 s | 2.778 s | 4.412 s | 0 | 0 |
| 632d6b24 | 200/200 | 100 | 35.783 s | 1.477 s | 2.892 s | 3.290 s | 0 | 0 |
| b8b5abef | 10/10 | 10 | 11.100 s | 1.288 s | 1.871 s | 1.871 s | 0 | 0 |

In the 300-order run the last creation response arrived at 87.178 s. Across 2,000 GPS updates, p95 ping latency was 267 ms. The p95 time to observe an offer was 2.487 s. The slowest accepted assignment took 4.792 s from submitting READY. No requests failed. PostgreSQL confirmed 300 paid, delivered orders with matching rider records and no leftover offers or pending outbox work for this run.

Both full runs reached two simultaneous accepted orders per rider. All 100 riders moved, but only 25 received assignments in evaluation and 32 in standard. The shared pickup point and nearest-rider policy favor a subset of the fleet. Timings include client polling and accelerated deliveries. They exclude setup and SQL auditing. These profiles test paced arrivals, not 300 simultaneous submissions or production network conditions.

See [methodology](README.md) and [raw reports](results/).
