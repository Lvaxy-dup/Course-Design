$ErrorActionPreference = 'Stop'
$projectDir = Split-Path $PSScriptRoot -Parent
$coverageDir = Join-Path $projectDir '.work\jacoco'
New-Item -ItemType Directory -Force -Path $coverageDir | Out-Null
$jdkRoot = if ($env:COURSETABLE_JDK) { $env:COURSETABLE_JDK } else { Join-Path $env:USERPROFILE '.jdks\jbr-21.0.11' }
$version = '0.8.13'
foreach ($kind in 'agent','cli') {
    $classifier = if ($kind -eq 'agent') {'runtime'} else {'nodeps'}
    $jar = Join-Path $coverageDir "$kind.jar"
    $uri = "https://repo.maven.apache.org/maven2/org/jacoco/org.jacoco.$kind/$version/org.jacoco.$kind-$version-$classifier.jar"
    if (-not (Test-Path -LiteralPath $jar)) {
        Invoke-WebRequest -UseBasicParsing -Uri $uri -OutFile $jar -TimeoutSec 35
    }
    $expected = (Invoke-RestMethod -Uri "$uri.sha1" -TimeoutSec 25).Trim()
    if ((Get-FileHash $jar -Algorithm SHA1).Hash -ne $expected) { throw "Maven checksum mismatch for $kind" }
}
Push-Location $projectDir
try {
    & .\mobile\build.ps1 --console=plain --max-workers=3 --offline --no-build-cache -I "$PSScriptRoot\coverage.init.gradle" "-PcoverageDir=$coverageDir" :core:jvmTest :app:testDebugUnitTest
    if ($LASTEXITCODE -ne 0) { throw 'JVM tests failed' }
    foreach ($mod in 'app','core') {
        $classes = if ($mod -eq 'app') {'mobile\app\build\tmp\kotlin-classes\debug'} else {'mobile\core\build\classes\kotlin\jvm\main'}
        & "$jdkRoot\bin\java.exe" -jar "$coverageDir\cli.jar" report "$coverageDir\$mod.exec" --classfiles $classes --xml "$coverageDir\$mod.xml"
        if ($LASTEXITCODE -ne 0) { throw "JaCoCo reporting failed for $mod" }
    }
} finally { Pop-Location }
