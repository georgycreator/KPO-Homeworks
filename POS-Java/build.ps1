$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (Test-Path 'build/classes') { Remove-Item 'build/classes' -Recurse -Force }
New-Item -ItemType Directory -Force 'build/classes' | Out-Null
$sources = Get-ChildItem 'src/main/java' -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
& javac --release 21 -Xlint:all -Werror -encoding UTF-8 -d 'build/classes' $sources
if ($LASTEXITCODE -ne 0) { throw 'Ошибка компиляции основного кода.' }
Write-Host 'Сборка завершена: build/classes'
