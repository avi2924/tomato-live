# Dispatch performance · Step 12E

Baseline main 9dac59e (PR 13). The simulator, arrival schedule, audit SQL,
rate limits and API contracts are unchanged.

## Candidate query

The previous PostgreSQL plan ran a retry lookup and a workload window calculation
for each rider. For 100 candidates both had 100 loops. The new query groups
expired offers for the current order and live offers for the candidate set. Only
a rider with exactly one active reservation needs an order for comparison. The
V7 index excludes completed, cancelled and expired history. Index maintenance
adds work on writes and the index build can block writes during migration.

A local PostgreSQL 16 comparison used 100 candidate IDs, 254 completed offers,
48 accepted and eight pending. The fixture simulated live reservations by changing
offer states inside a rolled-back transaction. The two queries returned the same
92 rows, verified with EXCEPT ALL in both directions. This compares the candidate
SQL only. It does not measure delivery latency.

| PostgreSQL measurement | PR 13 | Step 12E |
|---|---:|---:|
| Median execution time, ms | 1.983 | 1.125 |
| Shared buffer hits at the top plan node, first warm run | 710 | 31 |

Each query used EXPLAIN (ANALYZE, BUFFERS, TIMING OFF). We excluded one warm-up
and measured ten executions per version. The baseline ran first, then the new
query with V7. Cache state and shared CPU time can affect the timings.

## Assignment safety

Two fewer JDBC calls are needed when a new offer is issued. Expiry and the
pending check use one statement timestamp. The reservation returns its database
deadline directly to the outbox update. Candidate ranking remains advisory.
PostgreSQL still locks the order and rider, recounts in a fresh statement and
checks the companion when needed. Acceptance retains its database clock check
and the 30-second limit. Duplicate queue deliveries cannot extend the offer.

All 39 Maven tests passed. New cases cover duplicate messages preserving the
deadline and replacing a completed order on a previously full rider.

## End-to-end checks

Run the rush and evaluation profiles separately using [the simulator guide](README.md).
These runs used Java 21 with tiered compilation limited to level 1, Node 24.22.3,
PostgreSQL 16, Redis 7 and a dedicated RabbitMQ 4 container without a Compose
health probe. The shared cloud machine had two virtual CPUs. The simulator ran
after Maven finished. Delivery travel times are accelerated.

| Profile | Tomcat threads | Verified | Elapsed (s) | p95 assignment (s) | Duplicates | Over capacity | Errors | Pass |
|---|---|---:|---:|---:|---:|---:|---:|---|
| [rush 41129e6c](results/rush-41129e6c-ff21-4a68-a8eb-c6f26e21a1d1.json) | Default | 8/8 | 18.318 | 5.705 | 0 | 0 | 0 | True |
| [evaluation ad184f1a](results/evaluation-ad184f1a-e18f-41ff-bd22-e0333c7a6801.json) | Default | 300/300 | 124.274 | 21.056 | 0 | 0 | 0 | False |
| [evaluation 87e1057e](results/evaluation-87e1057e-db27-44f0-9bb7-527b9d498064.json) | Default | 298/300 | 151.158 | 34.506 | 0 | 0 | 6 | False |
| [rush bc8cc9f0](results/rush-bc8cc9f0-37b3-4342-8238-af161c01e07a.json) | 16 | 8/8 | 15.187 | 3.593 | 0 | 0 | 0 | True |
| [evaluation b53f021f](results/evaluation-b53f021f-95c0-45bf-b13b-e0ba5bae5ca0.json) | 16 | 300/300 | 110.938 | 9.326 | 0 | 0 | 0 | True |

The second default evaluation hit request timeouts. The simulator verified 297
deliveries through HTTP while the database recorded 298. The 16-thread experiment
used a fresh database. To reproduce that setting, run
`$env:SERVER_TOMCAT_THREADS_MAX = "16"` in the backend PowerShell terminal before
startup. The patch leaves the default server configuration unchanged.

PR 13 already included a passing Node 26 run (48240a68, 94.995 s). The dedicated
SQL comparison above is stronger evidence about query cost than comparing wall
times from different hosts. The shared cloud runs do not establish a consistent
two-minute guarantee. Check the deployed instance independently.
