$root = Split-Path $PSScriptRoot -Parent
. "$root/scripts/setup.ps1"
$pgPort = 55432
$dbName = 'emotion_companion'
if (Test-Path "$root/.artifacts/ide/dev.json") {
    $selected = Get-Content -Raw "$root/.artifacts/ide/dev.json" | ConvertFrom-Json
    $pgPort = $selected.postgresPort
    $dbName = $selected.database
}
$env:KNOWLEDGE_READ_DSN = "postgresql://companion_retriever:$([Uri]::EscapeDataString($env:KNOWLEDGE_PASSWORD))@127.0.0.1:$pgPort/$dbName"
Push-Location "$root/agent"
try {
    & "$root/.venv/Scripts/python.exe" -m pip install -r requirements-rag.txt
    if ($LASTEXITCODE) { throw 'RAG dependency installation failed' }
    $env:KNOWLEDGE_WRITE_DSN = "postgresql://companion:$([Uri]::EscapeDataString($env:POSTGRES_PASSWORD))@127.0.0.1:$pgPort/$dbName"
    & "$root/.venv/Scripts/python.exe" -m companion_agent.seed_knowledge
    if ($LASTEXITCODE) { throw 'Knowledge import failed' }
} finally { Remove-Item Env:KNOWLEDGE_WRITE_DSN -ErrorAction SilentlyContinue; Pop-Location }
