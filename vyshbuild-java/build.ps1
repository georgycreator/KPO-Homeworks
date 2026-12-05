$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

# Capture java -version through .NET Process instead of PowerShell's native
# stderr redirection. Windows PowerShell 5.1 can turn stderr into a
# NativeCommandError when ErrorActionPreference is Stop.
$javaCommand = Get-Command -Name 'java' -CommandType Application -ErrorAction SilentlyContinue
$javacCommand = Get-Command -Name 'javac' -CommandType Application -ErrorAction SilentlyContinue
$jarCommand = Get-Command -Name 'jar' -CommandType Application -ErrorAction SilentlyContinue

if ($null -eq $javaCommand -or $null -eq $javacCommand -or $null -eq $jarCommand) {
    throw 'A full JDK 21 or newer is required. Make sure java.exe, javac.exe and jar.exe are available on PATH.'
}

$versionStartInfo = New-Object System.Diagnostics.ProcessStartInfo
$versionStartInfo.FileName = $javaCommand.Source
$versionStartInfo.Arguments = '-version'
$versionStartInfo.UseShellExecute = $false
$versionStartInfo.RedirectStandardOutput = $true
$versionStartInfo.RedirectStandardError = $true
$versionStartInfo.CreateNoWindow = $true

$versionProcess = New-Object System.Diagnostics.Process
$versionProcess.StartInfo = $versionStartInfo
try {
    [void]$versionProcess.Start()
    $versionStdOut = $versionProcess.StandardOutput.ReadToEnd()
    $versionStdErr = $versionProcess.StandardError.ReadToEnd()
    $versionProcess.WaitForExit()
    $javaVersionText = ($versionStdOut + "`n" + $versionStdErr).Trim()
    if ($versionProcess.ExitCode -ne 0) {
        throw "Could not determine Java version: $javaVersionText"
    }
}
finally {
    $versionProcess.Dispose()
}

$javaVersionMatch = [regex]::Match($javaVersionText, '(?:version\s+"?|openjdk\s+)(\d+)')
if (-not $javaVersionMatch.Success -or [int]$javaVersionMatch.Groups[1].Value -lt 21) {
    throw "JDK 21 or newer is required. Detected version: $javaVersionText"
}

if (Test-Path -LiteralPath 'build') {
    Remove-Item -LiteralPath 'build' -Recurse -Force
}

$outputDirectories = @(
    'build/common',
    'build/file-store',
    'build/file-analysis',
    'build/gateway',
    'build/tests'
)
New-Item -ItemType Directory -Force -Path $outputDirectories | Out-Null

function Compile-Module {
    param(
        [Parameter(Mandatory = $true)]
        [string] $SourceDir,
        [Parameter(Mandatory = $true)]
        [string] $OutputDir,
        [string] $Classpath = ''
    )

    $sourceFiles = @(
        Get-ChildItem -LiteralPath $SourceDir -Recurse -File -Filter '*.java' |
            ForEach-Object { $_.FullName }
    )

    if ($sourceFiles.Count -eq 0) {
        throw ("No Java source files found in {0}" -f $SourceDir)
    }

    $javacArguments = @(
        '--release', '21',
        '--add-modules', 'jdk.httpserver,jdk.compiler',
        '-encoding', 'UTF-8',
        '-d', $OutputDir
    )

    if (-not [string]::IsNullOrWhiteSpace($Classpath)) {
        $javacArguments += @('-classpath', $Classpath)
    }

    $javacArguments += $sourceFiles
    & javac @javacArguments

    if ($LASTEXITCODE -ne 0) {
        throw ("javac failed while compiling {0}" -f $SourceDir)
    }
}

Compile-Module -SourceDir 'common/src/main/java' -OutputDir 'build/common'
& jar --create --file 'build/common.jar' -C 'build/common' .
if ($LASTEXITCODE -ne 0) { throw 'Failed to create common.jar' }

Compile-Module -SourceDir 'file-store/src/main/java' -OutputDir 'build/file-store' -Classpath 'build/common.jar'
& jar --create --file 'build/file-store.jar' -C 'build/file-store' .
if ($LASTEXITCODE -ne 0) { throw 'Failed to create file-store.jar' }

Compile-Module -SourceDir 'file-analysis/src/main/java' -OutputDir 'build/file-analysis' -Classpath 'build/common.jar'
& jar --create --file 'build/file-analysis.jar' -C 'build/file-analysis' .
if ($LASTEXITCODE -ne 0) { throw 'Failed to create file-analysis.jar' }

Compile-Module -SourceDir 'gateway/src/main/java' -OutputDir 'build/gateway' -Classpath 'build/common.jar'
& jar --create --file 'build/gateway.jar' -C 'build/gateway' .
if ($LASTEXITCODE -ne 0) { throw 'Failed to create gateway.jar' }

$testClasspath = 'build/common.jar;build/file-analysis.jar;build/gateway.jar'
Compile-Module -SourceDir 'tests/src/main/java' -OutputDir 'build/tests' -Classpath $testClasspath
& jar --create --file 'build/tests.jar' -C 'build/tests' .
if ($LASTEXITCODE -ne 0) { throw 'Failed to create tests.jar' }

Write-Host ''
Write-Host 'Build completed. Created JAR files:' -ForegroundColor Green
Get-ChildItem -LiteralPath 'build' -Filter '*.jar' |
    Select-Object Name, Length |
    Format-Table -AutoSize
