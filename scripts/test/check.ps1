[CmdletBinding()]
param(
    [string]$GradlePath,
    [string]$PythonPath = 'python',
    [switch]$Offline,
    [switch]$Raw,
    [string[]]$GradleArguments = @()
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
. (Join-Path $PSScriptRoot 'gradle-summary.ps1')

if (!$GradlePath) {
    $GradlePath = Join-Path $projectRoot 'gradlew.bat'
}

$buildArguments = New-Object System.Collections.Generic.List[string]
foreach ($arg in @(
    '-p', $projectRoot,
    'testDebugUnitTest', ':agent:test', ':core:model:test', ':app:lintDebug',
    ':app:assembleRelease', '-PrequireReleaseSigning=true'
)) {
    $buildArguments.Add($arg)
}
$buildArguments.Add('--console=plain')
if ($Offline) {
    $buildArguments.Add('--offline')
}
foreach ($extra in $GradleArguments) {
    $buildArguments.Add($extra)
}

$gradleResult = Invoke-GradleWithSummary `
    -ProjectRoot $projectRoot `
    -GradlePath $GradlePath `
    -GradleArgs @($buildArguments) `
    -Label 'check' `
    -LintModules @('app') `
    -Raw:$Raw

foreach ($line in $gradleResult.SummaryLines) {
    Write-Output $line
}

if ($gradleResult.ExitCode -ne 0) { throw 'Android 全量验证与 Release 构建失败。' }

$releaseApk = Join-Path $projectRoot 'app/build/outputs/apk/release/app-release.apk'
if (-not (Test-Path -LiteralPath $releaseApk)) {
    throw "未生成正式签名 Release APK：$releaseApk"
}

$apksigner = $null
$localProps = Join-Path $projectRoot 'local.properties'
if (Test-Path -LiteralPath $localProps) {
    $sdkLine = Get-Content -LiteralPath $localProps | Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1
    if ($sdkLine) {
        $sdkDir = ($sdkLine -replace '^sdk\.dir=', '').Trim() -replace '\\\\', '\' -replace '\\:', ':'
        $candidate = Join-Path $sdkDir 'build-tools/36.0.0/apksigner.bat'
        if (Test-Path -LiteralPath $candidate) { $apksigner = $candidate }
    }
}
if (-not $apksigner -and $env:ANDROID_HOME) {
    $candidate = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0/apksigner.bat'
    if (Test-Path -LiteralPath $candidate) { $apksigner = $candidate }
}
if ($apksigner) {
    & $apksigner verify $releaseApk
    if ($LASTEXITCODE -ne 0) { throw "APK 签名校验失败：$releaseApk" }
    Write-Output "[check.ps1] APK 正式签名校验通过：$releaseApk"
}

$tests = Join-Path $projectRoot 'integrations/agent-bridge/tests'
& $PythonPath -m unittest discover -s $tests -p 'test_*.py' -v
if ($LASTEXITCODE -ne 0) { throw 'Agent Bridge 测试失败。' }
