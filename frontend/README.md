# Tomato Live web demo

React, TypeScript, Leaflet and Vite. Use Node 22.12+ or a current LTS. Run the backend and Docker Compose dependencies first. Enable ENABLE_EVAL=true and set WEBHOOK_SECRET in the repository root .env to match Spring. Never put credentials in VITE_ variables.

Run from frontend in PowerShell

```powershell
npm ci
npm run build
npm run dev
```

Open http://127.0.0.1:5173. For another Spring port set `$env:BACKEND_URL = "http://127.0.0.1:8091"` before starting Vite.

## Smoke test

1. Pick a Bengaluru neighbourhood. Filter dishes, add two items and check the cart total.
2. Place a demo order. Guest checkout provisions evaluation actors. Optional customer registration and login use Spring JWTs. Admin login shows actor counts.
3. Keep the tab active. Watch for PLACED, ACCEPTED, READY, PICKED_UP and DELIVERED. Ask both support questions. Reopen the order from Orders.
4. For manual testing uncheck simulation promptly after checkout. Step through the restaurant and rider actions. Location pings continue every five seconds. The backend may offer to another nearby rider first. For isolated tests use a different neighbourhood or let previous riders expire for 60 seconds.
5. Try cancelling a new PLACED order before the restaurant accepts it.

## Demo boundaries

The menu, prices, ratings, neighbourhoods and initial estimates are sample data. One kitchen per checkout. Order status, assignment, tracking ETA and support responses come from Spring. The dotted line is illustrative. Movement is simulated and accelerated. Blue marks the rider. Map tiles require internet. Tiles © OpenStreetMap contributors. Food photos from Unsplash, with source URL https://images.unsplash.com/photo- followed by the filename in public without .jpg.

The current tab holds demo tokens, order references and cart in sessionStorage. Closing it ends simulation. Use one active checkout at a time in an isolated local test environment. Evaluation actors and orders persist in PostgreSQL.

The loopback Vite dev server proxies /api/ and signs mock payment events at /demo-pay after verifying ownership and reading the order total. This is local test infrastructure only. A static dist build alone cannot sign payments. Before hosting, provide a server-side test payment endpoint and configure API and SSE routing. Never expose the development server publicly.
