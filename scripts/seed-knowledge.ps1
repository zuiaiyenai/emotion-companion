$root = Split-Path $PSScriptRoot -Parent
. "$root/scripts/setup.ps1"
Push-Location "$root/agent"
try {
    & "$root/.venv/Scripts/python.exe" -m pip install -r requirements-rag.txt
    if ($LASTEXITCODE) { throw 'RAG dependency installation failed' }
    $env:KNOWLEDGE_WRITE_DSN = "postgresql://companion:$([Uri]::EscapeDataString($env:POSTGRES_PASSWORD))@127.0.0.1:55432/emotion_companion"
    & "$root/.venv/Scripts/python.exe" -m companion_agent.seed_knowledge
    if ($LASTEXITCODE) { throw 'Knowledge import failed' }
} finally { Remove-Item Env:KNOWLEDGE_WRITE_DSN -ErrorAction SilentlyContinue; Pop-Location }
