[CmdletBinding()]
param(
    [string]$GradlePath,
    [string]$PythonPath = 'python',
    [switch]$Offline,
    [string[]]$GradleArguments = @()
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
if (!$GradlePath) {
    $GradlePath = Join-Path $projectRoot 'gradlew.bat'
}
$buildArguments = @(
    '-p', $projectRoot,
    'testDebugUnitTest', ':agent:test', ':core:model:test', ':app:lintDebug',
    ':app:assembleDebug', ':app:assembleRelease',
    '--console=plain'
)
if ($Offline) { $buildArguments += '--offline' }
& $GradlePath @buildArguments @GradleArguments
if ($LASTEXITCODE -ne 0) { throw 'Android 验证失败。' }

$tests = Join-Path $projectRoot 'integrations/agent-bridge/tests'
& $PythonPath -m unittest discover -s $tests -p 'test_*.py' -v
if ($LASTEXITCODE -ne 0) { throw 'Agent Bridge 测试失败。' }
