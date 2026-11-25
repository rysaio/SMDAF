[CmdletBinding()]
param(
    [string]$AvdName = 'SMDAF_API36',
    [string]$Serial = 'emulator-5554',
    [string]$Gpu = '',
    [switch]$SkipInstall
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$sdkRoot = Join-Path $projectRoot 'tools\android-sdk'
$adb = Join-Path $sdkRoot 'platform-tools\adb.exe'
$emulator = Join-Path $sdkRoot 'emulator\emulator.exe'
$apk = Join-Path $projectRoot 'app\build\outputs\apk\debug\app-debug.apk'
$tmpDir = Join-Path $projectRoot '.tmp'
$outLog = Join-Path $tmpDir 'emulator-gui.out.log'
$errLog = Join-Path $tmpDir 'emulator-gui.err.log'
$avdDir = Join-Path $env:USERPROFILE ".android\avd\$AvdName.avd"

if (!(Test-Path -LiteralPath $adb)) { throw "adb not found: $adb" }
if (!(Test-Path -LiteralPath $emulator)) { throw "emulator not found: $emulator" }
if (!(Test-Path -LiteralPath $tmpDir)) { New-Item -ItemType Directory -Path $tmpDir -Force | Out-Null }

$env:ANDROID_SDK_ROOT = $sdkRoot
$env:ANDROID_HOME = $sdkRoot

# Clean up any hidden-session emulator without a desktop window
$hiddenQemu = Get-Process qemu-system-x86_64 -ErrorAction SilentlyContinue |
    Where-Object { $_.MainWindowHandle -eq [IntPtr]::Zero }
if ($hiddenQemu) {
    Write-Host 'Stopping hidden emulator instance without a desktop window...'
    & $adb -s $Serial emu kill 2>$null | Out-Null
    Start-Sleep -Seconds 2
    Get-Process qemu-system-x86_64 -ErrorAction SilentlyContinue |
        Where-Object { $_.MainWindowHandle -eq [IntPtr]::Zero } |
        Stop-Process -Force -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 1
}

# Remove stale AVD lock files if no emulator/qemu process is alive
$aliveEmu = Get-Process -ErrorAction SilentlyContinue |
    Where-Object { $_.ProcessName -match '^(emulator|qemu-system)' }
if (!$aliveEmu -and (Test-Path -LiteralPath $avdDir)) {
    Get-ChildItem -LiteralPath $avdDir -Filter '*.lock' -ErrorAction SilentlyContinue |
        Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
    $runningDir = Join-Path $env:LOCALAPPDATA 'Temp\avd\running'
    if (Test-Path -LiteralPath $runningDir) {
        Get-ChildItem -LiteralPath $runningDir -Filter 'pid_*.ini' -ErrorAction SilentlyContinue |
            Remove-Item -Force -ErrorAction SilentlyContinue
    }
}

$visibleQemu = Get-Process qemu-system-x86_64 -ErrorAction SilentlyContinue |
    Where-Object { $_.MainWindowHandle -ne [IntPtr]::Zero }

$emuProc = $null
if (!$visibleQemu) {
    $argsList = @('-avd', $AvdName, '-no-snapshot-load')
    if ($Gpu) {
        $argsList += @('-gpu', $Gpu)
    }
    Write-Host ("Launching GUI emulator: {0} ({1})" -f $AvdName, ($argsList -join ' '))
    Remove-Item -LiteralPath $outLog, $errLog -Force -ErrorAction SilentlyContinue
    $emuProc = Start-Process -FilePath $emulator `
        -ArgumentList $argsList `
        -WorkingDirectory $projectRoot `
        -RedirectStandardOutput $outLog `
        -RedirectStandardError $errLog `
        -PassThru
} else {
    Write-Host "GUI emulator window is already running: $AvdName"
}

Write-Host 'Waiting for emulator boot (up to 120s)...'
$booted = $false
$deadline = (Get-Date).AddSeconds(120)
while ((Get-Date) -lt $deadline) {
    if ($emuProc -and $emuProc.HasExited) {
        $outText = if (Test-Path -LiteralPath $outLog) { (Get-Content -LiteralPath $outLog -Tail 30 | Out-String).Trim() } else { '' }
        $errText = if (Test-Path -LiteralPath $errLog) { (Get-Content -LiteralPath $errLog -Tail 30 | Out-String).Trim() } else { '' }
        throw "Emulator exited prematurely with code $($emuProc.ExitCode).`nSTDOUT:`n$outText`nSTDERR:`n$errText"
    }
    $state = (& $adb -s $Serial get-state 2>$null | Out-String).Trim()
    if ($state -eq 'device') {
        $prop = (& $adb -s $Serial shell getprop sys.boot_completed 2>$null | Out-String).Trim()
        if ($prop -eq '1') {
            $booted = $true
            break
        }
    }
    Start-Sleep -Seconds 2
}

if (!$booted) {
    throw 'Timed out waiting for Android emulator boot completion.'
}

if (!$SkipInstall -and (Test-Path -LiteralPath $apk)) {
    Write-Host 'Installing latest debug APK...'
    & $adb -s $Serial install -r $apk
    if ($LASTEXITCODE -ne 0) { throw 'APK install failed.' }
}

Write-Host 'Launching SMDAF MainActivity...'
& $adb -s $Serial shell am start -W -n com.smdaf.app/.MainActivity
if ($LASTEXITCODE -ne 0) { throw 'Failed to launch MainActivity.' }

Write-Host 'Ready: SMDAF is open in the Android emulator window.'
