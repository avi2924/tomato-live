$ErrorActionPreference = 'Stop'
$file = (Resolve-Path (Join-Path $PSScriptRoot '../.env')).Path
$content = [IO.File]::ReadAllText($file)
$extra = ''
if ($content -notmatch '(?m)^JWT_SECRET=') {
    $bytes = New-Object byte[] 48
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $extra += "`r`nJWT_SECRET=" + [Convert]::ToBase64String($bytes)
}
if ($content -notmatch '(?m)^ENABLE_EVAL=') {
    $extra += "`r`nENABLE_EVAL=true"
}
if ($extra) { [IO.File]::AppendAllText($file, $extra + "`r`n") }
Write-Host 'Auth setup complete. Existing settings preserved. Only enable evaluation for testing.'
