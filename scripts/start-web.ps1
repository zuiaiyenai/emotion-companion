$ErrorActionPreference='Stop'
$projectDir=Split-Path $PSScriptRoot -Parent
$settings=Get-Content -Raw "$projectDir/.artifacts/ide/dev.json" | ConvertFrom-Json
$env:BACKEND_URL="http://127.0.0.1:$($settings.backendPort)"
npm.cmd --prefix "$projectDir/web" run dev -- --host 127.0.0.1 --port $settings.webPort --strictPort
exit $LASTEXITCODE
