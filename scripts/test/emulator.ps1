[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [string]$Serial,
    [Parameter(Mandatory)]
    [ValidatePattern('^[A-Za-z0-9][A-Za-z0-9_-]*$')]
    [string]$WorkPackage,
    [ValidatePattern('^[A-Za-z0-9][A-Za-z0-9_-]*$')]
    [string]$RunName,
    [string]$AdbPath,
    [string]$ApkPath,
    [switch]$Install
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
if (!$AdbPath) {
    $localAdb = Join-Path $projectRoot 'tools/android-sdk/platform-tools/adb.exe'
    $AdbPath = if (Test-Path $localAdb) { $localAdb } else { 'adb' }
}
if (!$ApkPath) {
    $ApkPath = Join-Path $projectRoot 'app/build/outputs/apk/debug/app-debug.apk'
}
if (!$RunName) {
    $RunName = '{0}-emulator' -f (Get-Date -Format 'yyyyMMdd-HHmmss')
}
$outputDirectory = Join-Path $projectRoot "docs/delivery/stages/$WorkPackage/evidence/$RunName"
$reportPath = Join-Path $outputDirectory 'result.md'
if (Test-Path -LiteralPath $reportPath) { throw 'result.md 已存在，请使用新的 RunName。' }

function Invoke-DeviceAdb {
    param([string[]]$Arguments)
    $result = & $AdbPath -s $Serial @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "ADB 执行失败：$($Arguments[0])"
    }
    return ($result -join "`n").Trim()
}

$deviceState = Invoke-DeviceAdb -Arguments @('get-state')
if ($deviceState -ne 'device') { throw '设备需要处于已授权的 device 状态。' }
$bootCompleted = Invoke-DeviceAdb -Arguments @('shell', 'getprop', 'sys.boot_completed')
if ($bootCompleted -ne '1') { throw '请等待 Android 完成启动后重新执行。' }
$isEmulator = (Invoke-DeviceAdb -Arguments @('shell', 'getprop', 'ro.kernel.qemu')) -eq '1'
$api = Invoke-DeviceAdb -Arguments @('shell', 'getprop', 'ro.build.version.sdk')
if (!$isEmulator -or $api -ne '36') { throw '请选择 Android 16（API 36）模拟器。' }
if ($Install) {
    $resolvedApk = (Resolve-Path -LiteralPath $ApkPath).Path
    $installResult = Invoke-DeviceAdb -Arguments @('install', '-r', $resolvedApk)
    if ($installResult -notmatch 'Success') { throw 'APK 安装未返回 Success。' }
}
$packageInfo = Invoke-DeviceAdb -Arguments @('shell', 'dumpsys', 'package', 'com.smdaf.app')
$versionName = [regex]::Match($packageInfo, 'versionName=([^\s]+)').Groups[1].Value
$versionCode = [regex]::Match($packageInfo, 'versionCode=(\d+)').Groups[1].Value
if (!$versionName) { throw '设备上未找到 SMDAF，请添加 -Install 安装。' }
$model = Invoke-DeviceAdb -Arguments @('shell', 'getprop', 'ro.product.model')
$androidVersion = Invoke-DeviceAdb -Arguments @('shell', 'getprop', 'ro.build.version.release')
$launchResult = Invoke-DeviceAdb -Arguments @(
    'shell', 'am', 'start', '-W', '-n', 'com.smdaf.app/.MainActivity'
)
if ($launchResult -notmatch 'Status: ok' -or $launchResult -match 'Error:') {
    throw 'Activity 启动失败。'
}

$null = New-Item -ItemType Directory -Path $outputDirectory -Force
$report = @(
    '# Android 16 模拟器验证记录',
    '',
    ('- 日期：{0}' -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss zzz')),
    "- 工作包：$WorkPackage",
    "- 应用：$versionName / versionCode=$versionCode",
    "- 设备：$model / Android $androidVersion / API $api",
    '- 测试者：待填写',
    '- 网络与账号条件：待填写（仅记录匿名或专用测试账号）',
    '- 源码标签：待填写',
    '',
    '## 自动采集',
    '',
    '| 检查 | 结果 |',
    '| --- | --- |',
    '| 设备已授权且启动完成 | passed |',
    "| 安装 | $(if ($Install) { 'passed（保留应用数据）' } else { '未执行，使用已有安装' }) |",
    '| Activity 启动命令 | passed（界面与稳定性仍需人工检查） |',
    '',
    '## 人工验收',
    '',
    '按 docs/delivery/emulator-validation.md 执行。',
    '',
    '| 用例 | 结果 | 脱敏证据 / 问题 |',
    '| --- | --- | --- |',
    '| E-01 匿名首页 | pending | |',
    '| E-02 主动搜索 | pending | |',
    '| E-03 播放与评论 | pending | |',
    '| E-04 设置与 Agent 隔离 | pending | |',
    '| E-05 失败与恢复 | pending | |',
    '| E-06 字体与后台恢复 | pending | |',
    '',
    '## 结论',
    '',
    '待验收。自动采集仅证明设备可达、包存在与启动命令成功。'
)
$report | Set-Content -LiteralPath $reportPath -Encoding utf8
Write-Output "设备记录已生成：$reportPath"
