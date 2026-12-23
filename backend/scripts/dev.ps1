param([int]$BackendPort = 8010, [int]$FrontendPort = 5173)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
foreach ($port in @($BackendPort, $FrontendPort)) {
    if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
        throw "Port $port is already occupied. Stop your existing project instance or select another port."
    }
}
if ($BackendPort -ne 8010) { throw 'Update the Vite /api proxy before changing the backend port.' }
if ($FrontendPort -ne 5173) { throw 'Update ALLOWED_ORIGINS before changing the frontend port.' }
$runtime = Join-Path $root '.runtime'
New-Item -ItemType Directory -Path $runtime -Force | Out-Null
$venvPython = Join-Path (Split-Path $root -Parent) '.venv/Scripts/python.exe'
$python = if (Test-Path -LiteralPath $venvPython) { $venvPython } else { (Get-Command python).Source }
$node = (Get-Command node).Source
$backend = Start-Process -FilePath $python -ArgumentList '-m','uvicorn','server.app:create_app','--factory','--host','127.0.0.1','--port',"$BackendPort",'--no-access-log' -WorkingDirectory $root -WindowStyle Hidden -RedirectStandardOutput (Join-Path $runtime 'backend.log') -RedirectStandardError (Join-Path $runtime 'backend-error.log') -PassThru
$frontend = Start-Process -FilePath $node -ArgumentList 'node_modules/vite/bin/vite.js','--host','127.0.0.1','--port',"$FrontendPort" -WorkingDirectory (Join-Path $root 'frontend') -WindowStyle Hidden -RedirectStandardOutput (Join-Path $runtime 'frontend.log') -RedirectStandardError (Join-Path $runtime 'frontend-error.log') -PassThru
[pscustomobject]@{ BackendPid = $backend.Id; FrontendPid = $frontend.Id; Frontend = "http://127.0.0.1:$FrontendPort"; Backend = "http://127.0.0.1:$BackendPort" } | ConvertTo-Json
