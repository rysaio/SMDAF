# 两个 Android 验证入口与播放器共用 FFmpeg 原生库。
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = Resolve-Path "$PSScriptRoot/../.."
$work = "$root/tmp/vfi"
$source = "$root/core/vfi/src"
$adb = "$env:ANDROID_HOME/platform-tools/adb.exe"
$device = @()
if ($Serial) { $device = @('-s', $Serial) }
if (!$Abi) { $Abi = (& $adb @device shell getprop ro.product.cpu.abi).Trim() }
if (!$Ndk -and (Test-Path "$work/android-ndk-r28c")) { $Ndk = "$work/android-ndk-r28c" }
if (!$Ndk) {
    $Ndk = Get-ChildItem "$env:ANDROID_HOME/ndk" -Directory |
        Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1 -ExpandProperty FullName
}
$target = @{
    'arm64-v8a' = 'aarch64-linux-android26'
    'armeabi-v7a' = 'armv7a-linux-androideabi26'
    'x86_64' = 'x86_64-linux-android26'
}[$Abi]
$bin = "$Ndk/toolchains/llvm/prebuilt/windows-x86_64/bin"
$libs = "$work/jni/$Abi"
New-Item $libs -ItemType Directory -Force | Out-Null

& "$root/gradlew.bat" -p $root :core:mpv:playerLibraries "-PvfiX86=true" --quiet
$files = 'libavformat.so', 'libavcodec.so', 'libavutil.so', 'libswresample.so'
foreach ($file in $files) { Copy-Item -LiteralPath "$root/core/mpv/build/native/$Abi/$file" -Destination $libs }

$headers = python -B "$PSScriptRoot/build_vfi.py" --headers
$flags = @("--target=$target", '-std=c11', '-O2', '-Wall', '-Wextra', "-I$source/main/cpp", "-I$headers", "-L$libs")
$decoder = 'libsmdaf_h264.so'
& "$bin/clang.exe" @flags -shared -fPIC "-Wl,-soname,$decoder,-z,defs,-z,max-page-size=16384" `
    "$source/main/cpp/h264_decoder.c" -lavcodec -lavutil -o "$libs/$decoder"
