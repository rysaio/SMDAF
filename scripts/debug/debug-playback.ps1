<#
.SYNOPSIS
SMDAF 播放队列与内核动态调试辅助脚本（本地 Robolectric 回归 + 真机 ADB 实时追踪/转储）。

.DESCRIPTION
支持 5 种模式（-Mode）：
- test    : 无需模拟器/真机，本地运行 Robolectric 真实 Media3 ExoPlayer 队列与切集回归测试 + 队列单测
- logcat  : 连接真机 ADB，实时过滤 SMDAF_PLAYBACK、ExoPlayerImpl 告警及 AndroidRuntime 崩溃栈
- dump    : 向真机 Debug 包发送广播，立即在终端打印当前播放队列、宿主/内核快照与近期事件环
- seekend : 向真机 Debug 包发送广播，将当前视频快速定位到结尾前 -OffsetMs（默认 500ms）复现切集
- install : 构建 Debug 安装包并安装到已连接真机（仅用于调试，严禁覆盖 artifacts/dev/smdaf-dev.apk）

.EXAMPLE
.\scripts\debug\debug-playback.ps1 -Mode test
.\scripts\debug\debug-playback.ps1 -Mode logcat
.\scripts\debug\debug-playback.ps1 -Mode dump -Limit 60
.\scripts\debug\debug-playback.ps1 -Mode seekend -OffsetMs 300
.\scripts\debug\debug-playback.ps1 -Mode install
#>
[CmdletBinding()]
param(
    [ValidateSet("test", "logcat", "dump", "seekend", "install")]
    [string]$Mode = "test",
    [string]$Device = "",
    [int]$Limit = 50,
    [long]$OffsetMs = 500
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path

function Resolve-Adb {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $localProps = Join-Path $repoRoot "local.properties"
    if (Test-Path $localProps) {
        $sdkLine = Get-Content $localProps | Where-Object { $_ -match '^\s*sdk\.dir\s*=' } | Select-Object -First 1
        if ($sdkLine) {
            $rawDir = ($sdkLine -split '=', 2)[1].Trim().Replace('\\', '\').Replace('\:', ':')
            $candidate = Join-Path $rawDir "platform-tools\adb.exe"
            if (Test-Path $candidate) { return $candidate }
        }
    }
    if ($env:ANDROID_HOME) {
        $candidate = Join-Path $env:ANDROID_HOME "platform-tools\adb.exe"
        if (Test-Path $candidate) { return $candidate }
    }
    throw "未找到 adb.exe，请安装 Android Platform-Tools 或在 local.properties 配置 sdk.dir。"
}

function Invoke-Adb {
    param([string[]]$AdbArgs)
    $adb = Resolve-Adb
    $fullArgs = @()
    if (-not [string]::IsNullOrWhiteSpace($Device)) {
        $fullArgs += @("-s", $Device)
    }
    $fullArgs += $AdbArgs
    & $adb @fullArgs
    if ($LASTEXITCODE -ne 0) {
        throw "adb 执行失败（退出码 $LASTEXITCODE）：adb $($fullArgs -join ' ')"
    }
}

Push-Location $repoRoot
try {
    switch ($Mode) {
        "test" {
            Write-Host "[debug-playback] 运行本地 Robolectric Media3 运行时测试 + 队列单测..." -ForegroundColor Cyan
            & .\gradlew.bat `
                :core:playback:testDebugUnitTest `
                --tests "com.smdaf.app.feature.video.player.Media3PlaybackQueueRuntimeTest" `
                --tests "com.smdaf.app.feature.video.player.PlayerLogicTest" `
                --tests "com.smdaf.app.feature.video.player.PlaybackBoundaryTest" `
                :feature:video:testDebugUnitTest `
                --tests "com.smdaf.app.feature.video.PlaybackQueueStoreTest" `
                --console=plain
            if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
        }
        "install" {
            Write-Host "[debug-playback] 构建并安装 Debug 调试包（不会覆盖 artifacts/dev/smdaf-dev.apk）..." -ForegroundColor Cyan
            & .\gradlew.bat :app:assembleDebug --console=plain
            if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
            $apk = Join-Path $repoRoot "app\build\outputs\apk\debug\app-debug.apk"
            if (-not (Test-Path $apk)) {
                throw "未找到 Debug APK：$apk"
            }
            Invoke-Adb @("install", "-r", $apk)
        }
        "logcat" {
            Write-Host "[debug-playback] 监听 SMDAF_PLAYBACK / ExoPlayerImpl / AndroidRuntime 日志（Ctrl+C 退出）..." -ForegroundColor Cyan
            Invoke-Adb @("logcat", "-v", "time", "-s", "SMDAF_PLAYBACK:V", "ExoPlayerImpl:W", "MediaSessionImpl:W", "AndroidRuntime:E")
        }
        "dump" {
            Write-Host "[debug-playback] 请求 Debug 应用转储实时队列与播放状态..." -ForegroundColor Cyan
            Invoke-Adb @(
                "shell", "am", "broadcast",
                "-a", "com.smdaf.app.debug.DUMP_PLAYBACK",
                "-n", "com.smdaf.app/.debug.PlaybackDebugReceiver",
                "--ei", "limit", "$Limit"
            )
        }
        "seekend" {
            Write-Host "[debug-playback] 触发 Debug 应用跳转至结尾前 ${OffsetMs}ms..." -ForegroundColor Cyan
            Invoke-Adb @(
                "shell", "am", "broadcast",
                "-a", "com.smdaf.app.debug.SEEK_END",
                "-n", "com.smdaf.app/.debug.PlaybackDebugReceiver",
                "--el", "offset_ms", "$OffsetMs"
            )
        }
    }
} finally {
    Pop-Location
}
