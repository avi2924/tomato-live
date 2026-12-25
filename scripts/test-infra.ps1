$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $sql = docker compose exec -T postgres psql -U tomato -d tomato -Atc 'SELECT 1'
    if ($LASTEXITCODE -ne 0 -or $sql -ne '1') { throw 'PostgreSQL query failed' }
    Write-Host 'PASS PostgreSQL SELECT 1'
    $ping = docker compose exec -T redis redis-cli ping
    if ($LASTEXITCODE -ne 0 -or $ping -ne 'PONG') { throw 'Redis ping failed' }
    Write-Host 'PASS Redis PONG'
    docker compose exec -T rabbitmq rabbitmq-diagnostics -q check_port_connectivity
    if ($LASTEXITCODE -ne 0) { throw 'RabbitMQ listener check failed' }
    Write-Host 'PASS RabbitMQ listeners'
} finally {
    Pop-Location
}
