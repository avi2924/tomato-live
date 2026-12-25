# Payment confirmation

Set WEBHOOK_SECRET in the ignored repository-root .env and in the deployment's secret settings. Use the evaluator's shared key only on isolated test instances. A blank or absent key disables processing (503). JWT authentication remains in place for order endpoints.

POST /api/payments/webhook with Content-Type application/json. Example payload

    {"id":"evt-123","type":"payment.succeeded","data":{"order_id":"11111111-1111-4111-8111-111111111111","amount":125.50}}

Use the exact same currency units as orders.total. X-Signature must contain t=<Unix seconds>,v1=<hex HMAC-SHA256>. The signed bytes are the ASCII timestamp, a period, then the unmodified request body. The server accepts up to 300 seconds of clock skew in either direction.

| HTTP | Meaning |
|---|---|
| 200 | Payment recorded. Order remains PLACED until its restaurant accepts it. |
| 400 | Invalid event, unsupported type, or incorrect amount |
| 401 | Invalid signature or timestamp |
| 404 | Unknown order |
| 409 | Duplicate event, already paid or order no longer payable |
| 503 | Webhook key missing |

The transaction locks the order using SELECT FOR UPDATE, checks eligibility and amount, inserts the event and marks the order PAID. Unique event and order IDs prevent double processing. Replay returns 409 without a second payment. This mock provider supports a single successful payment per order. Refunds are outside this feature.

From backend start the application with Compose dependencies up and ENABLE_EVAL=true. In a second terminal run `node --env-file=../.env test-payment.mjs` using Node 22 or newer. This creates a test customer, restaurant, order and payment on localhost and leaves the order ACCEPTED for inspection. The script sends no secrets to external services.
