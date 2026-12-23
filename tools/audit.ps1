# Store only redacted summaries under security/. Local raw output stays in .work.
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
Push-Location $repo
try {
    New-Item -ItemType Directory -Force -Path .work | Out-Null
    $env:PYTHONUTF8 = '1'
    & .\.venv\Scripts\python.exe -m bandit -r backend/server backend/handbook backend/scripts -f json -o .work/bandit.json
    if ($LASTEXITCODE -gt 1) { throw 'Bandit failed' }
    & .\.venv\Scripts\detect-secrets.exe scan --no-verify --exclude-files '\.(pdf|png|jar|otf)$' | Out-File .work/secrets.json -Encoding utf8
    if ($LASTEXITCODE -ne 0) { throw 'Secret scan failed' }
    & .\.venv\Scripts\python.exe -m pip_audit --disable-pip --no-deps -r backend/requirements.lock -f json -o .work/pip-after.json
    if ($LASTEXITCODE -gt 1) { throw 'Python audit failed' }
    npm.cmd --prefix backend/frontend audit --json --registry=https://registry.npmjs.org/ | Out-File -Encoding utf8 .work/npm-after.json
    if (-not (Get-Content .work/npm-after.json -Raw -Encoding utf8 | ConvertFrom-Json).metadata) { throw 'npm audit failed' }
    Set-Location backend
    & ..\.venv\Scripts\python.exe -m unittest tests.test_prompt_boundary -v *> ..\.work\injection.log
    if ($LASTEXITCODE -ne 0) { throw 'Prompt boundary test failed' }
    Set-Location $repo
    & .\.venv\Scripts\python.exe tools/evidence.py --security-only
    if ($LASTEXITCODE -ne 0) { throw 'Report generation failed' }
} finally { Pop-Location }
