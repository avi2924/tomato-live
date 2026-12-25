# Order API

Run the Compose services and use the Step 4 JWT setup. Run `./mvnw test` or `.\mvnw.cmd test` from backend against a development database. Race tests create committed fixtures and delete their own records after testing.

POST /api/orders requires a customer bearer token and an Idempotency-Key of 1–128 characters. Example body

```json
{
  "restaurant_id": "00000000-0000-0000-0000-000000000001",
  "delivery": {"lat": 12.975, "lng": 77.6},
  "items": [{"name":"Rice","price":125.50,"quantity":2}]
}
```

Use a real restaurant UUID from the evaluation hook. Delivery is optional. Until a menu exists the API accepts caller-supplied prices or a positive total on its own. Amounts use decimal currency units with up to two fractional digits. A supplied total must match the sum of any items. Production pricing requires a trusted catalog.

Initial creation returns 201. The same customer and key with equivalent parsed order fields returns 200 and the current order. Changed fields return 409. PostgreSQL enforces uniqueness and compares parsed requests as JSONB.

GET /api/orders/{id} permits the customer, restaurant, assigned rider or admin. POST /api/orders/{id}/status takes e.g. {"status":"CANCELLED"}. PostgreSQL locks the order before validating the transition and writing history in the same transaction.

| From | To | Who |
|---|---|---|
| PLACED | ACCEPTED | Restaurant after payment |
| ACCEPTED | READY | Restaurant |
| READY | PICKED_UP | Assigned rider |
| PICKED_UP | DELIVERED | Assigned rider |
| PLACED | CANCELLED | Customer or admin |
| ACCEPTED | CANCELLED | Restaurant or admin |
| READY | CANCELLED | Admin |

The API has no payment or assignment override. Tests simulate those two dependencies with database fixtures until their modules are added. Cancellation only changes the order state. Refunds and dispatch cleanup are outside this checkpoint.
