$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
& ./build.ps1
if ($LASTEXITCODE -ne 0) { throw 'Ошибка сборки.' }
& java '-Dfile.encoding=UTF-8' '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -cp 'build/classes' ru.hse.pos.Main --demo
if ($LASTEXITCODE -ne 0) { throw 'Демонстрация завершилась с ошибкой.' }
