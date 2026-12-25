# Tomato Live API

Use JDK 21 and start Docker Desktop. From the repository root, copy .env.example to .env once if needed. Keep .env out of version control.

Run in PowerShell from the repository root.

```powershell
docker compose up -d --wait
Set-Location backend
.\mvnw.cmd clean test
.\mvnw.cmd spring-boot:run
```

On Linux use `sh mvnw` in place of `.\mvnw.cmd`. Maven downloads automatically. Both the integration tests and the app use the local Compose services and run pending Flyway migrations. Use a dedicated development database. The first migration creates the actors table for future JWT identities.

GET /api/health returns HTTP 200 with {"status":"UP"} when dependencies are healthy and 503 on failure. Visit http://localhost:8080/docs for Swagger UI or /v3/api-docs for OpenAPI JSON. Stop the app with Ctrl+C.
