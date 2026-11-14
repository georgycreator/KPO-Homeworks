$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
& ./build.ps1
if ($LASTEXITCODE -ne 0) { throw 'Ошибка сборки.' }
if (Test-Path 'build/test-classes') { Remove-Item 'build/test-classes' -Recurse -Force }
New-Item -ItemType Directory -Force 'build/test-classes' | Out-Null
$tests = Get-ChildItem 'src/test/java' -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
& javac --release 21 -Xlint:all -Werror -encoding UTF-8 -cp 'build/classes' -d 'build/test-classes' $tests
if ($LASTEXITCODE -ne 0) { throw 'Ошибка компиляции тестов.' }
& java '-Dfile.encoding=UTF-8' '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -ea -cp 'build/classes;build/test-classes' ru.hse.pos.tests.TestRunner
if ($LASTEXITCODE -ne 0) { throw 'Тесты завершились с ошибкой.' }
