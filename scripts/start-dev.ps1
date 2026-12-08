$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root
. ./scripts/setup.ps1
$state = Join-Path $root '.artifacts/services.json'
New-Item -ItemType Directory -Path (Split-Path $state) -Force | Out-Null
if (Test-Path $state) { throw 'A development session is recorded. Use stop-dev.ps1 before restarting.' }
docker compose up -d --wait
if ($LASTEXITCODE) { throw 'Data services failed to start' }
if (-not (Test-Path .venv/Scripts/python.exe)) { py -3.12 -m venv .venv }
& ./.venv/Scripts/python.exe -m pip install -r agent/requirements-test.txt
if ($LASTEXITCODE) { throw 'Python dependency installation failed' }
mvn -B -ntp -f backend/pom.xml package
if ($LASTEXITCODE) { throw 'Maven package failed' }
npm.cmd --prefix web ci
if ($LASTEXITCODE) { throw 'Frontend dependency installation failed' }
$jar = (Get-ChildItem backend/target/*.jar | Select-Object -First 1).FullName
$services = @()
function Start-CompanionProcess($name,$exe,$arguments,$directory) {
    $out = Join-Path $root ".artifacts/$name.log"
    $err = Join-Path $root ".artifacts/$name-error.log"
    $p = Start-Process -FilePath $exe -ArgumentList $arguments -WorkingDirectory $directory -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError $err -PassThru
    $script:services += @{Id=$p.Id; Started=$p.StartTime.ToUniversalTime().ToString('o'); Path=$p.Path}
    ConvertTo-Json -InputObject $script:services | Set-Content -LiteralPath $state
}
Start-CompanionProcess 'agent' "$root/.venv/Scripts/python.exe" '-m uvicorn companion_agent.main:app --host 127.0.0.1 --port 8010' "$root/agent"
Start-CompanionProcess 'backend' (Get-Command java.exe).Source "-jar `"$jar`"" "$root/backend"
Start-CompanionProcess 'web' (Get-Command node.exe).Source 'node_modules/vite/bin/vite.js --strictPort' "$root/web"
foreach ($url in 'http://127.0.0.1:8010/health','http://127.0.0.1:8080/health','http://127.0.0.1:5173') {
    $ready = $false
    for ($i=0; $i -lt 45; $i++) {
        try { $null = Invoke-WebRequest -UseBasicParsing $url -TimeoutSec 2; $ready=$true; break }
        catch { Start-Sleep -Seconds 1 }
    }
    if (-not $ready) { throw "Startup failed at $url. Check .artifacts logs." }
}
Write-Host 'http://127.0.0.1:5173'
