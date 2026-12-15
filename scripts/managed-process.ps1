function Get-CompanionProcess($record) {
    if ($record.CreationTicks) {
        $observed = Get-CimInstance Win32_Process -Filter ("ProcessId=" + [int]$record.Id)
        if ($observed -and $observed.ExecutablePath -eq $record.Path -and
            $observed.CreationDate.ToUniversalTime().Ticks -eq [long]$record.CreationTicks) {
            Get-Process -Id $record.Id -ErrorAction SilentlyContinue
        }
        return
    }
    $process = Get-Process -Id $record.Id -ErrorAction SilentlyContinue
    if (-not $process -or $process.Path -ne $record.Path) { return }
    # Older records stored ISO dates, which recent PowerShell versions deserialize as DateTime.
    $ticks = if ($record.StartedTicks) { [long]$record.StartedTicks } else { ([DateTimeOffset]$record.Started).UtcTicks }
    if ($process.StartTime.ToUniversalTime().Ticks -eq $ticks) { $process }
}
