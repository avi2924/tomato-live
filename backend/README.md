# Tomato Live API

Use JDK 21, Node.js 22.9+ and Docker Desktop. Keep the root .env out of version control.
The initializer reads .env.example on a fresh clone. It also handles a previously copied
template. Run it before starting Compose. Use the Node command below or the equivalent
Windows wrapper `./backend/setup-auth.ps1`.

Run in PowerShell from the repository root.

```powershell
node scripts/setup-local.mjs
docker compose up -d --wait
Set-Location backend
.\mvnw.cmd clean test
.\mvnw.cmd spring-boot:run
```

On Linux use `sh mvnw` in place of `.\mvnw.cmd`. Maven downloads automatically. Both the integration tests and the app use the local Compose services and run pending Flyway migrations. Use a dedicated development database. The first migration creates the actors table for future JWT identities.

GET /api/health returns HTTP 200 with {"status":"UP"} when dependencies are healthy and 503 on failure. Visit http://localhost:8080/docs for Swagger UI or /v3/api-docs for OpenAPI JSON. Stop the app with Ctrl+C.

## Local settings

- Empty or absent PostgreSQL, RabbitMQ, JWT and mock webhook values receive independent
  32-byte random values encoded as hex. Existing nonempty service passwords are kept.
  Restore existing passwords before setup if you retained old Docker volumes but lost .env.
  Changing a file cannot rotate credentials stored in an initialized volume.
- The old JWT example is replaced. A different short key stops setup without changes.
  To rotate deliberately, clear JWT_SECRET, rerun setup and restart the backend.
  Previously issued tokens will then be invalid. Never publish the generated file.
- ENABLE_EVAL defaults to true for synthetic local tests. An explicit false is preserved.
  Leave GROQ_API_KEY blank for local support routing or add your own private key for Groq.
  The old dummy Groq value is cleared. Deployment uses the separate vps initializer.
- Use plain UTF-8 KEY=value lines. Environment variables in your shell can override
  these values. In particular, open a new terminal after production benchmarks.
- Run `node --test scripts/setup-local.test.mjs` from the repository root. These tests
  use temporary directories. Run the Maven tests only against disposable local data.
