# Authentication

From the repository root run `node scripts/setup-local.mjs` or `.\backend\setup-auth.ps1` for local development. See [local settings](README.md#local-settings) for key generation and upgrades. For normal deployments supply a random JWT_SECRET (at least 32 bytes) and leave ENABLE_EVAL false. The public seed endpoint is intended only for an isolated evaluator instance.

Run .\mvnw.cmd test then .\mvnw.cmd spring-boot:run with Compose running. The tests set their own keys and roll back actor inserts. Use /docs to try the endpoints. Paste the raw JWT into Authorize. Bearer tokens expire after 24 hours. Changing a role requires a new login and old tokens keep their claims until expiry.

POST /api/auth/register and /api/auth/login accept {"email":"person@example.org","password":"example123"}. Use a unique password (8 or more characters, at most 72 UTF-8 bytes). Public registration creates customers only. GET /api/auth/me returns the authenticated ID and role. GET /api/admin/counts requires ADMIN. To provision a trusted admin in local development, register your own account, then update that exact actor ID in PostgreSQL and log in again.

    UPDATE actors SET role='ADMIN' WHERE id='<your own registered UUID>';

POST /api/eval/actors accepts {"riders":100,"restaurants":1,"customers":1,"near":{"lat":12,"lng":77},"rider_capacity":2}. The returned tokens work directly with /api/auth/me. Seed coordinates are initial positions, not live GPS updates.
