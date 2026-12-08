$root = Split-Path $PSScriptRoot -Parent
Push-Location $root
try {
    mvn -B -ntp -f backend/pom.xml clean package
    if ($LASTEXITCODE) { throw 'Java tests failed' }
    Push-Location agent
    try {
        & "$root/.venv/Scripts/python.exe" -m pytest -q
        if ($LASTEXITCODE) { throw 'Python tests failed' }
    } finally { Pop-Location }
    foreach ($task in 'lint','test','build','e2e') {
        npm.cmd --prefix web run $task
        if ($LASTEXITCODE) { throw "Frontend $task failed" }
    }
    & "$PSScriptRoot/smoke-test.ps1"
} finally { Pop-Location }
