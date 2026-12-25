# Order support

POST /api/support/ask with a customer or admin bearer JWT and application/json.

    {"order_id":"00000000-0000-0000-0000-000000000001","question":"Why is it late?"}

Use the real order UUID. The two supported topics are current order progress and delays. Questions are limited to 500 characters. GET /api/admin/orders/{id}/delay returns the same diagnosis for operations without contacting a model. Authentication, ownership and missing orders use 401, 403 and 404.

## Data flow

The API checks the caller before routing. If GROQ_API_KEY is configured, the Groq Chat Completions API selects one of three parameterless functions. Only the question and static tool definitions go to the provider. The question may itself contain sensitive information. Do not include personal data or secrets. The backend supplies the verified caller and order ID, ignores generated prose and rejects unexpected arguments or unknown tools. An authorized read-only transaction checks ownership again and combines order state, payment, time in stage, expired offers and the Step 9 Redis snapshot.

- get_order_tracking describes order progress and includes the current tracking snapshot.
- explain_delay adds observed wait information or explicitly identifies missing evidence.

The response exposes answer, tool, mode, order_id, status, payment_status, eta_minutes, tracking and delay_reason. Coordinates are in tracking.lat and tracking.lng. ETA can be null. Mode groq means the model selected a tool. Mode local uses keyword routing with no key. Mode fallback uses local routing after a provider failure, malformed tool call or timeout. Mode ops bypasses routing. Java renders all answers from the tool result. There is no free-form chatbot or model-generated status.

## Delay categories

Classifications describe operational signals. No promised delivery time exists in this schema, so a signal cannot prove a missed promise. The thresholds below are project assumptions. Stage age uses the latest order history timestamp or creation time, in whole minutes.

| Code | Evidence |
|---|---|
| CLOSED | Delivered or cancelled |
| PAYMENT_PENDING | Payment unconfirmed |
| RIDER_OFFLINE | No fresh position for assigned rider |
| AWAITING_RIDER | Ready but unassigned, with expired offer count |
| RESTAURANT_ACCEPTANCE_WAIT | Paid and placed for at least 5 minutes since placement |
| PREPARATION_WAIT | Accepted for at least 20 minutes |
| PICKUP_WAIT | Ready for at least 10 minutes and currently assigned |
| DELIVERY_WAIT | Picked up for at least 30 minutes |
| UNKNOWN | Insufficient evidence |

## Local verification

Start Compose and Spring Boot with ENABLE_EVAL=true and the Step 6 webhook key. Run from backend with Node 22 or newer:

    node --env-file=../.env test-support.mjs

The script creates synthetic actors and one paid order on localhost and completes delivery. With a provider configured, the synthetic questions go to Groq. To check live model selection specifically, set GROQ_API_KEY and GROQ_MODEL in the ignored root .env, restart the API and run:

    node --env-file=../.env test-support.mjs --require-groq

The strict check tests two live selections, then cancels its test order. Run the longer simulator with GROQ_API_KEY empty to conserve quota. Default GROQ_MODEL is openai/gpt-oss-20b. See https://console.groq.com/docs/rate-limits for quotas. The request timeout is six seconds.

The third tool reject_out_of_scope returns a fixed answer with null tracking and status. A local English keyword filter catches common off-topic requests before provider calls (mode guardrail). This heuristic can miss unusual phrasing or reject valid questions. Authorization and server-built answers remain enforced regardless of model output.
