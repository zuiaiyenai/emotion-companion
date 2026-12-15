param([switch]$UseExistingDataServices)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root
. "$PSScriptRoot/managed-process.ps1"
if (-not (Test-Path .artifacts/ide/dev.json)) {
    $provider = if ($env:AGENT_PROVIDER) { $env:AGENT_PROVIDER } else { 'deepseek' }
    ./scripts/prepare-ide.ps1 -BackendPort 8080 -Provider $provider -Rag:($env:RAG_ENABLED -eq 'true')
}
. ./scripts/setup.ps1
$profileData = Get-Content -Raw .artifacts/ide/dev.json | ConvertFrom-Json
$env:POSTGRES_PORT = [string]$profileData.postgresPort
$env:REDIS_PORT = [string]$profileData.redisPort
$env:BACKEND_URL = "http://127.0.0.1:$($profileData.backendPort)"
$webUrl = "http://127.0.0.1:$($profileData.webPort)"
$agentUrl = "http://127.0.0.1:$($profileData.agentPort)"
$state = Join-Path $root '.artifacts/services.json'
New-Item -ItemType Directory -Path (Split-Path $state) -Force | Out-Null
if (Test-Path $state) {
    $recorded = @(Get-Content -Raw $state | ConvertFrom-Json)
    $live = @($recorded | Where-Object {
        Get-CompanionProcess $_
    })
    if ($live.Count -eq 3) { Write-Host 'Project application processes are already running.'; return }
    if ($live.Count) { throw 'Partial session detected. Run stop-dev.ps1 before retrying.' }
    Remove-Item -LiteralPath $state
}
if (Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue | Where-Object LocalPort -in $profileData.agentPort,$profileData.backendPort,$profileData.webPort) {
    throw 'A configured application port is occupied. Check .artifacts/ide/dev.json.'
}
if (-not $UseExistingDataServices) {
    if ($profileData.database -ne 'emotion_companion') { throw 'Compose initializes emotion_companion. For an existing audit database select -UseExistingDataServices.' }
    docker compose up -d --wait
    if ($LASTEXITCODE) { throw 'Data services failed to start' }
}
if (-not (Test-Path .venv/Scripts/python.exe)) { py -3.12 -m venv .venv }
$requirements = if ($profileData.rag) { 'agent/requirements-rag.txt' } else { 'agent/requirements-test.txt' }
& ./.venv/Scripts/python.exe -m pip install -r $requirements
if ($LASTEXITCODE) { throw 'Python dependency installation failed' }
mvn -B -ntp -f backend/pom.xml package
if ($LASTEXITCODE) { throw 'Maven package failed' }
if (-not (Test-Path web/node_modules/.bin/vite.cmd)) {
    npm.cmd --prefix web ci
    if ($LASTEXITCODE) { throw 'Frontend dependency installation failed' }
}
$jar = (Get-ChildItem backend/target/*.jar | Select-Object -First 1).FullName
$services = @()
function Start-CompanionProcess($name,$exe,$arguments,$directory) {
    $out = Join-Path $root ".artifacts/$name.log"
    $err = Join-Path $root ".artifacts/$name-error.log"
    $p = Start-Process -FilePath $exe -ArgumentList $arguments -WorkingDirectory $directory -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError $err -PassThru
    # Read both fields through the same Windows process API used at stop time.
    $expected = [IO.Path]::GetFullPath($exe)
    for ($attempt=0; $attempt -lt 30; $attempt++) {
        $observed = Get-CimInstance Win32_Process -Filter ("ProcessId=" + $p.Id)
        if ($observed.ExecutablePath -eq $expected) { break }
        if ($p.HasExited) { throw "$name exited during launch; see .artifacts logs" }
        Start-Sleep -Milliseconds 100
    }
    if ($observed.ExecutablePath -ne $expected) { throw "Could not identify started $name process $($p.Id)" }
    $script:services += @{Id=$p.Id; CreationTicks=[string]$observed.CreationDate.ToUniversalTime().Ticks; Path=$expected}
    ConvertTo-Json -InputObject $script:services | Set-Content -LiteralPath $state
}
Start-CompanionProcess 'agent' "$root/.venv/Scripts/python.exe" 'dev.py' "$root/agent"
[xml]$runConfig = Get-Content -Raw -LiteralPath "$root/backend/.run/Companion Backend.run.xml"
$parameters = ($runConfig.component.configuration.option | Where-Object name -eq 'PROGRAM_PARAMETERS').value
Start-CompanionProcess 'backend' (Get-Command java.exe).Source "-jar `"$jar`" $parameters" "$root/backend"
Start-CompanionProcess 'web' (Get-Command node.exe).Source "node_modules/vite/bin/vite.js --port $($profileData.webPort) --strictPort" "$root/web"
foreach ($url in "$agentUrl/health","$env:BACKEND_URL/actuator/health/readiness",$webUrl) {
    $ready = $false
    for ($i=0; $i -lt 45; $i++) {
        try { $null = Invoke-WebRequest -UseBasicParsing $url -TimeoutSec 2; $ready=$true; break }
        catch { Start-Sleep -Seconds 1 }
    }
    if (-not $ready) { throw "Startup failed at $url. Check .artifacts logs." }
}
Write-Host $webUrl
