[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [string]$Serial,
    [Parameter(Mandatory)]
    [ValidateSet('emulator', 'physical')]
    [string]$Stage,
    [string]$AdbPath,
    [string]$ApkPath,
    [string]$OutputDirectory,
    [switch]$Install
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
if (!$AdbPath) {
    $localAdb = Join-Path $projectRoot 'tools/android-sdk/platform-tools/adb.exe'
    $AdbPath = if (Test-Path $localAdb) { $localAdb } else { 'adb' }
}
if (!$ApkPath) {
    $ApkPath = Join-Path $projectRoot 'app/build/outputs/apk/debug/app-debug.apk'
}
if (!$OutputDirectory) {
    $runName = '{0}-{1}' -f $Stage, (Get-Date -Format 'yyyyMMdd-HHmmss')
    $OutputDirectory = Join-Path $projectRoot "evidence/$runName"
}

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
if (($Stage -eq 'emulator') -ne $isEmulator) { throw 'Stage 与设备类型不匹配。' }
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
$api = Invoke-DeviceAdb -Arguments @('shell', 'getprop', 'ro.build.version.sdk')
$androidVersion = Invoke-DeviceAdb -Arguments @('shell', 'getprop', 'ro.build.version.release')
$launchResult = Invoke-DeviceAdb -Arguments @(
    'shell', 'am', 'start', '-W', '-n', 'com.smdaf.app/.MainActivity'
)
if ($launchResult -notmatch 'Status: ok' -or $launchResult -match 'Error:') {
    throw 'Activity 启动失败。'
}

$null = New-Item -ItemType Directory -Path $OutputDirectory -Force
$reportPath = Join-Path $OutputDirectory 'result.md'
if (Test-Path -LiteralPath $reportPath) { throw 'result.md 已存在，请使用新的输出目录。' }
$report = @(
    '# 设备验证记录',
    '',
    ('- 日期：{0}' -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss zzz')),
    "- 阶段：$Stage",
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
    '按 docs/delivery/device-validation.md 执行；passed / failed / blocked / pending。',
    '',
    '| 用例 | 结果 | 脱敏证据 / 问题 |',
    '| --- | --- | --- |',
    '| E-01 匿名首页 | pending | |',
    '| E-02 主动搜索 | pending | |',
    '| E-03 播放与评论 | pending | |',
    '| E-04 设置与 Agent 隔离 | pending | |',
    '| E-05 失败与恢复 | pending | |',
    '| E-06 字体与后台恢复 | pending | |',
    '| P-01 登录与关注 | pending | |',
    '| P-02 真实播放 | pending | |',
    '| P-03 AI 与密钥 | pending | |',
    '| P-04 退出与重新登录 | pending | |',
    '| P-05 安全与网络 | pending | |',
    '',
    '## 结论',
    '',
    '待验收。自动采集仅证明设备可达、包存在与启动命令成功。'
)
$report | Set-Content -LiteralPath $reportPath -Encoding utf8
Write-Output "设备记录已生成：$reportPath"
