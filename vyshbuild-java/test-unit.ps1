$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

& (Join-Path $PSScriptRoot 'build.ps1')
if ($LASTEXITCODE -ne 0) { throw 'Build failed' }

$testClasspath = 'build\common.jar;build\file-analysis.jar;build\gateway.jar;build\tests.jar'
& java --add-modules jdk.httpserver,jdk.compiler -cp $testClasspath ru.vyshbuild.tests.ProjectTests
if ($LASTEXITCODE -ne 0) { throw 'Unit/regression tests failed' }
