# From the project root after installing the development dependencies.
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
Push-Location $repo
try {
    $env:PYTHONUTF8='1'
    New-Item -ItemType Directory -Force -Path .work | Out-Null
    & .\.venv\Scripts\python.exe tools/check_contract.py
    if ($LASTEXITCODE) { throw 'Contract check failed' }
    Set-Location backend
    & ..\.venv\Scripts\python.exe -m coverage run --branch --source=server,handbook -m unittest discover -s tests -v *> ..\.work\tests.log
    Get-Content ..\.work\tests.log -Tail 6
    if ($LASTEXITCODE) { throw 'See .work/tests.log' }
    & ..\.venv\Scripts\python.exe -m coverage json -o ..\.work\coverage.json
    if ($LASTEXITCODE) { throw 'Coverage export failed' }
    & ..\.venv\Scripts\python.exe scripts/eval_suite.py --output ../.work/eval.json
    if ($LASTEXITCODE) { throw 'Offline evaluation failed' }
    npm.cmd --prefix frontend run build
    if ($LASTEXITCODE) { throw 'Web build failed' }
    & ..\.venv\Scripts\python.exe -m scripts.web_smoke
    if ($LASTEXITCODE) { throw 'Web acceptance failed' }
    Set-Location $repo
    & .\mobile\build.ps1 :core:jvmTest :app:testDebugUnitTest :app:assembleDebug
    if ($LASTEXITCODE) { throw 'Mobile build or JVM test failed' }
} finally { Pop-Location }
