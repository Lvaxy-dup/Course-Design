# Windows 对应 build.sh：固定 JDK 21，复用已有 Gradle 缓存。
$ErrorActionPreference = 'Stop'
$taskJdkPath = if ($env:COURSETABLE_JDK) { $env:COURSETABLE_JDK } else { Join-Path $env:USERPROFILE '.jdks\jbr-21.0.11' }
if (-not (Test-Path -LiteralPath (Join-Path $taskJdkPath 'bin\java.exe'))) {
    throw '找不到 JDK 21，请通过 COURSETABLE_JDK 指定安装目录。'
}
$env:JAVA_HOME = $taskJdkPath
if (-not $env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME = Join-Path $env:USERPROFILE '.gradle' }
if (-not $env:ANDROID_HOME -and (Test-Path -LiteralPath 'D:\SDK')) { $env:ANDROID_HOME = 'D:\SDK' }
if (-not $env:COURSETABLE_PYTHON) {
    $taskPythonCommand = Get-Command python.exe -ErrorAction SilentlyContinue
    if ($taskPythonCommand) { $env:COURSETABLE_PYTHON = $taskPythonCommand.Source }
}
Push-Location $PSScriptRoot
try {
    & (Join-Path $PSScriptRoot 'gradlew.bat') @args
    exit $LASTEXITCODE
} finally { Pop-Location }
