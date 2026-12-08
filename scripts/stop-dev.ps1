$root = Split-Path $PSScriptRoot -Parent
. "$PSScriptRoot/managed-process.ps1"
$state = Join-Path $root '.artifacts/services.json'
if (Test-Path -LiteralPath $state) {
    foreach ($record in (Get-Content -Raw $state | ConvertFrom-Json)) {
        $p = Get-CompanionProcess $record
        if ($p) {
            # The Windows venv launcher has a separate Python worker process.
            taskkill.exe /PID $p.Id /T /F | Out-Null
            if ($LASTEXITCODE -and -not $p.HasExited) { throw "Could not stop project process $($p.Id)" }
            $p.WaitForExit()
        }
    }
    Remove-Item -LiteralPath $state
}
Write-Host 'Application processes checked. Project data services remain available.'
