$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

if (-not (Test-Path -LiteralPath 'build/tests.jar')) {
    & (Join-Path $PSScriptRoot 'build.ps1')
    if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
}

try {
    $health = Invoke-RestMethod -Uri 'http://localhost:8080/health/deps' -TimeoutSec 5
}
catch {
    throw 'Gateway is not reachable at http://localhost:8080. Start Docker Compose first.'
}

if ($health.status -ne 'UP') {
    throw 'Gateway dependencies are not healthy. Check: docker compose ps'
}

$testClasspath = 'build\common.jar;build\file-analysis.jar;build\gateway.jar;build\tests.jar'
& java --add-modules jdk.httpserver,jdk.compiler -cp $testClasspath ru.vyshbuild.tests.SmokeTest
if ($LASTEXITCODE -ne 0) { throw 'End-to-end tests failed' }
