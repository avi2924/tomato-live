# Tomato Live dispatch benchmark

Use a dedicated local development database. The script creates actors, paid orders, offers and history and leaves them for inspection. It never deletes data. Run one profile at a time with no other active simulator. The target is fixed to http://127.0.0.1:8080. Node 22+ and Docker Compose are required. No npm packages are needed.

In the repository root, keep the existing ignored .env file with ENABLE_EVAL=true, JWT_SECRET, WEBHOOK_SECRET and Compose credentials. Use the test payment secret from Step 6. Start the normal application with dispatch enabled.

~~~powershell
docker compose up -d --wait
Set-Location backend
.\mvnw.cmd spring-boot:run
~~~

From another terminal at the repository root choose a profile.

~~~powershell
node --env-file=.env simulator/run.mjs rush
node --env-file=.env simulator/run.mjs smoke
node --env-file=.env simulator/run.mjs standard
node --env-file=.env simulator/run.mjs evaluation
~~~

| Profile | Orders | Moving riders | Arrival pattern |
|---|---:|---:|---|
| rush | 8 | 4 | One burst at a single restaurant |
| smoke | 10 | 10 | 5 every 3 seconds |
| standard | 200 | 100 | 20 every 3 seconds |
| evaluation | 300 | 100 | 10 every 3 seconds |

The rush profile uses one restaurant. The other profiles seed ten restaurant accounts at one randomized city center, one customer per order, and capacity two per rider. Riders move on synthetic circles around the restaurants. Their first location is seeded through HTTP. Subsequent pings are staggered and scheduled every five seconds. Polling for each rider runs every 1.5 seconds. A slow request delays that rider's next iteration.

The rush profile requires both an accepted pair with overlapping assignment times and a surge assignment. The two audit counts can overlap. Surge is recorded at reservation time. Set SIMULATOR_DB only if the backend targets a different database on the Compose PostgreSQL service. Its default is tomato.

## Measurements

The timer starts after actor creation and initial pings. Each burst creates orders concurrently, signs mock payments, then marks each order ACCEPTED and READY. The worker makes the dispatch decisions. Riders accept observed offers immediately, wait one second for pickup (four seconds in rush) and five more for delivery. The script verifies the customer-visible final state. Travel is compressed for a throughput test. This is not a route realism or AI benchmark.

Reports appear under simulator/results with unique run IDs. No JWTs or webhook keys are stored. Times use the simulator's monotonic clock. Durations are in milliseconds. Percentiles use nearest rank over successful samples.

- lastCreateMs measures the final create response. elapsedMs covers delivery verification, excluding setup, shutdown and SQL auditing.
- readyToOffer spans submission of READY to observation of a pending offer, including queue processing and polling. readyToAssignment ends at successful acceptance. Neither measures only RabbitMQ latency.
- The remaining latency rows show HTTP response times by operation. Polling and ping counts include only successful responses. Pings include initial positions.
- A PostgreSQL audit runs through docker compose exec. It checks each run's idempotency prefix, counts all accepted offers per order, verifies final riders and delivery records, and checks for remaining work. To detect historical overload it reconstructs intervals from acceptance to the delivery or cancellation history timestamp. End events sort before starts on ties. This measures accepted load. Pending reservations are covered separately by DispatchTest.
- A passing run requires all expected orders ready, assigned and delivered, verification through HTTP and SQL, zero errors, duplicate acceptances, overloads, live offers or outbox entries, and completion within 120 seconds. Failure sets the process exit code to 1. A stalled run stops scheduling after 150 seconds and drains outstanding requests. An unavailable API or failed seed can stop before report generation.

If the test fails, review firstErrors, audit and server logs. Check /api/health, the webhook secret, and RabbitMQ consumers. Prior riders remain online for up to 60 seconds. Rerun in isolation if another workload overlapped. Never enable the public actor hook on a production database.

Run `node simulator/summary.mjs` to compare JSON reports. Its p50, p95 and p99 columns measure READY submission through offer acceptance. The included baseline reports were measured in Cloud. Compare your laptop's results separately.

## EC2 evaluation from Windows

Run only on the contest deployment you administer. This creates 410 actors and up to 300 paid test orders and leaves the data in PostgreSQL. Avoid simultaneous runs. Allow a minute for any previous test riders to go offline.

Use the same Windows account that already verified the SSH host key. Set TOMATO_EC2_IP to the instance's current public IPv4, TOMATO_SSH_KEY to the local PEM path and WEBHOOK_SECRET to the contest value for this process only. Run `node --test simulator/ec2-test.mjs` for an offline wiring check and `node simulator/run.mjs evaluation --ec2` for the live run. Local profiles retain their original Docker target without the flag.

The runner checks SSH access to the db service before seeding, drives the public HTTPS API through Caddy and pipes the run-scoped SQL audit through SSH in a read-only transaction. No public database port is needed. The SSH host must match the EC2 instance serving tomato-live-api.duckdns.org. Clock accuracy matters for signed webhooks.

Check pass, elapsedMs, errors and audit in the printed JSON report. The two-minute timer begins after actor setup and initial locations and includes client network time through final order verification. SQL auditing runs afterward. Capacity and duplicate checks cover orders in this run. A missing audit fails the run. Use the printed run ID to identify the result file.
