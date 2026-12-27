# Production bonus checks

From the repository root in PowerShell, run `node simulator/bonus.mjs limits` and, with WEBHOOK_SECRET set in the current environment, `node simulator/bonus.mjs dispatch`. These explicitly use the live contest deployment. Use only on your own deployment. Each full run creates six customer accounts, four riders, two restaurants and four paid test orders. It retains all records. A failure midway may leave unfinished orders.

Use `node simulator/bonus-audit.mjs RUN_ID` with the dispatch UUID and the existing TOMATO_EC2_IP and TOMATO_SSH_KEY environment variables to audit that run over verified SSH. The audit uses the existing simulator SQL and checks the exact matching offer flags in a read-only snapshot. No public database port or remote application change is required.

## Observations on 27 December 2026

The public API tests ran against https://tomato-live-api.duckdns.org. The included reports identify both runs. They contain no access tokens. The database assertions are separate from the HTTP observations.

| Test | Observation |
|---|---|
| Normal | The first rider was 550 m away and had one accepted READY order. An idle rider 300 m away received the second order. |
| Surge | The first rider was 1450 m away and had one accepted READY order. An idle rider 1200 m away lost to that rider for the second order. Both assignments were accepted before pickup and both deliveries were verified. |
| Customer support | An empty authenticated request reached validation 15 times (400). Request 16 returned 429 with Retry-After of 47 seconds. Another actor reached validation immediately. The original actor reached validation after waiting. |

Each dispatch case uses a separate restaurant and area, a capacity of two, and two compatible destinations about 111 m apart. Only the first rider is online for the first order. The second order has a 250 m distance disadvantage for pairing in both cases. Under normal load the 100 m preference leaves the idle rider closer. With no idle rider within 1 km and one unassigned READY order, the 500 m preference changes the winner. This checks a decision boundary rather than raw throughput.

Invalid support payloads deliberately avoid AI calls. The test exercises the deployed support bucket, isolation and reset. Testing shared counters across replicas requires multiple application instances.
