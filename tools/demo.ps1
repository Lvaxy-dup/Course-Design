# Local demo setup. Does not replace existing materials, create accounts or add model keys.
param([switch]$CheckOnly)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
Push-Location $root
try {
    if (!(Test-Path .venv\Scripts\python.exe)) {
        python -m venv .venv
        if ($LASTEXITCODE) { throw 'Install Python 3.13 with venv support' }
    }
    $py = (Resolve-Path .venv\Scripts\python.exe).Path
    & $py -m pip install -r backend/requirements-dev.txt
    if ($LASTEXITCODE) { throw 'Python setup failed' }
    npm.cmd --prefix backend/frontend ci --no-audit --no-fund
    if ($LASTEXITCODE) { throw 'Frontend setup failed' }
    Set-Location backend
    if (!(Test-Path -LiteralPath knowledge)) {
        & $py -m scripts.demo_snapshot
        if ($LASTEXITCODE) { throw 'Demo initialization failed' }
    }
    & $py -m unittest tests.test_course_snapshot tests.test_demo_snapshot
    if ($LASTEXITCODE) { throw 'Invalid snapshot. Existing files were preserved.' }
    if (!$CheckOnly) { & .\scripts\dev.ps1 }
} finally { Pop-Location }
