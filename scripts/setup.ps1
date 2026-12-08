$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$file = Join-Path $root '.env'
$keys = @('POSTGRES_PASSWORD', 'KNOWLEDGE_PASSWORD', 'REDIS_PASSWORD', 'AGENT_TOKEN')
if (-not (Test-Path -LiteralPath $file)) {
    $lines = foreach ($key in $keys) { "$key=$([guid]::NewGuid().ToString('N'))$([guid]::NewGuid().ToString('N'))" }
    $stream = [IO.File]::Open($file, [IO.FileMode]::CreateNew)
    try {
        $bytes = [Text.Encoding]::UTF8.GetBytes(($lines -join "`n") + "`n")
        $stream.Write($bytes, 0, $bytes.Length)
    } finally { $stream.Dispose() }
}
foreach ($line in (Get-Content -LiteralPath $file)) {
    if ($line -match '^([A-Z_]+)=(.+)$' -and $matches[1] -in $keys) {
        [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process')
    }
}
foreach ($key in $keys) {
    if (-not [Environment]::GetEnvironmentVariable($key)) { throw "Missing $key in .env" }
}
$readPassword = [Uri]::EscapeDataString($env:KNOWLEDGE_PASSWORD)
$env:KNOWLEDGE_READ_DSN = "postgresql://companion_retriever:$readPassword@127.0.0.1:55432/emotion_companion"
Write-Host 'Project credentials loaded for this terminal.'
