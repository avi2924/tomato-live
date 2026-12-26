# Dispatch performance · Steps 12B–D

Based on f23deef. Java 21, Node 24.22.3, PostgreSQL 16, Redis 7 and RabbitMQ 4
on a shared two-vCPU cloud environment. The benchmark used Java tiered compilation
limited to level 1 and a dedicated RabbitMQ container without the Compose health
probe. Rate limiting and asynchronous dispatch were enabled. The simulator used
localhost HTTP and SQL verification against the matching database. Maven reported
37 tests passed, zero failed, zero skipped.

| Profile and run | Verified | Time (s) | p95 READY to accept (s) | Pairs | Surge | Duplicate orders | Over capacity | Pass |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| [rush c8f2a5cf](results/rush-c8f2a5cf-34cf-4e89-a9ed-2d55b0b8f463.json) | 8/8 | 19.766 | 4.771 | 4 | 8 | 0 | 0 | True |
| [evaluation 0003f485](results/evaluation-0003f485-8eea-422a-a672-e5cc6ea8df33.json) | 267/300 | 150.252 | 68.109 | 100 | 0 | 0 | 0 | False |
| [smoke 32d23a35](results/smoke-32d23a35-ce5d-4dfd-9d55-185adfbfa07e.json) | 10/10 | 14.780 | 2.338 | 0 | 0 | 0 | 0 | True |
| [evaluation 0f28433c](results/evaluation-0f28433c-a75a-43d0-9884-670ca1688dbf.json) | 300/300 | 149.087 | 37.804 | 117 | 0 | 0 | 0 | False |

The rush run used four riders and one restaurant. All eight orders shared four
routes. The 300-order profile uses ten restaurants and 100 riders. It did not
trigger surge, which is measured per restaurant. A pair counts when accepted
assignments overlap, not merely when the worker makes an offer.

The first evaluation overlapped the Maven suite. One request timed out and 33
orders remained unfinished. The second evaluation used a fresh database after the
suite finished and a smoke run warmed the server. All 300 creations completed by
100.468 s. The last delivery verification finished at 149.087 s. No offers or
outbox rows remained. Both evaluation runs missed the 120 s pass condition.
A further warm repeat timed out during setup before the timed phase. No report
was produced for it. An earlier launch with dispatch disabled by test resources
was discarded.

Reproduce with the commands in simulator/README.md. Keep the same timeout,
arrival pattern and SQL audit. Measure queue wait, request latency and PostgreSQL
query time separately before attributing the timing miss to any one component.
