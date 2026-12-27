# 两个 Android 验证入口共享 SDK、FFmpeg AAR 和软解库构建。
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

$catalog = Get-Content "$root/gradle/libs.versions.toml" -Raw
$mpv = [regex]::Match($catalog, '(?m)^libmpv = "([^"]+)"').Groups[1].Value
if ($mpv -ne '1.0.0') { throw "请先核对 libmpv $mpv 所带 FFmpeg 版本与头文件。" }
$gradle = $env:GRADLE_USER_HOME ?? "$HOME/.gradle"
$aar = Get-Item "$gradle/caches/modules-2/files-2.1/dev.jdtech.mpv/libmpv/$mpv/*/libmpv-$mpv.aar"
$files = 'libavformat.so', 'libavcodec.so', 'libavutil.so', 'libswresample.so'
$entries = $files | ForEach-Object { "jni/$Abi/$_" }
tar.exe xf $aar.FullName -C $work @entries

# AAR 仅提供共享库。按其中的 FFmpeg 版本准备公开头文件。
$headers = "$work/ffmpeg-8.1"
if (!(Test-Path "$headers/libavutil/avconfig.h")) {
    $archive = "$headers.tar.xz"
    if (!(Test-Path $archive)) {
        curl.exe -fsSL https://ffmpeg.org/releases/ffmpeg-8.1.tar.xz -o $archive
    }
    tar.exe xf $archive -C $work --include 'ffmpeg-8.1/libav*/*.h'
    Set-Content "$headers/libavutil/avconfig.h" @(
        '#define AV_HAVE_BIGENDIAN 0'
        '#define AV_HAVE_FAST_UNALIGNED 1'
    )
}
$flags = @("--target=$target", '-std=c11', '-O2', '-Wall', '-Wextra', "-I$source/main/cpp", "-I$headers", "-L$libs")
$decoder = 'libsmdaf_h264.so'
& "$bin/clang.exe" @flags -shared -fPIC "-Wl,-soname,$decoder,-z,defs,-z,max-page-size=16384" `
    "$source/main/cpp/h264_decoder.c" -lavcodec -lavutil -o "$libs/$decoder"
