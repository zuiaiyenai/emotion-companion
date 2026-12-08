$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root
. ./scripts/setup.ps1
$state = Join-Path $root '.artifacts/services.json'
New-Item -ItemType Directory -Path (Split-Path $state) -Force | Out-Null
if (Test-Path $state) {
    $recorded = @(Get-Content -Raw $state | ConvertFrom-Json)
    $live = @($recorded | Where-Object {
        $proc = Get-Process -Id $_.Id -ErrorAction SilentlyContinue
        $proc -and $proc.Path -eq $_.Path -and $proc.StartTime.ToUniversalTime().Ticks -eq ([DateTimeOffset]::Parse($_.Started)).UtcTicks
    })
    if ($live.Count -eq 3) { Write-Host 'Already started: http://127.0.0.1:5173'; return }
    if ($live.Count) { throw 'Partial session detected. Run stop-dev.ps1 before retrying.' }
    Remove-Item -LiteralPath $state
}
if (Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue | Where-Object LocalPort -in 8010,8080,5173) {
    throw 'An application port is occupied. Check 8010, 8080 and 5173.'
}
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
$externalSettings = @{}
foreach ($name in 'SPRING_CONFIG_ADDITIONAL_LOCATION','SPRING_PROFILES_ACTIVE','MANAGEMENT_SERVER_PORT') {
    $externalSettings[$name] = [Environment]::GetEnvironmentVariable($name,'Process')
    [Environment]::SetEnvironmentVariable($name,$null,'Process')
}
try {
    Start-CompanionProcess 'backend' (Get-Command java.exe).Source "-jar `"$jar`" --server.port=8080" "$root/backend"
} finally {
    foreach ($name in $externalSettings.Keys) { [Environment]::SetEnvironmentVariable($name,$externalSettings[$name],'Process') }
}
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
