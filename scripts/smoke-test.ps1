param([string]$Base = 'http://127.0.0.1:8080', [switch]$Rag)
$flags = @('--base',$Base)
if ($Rag) { $flags += '--rag' }
python "$PSScriptRoot/smoke.py" @flags
if ($LASTEXITCODE) { throw 'HTTP smoke failed' }
