# Tomato Live on Ubuntu 24.04

Use a fresh VPS with a stable public IPv4. Allow TCP 80 and 443 publicly and SSH only from your IP in the provider firewall. Keep database, cache, AMQP and management ports closed. Create a free DuckDNS subdomain pointing to the IPv4 or use your own DNS A record. Keep DNS active through January 31, 2027. Verify the address before launch. Never publish the DuckDNS token.

## Apply the incremental ZIP in Windows PowerShell

Start on a clean checkout. Stop if any command fails. Use the existing local development .env for the tests and separate server secrets. Docker Desktop and Java 21 must be running or available.

~~~powershell
Set-Location C:\Project\tomato-live
git switch main
git pull --ff-only
git switch -c deploy/india-vps
Expand-Archive "$HOME\Downloads\tomato-india-vps.zip" -DestinationPath . -Force
docker compose up -d
docker compose ps
# Wait for dependencies to be ready
Push-Location backend
.\mvnw.cmd clean verify
Pop-Location
git add -- vps backend/src/main/java/com/tomato/live/HealthController.java backend/src/main/java/com/tomato/live/auth/SecurityConfig.java backend/src/test/java/com/tomato/live/BackendTest.java backend/test-tracking.mjs
git diff --cached --stat
git commit -m "Deploy contest API behind Caddy on a single VPS and test public routes"
git push -u origin deploy/india-vps
~~~

PR description — Add a dedicated Compose deployment with persistent data, automatic HTTPS and isolated service ports. Redirect the root to Swagger and extend the integration test to check the public evaluation contract and tracking through the proxy. Local Compose stays unchanged.

## Upload from PowerShell

Assumes root SSH access. Verify the host fingerprint using the provider console. If given a sudo account, upload to its home directory and use sudo for privileged operations.

~~~powershell
$ip = Read-Host 'VPS IPv4'
$site = Read-Host 'DNS hostname only'
Resolve-DnsName $site -Type A
$server = "root@$ip"
ssh $server 'mkdir -p /opt/tomato'
scp .\vps\compose.yaml .\vps\init.sh "${server}:/opt/tomato/"
$jar = Get-Item .\backend\target\tomato-live-*.jar
scp $jar.FullName "${server}:/opt/tomato/api.jar.new"
ssh $server
~~~

## In the VPS SSH terminal

On fresh Ubuntu 24.04 with universe enabled, run the following. Skip package installation if Docker Engine and Compose v2 are already installed. Enter the exact webhook value from the brief and your Groq key at the hidden prompts. Keep .env private and backed up securely.

~~~bash
apt-get update
apt-get install -y docker.io docker-compose-v2 openssl
systemctl enable --now docker
cd /opt/tomato
sed -i 's/\r$//' init.sh
bash init.sh
chmod 644 api.jar.new
mv api.jar.new api.jar
docker compose config -q && docker compose up -d
docker compose ps
docker compose logs --tail 30 gateway
exit
~~~

For updates upload the new JAR as api.jar.new, repeat chmod and mv and run docker compose up -d --force-recreate api in /opt/tomato. Preserve the original .env and volumes. Never run down -v on the VPS.

## Verify in the same PowerShell window

Wait for startup and certificate issuance. This creates disposable contest records. The test uses your local webhook value, which must match the VPS. Use the hidden prompt below if your local development value differs.

~~~powershell
$env:TOMATO_API_URL = "https://$site"
Invoke-RestMethod "$env:TOMATO_API_URL/api/health"
$hidden = Read-Host 'Contest webhook secret' -AsSecureString
$env:WEBHOOK_SECRET = [System.Net.NetworkCredential]::new('', $hidden).Password
try {
  node .\backend\test-tracking.mjs --require-groq
  if ($LASTEXITCODE -ne 0) { throw 'Public test failed' }
} finally {
  Remove-Item Env:WEBHOOK_SECRET
}
~~~

Open the HTTPS origin in incognito and check /docs and Try it out. Submit the HTTPS origin without /docs. Verify the full 300-order simulator separately before submission. Monitor /api/health, disk usage and renewal. Back up PostgreSQL off-host. This single machine is a single point of failure. Docker restart policies cover process exits and host reboots. They cannot recover a lost disk or a provider outage.

Caddy forwards HTTPS requests to Spring and streams SSE. Only Caddy publishes application ports. Spring handles forwarded headers and runs the asynchronous worker. Persistent volumes retain PostgreSQL, Redis, RabbitMQ and TLS state. Evaluation actor creation is public and the contest webhook secret is shared. Use synthetic data only, monitor resource use and disable ENABLE_EVAL after judging.
