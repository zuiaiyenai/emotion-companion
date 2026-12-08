$root = Split-Path $PSScriptRoot -Parent
$state = Join-Path $root '.artifacts/services.json'
if (Test-Path -LiteralPath $state) {
    foreach ($record in (Get-Content -Raw $state | ConvertFrom-Json)) {
        $p = Get-Process -Id $record.Id -ErrorAction SilentlyContinue
        if ($p -and $p.Path -eq $record.Path -and $p.StartTime.ToUniversalTime().Ticks -eq ([DateTimeOffset]::Parse($record.Started)).UtcTicks) { $p.Kill(); $p.WaitForExit() }
    }
    Remove-Item -LiteralPath $state
}
Write-Host 'Application processes checked. Project data services remain available.'
