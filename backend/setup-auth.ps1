$ErrorActionPreference = 'Stop'
$setup = Join-Path $PSScriptRoot '../scripts/setup-local.mjs'
& node $setup
if ($LASTEXITCODE -ne 0) { throw 'Local setup failed. Check the message above.' }
