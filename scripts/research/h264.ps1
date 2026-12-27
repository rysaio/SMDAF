#requires -Version 7.3
param(
    [string] $Video,
    [ValidateSet('arm64-v8a', 'armeabi-v7a', 'x86_64')]
    [string] $Abi,
    [string] $Ndk = $env:ANDROID_NDK_HOME,
    [string] $Serial = $env:ANDROID_SERIAL,
    [switch] $Raw,
    [switch] $Reset,
    [switch] $MotionVectors
)

. "$PSScriptRoot/vfi-native.ps1"
if (!$Video) { return }

$exe = "$work/decode-$Abi"
# 模拟器的 ARM64 转译环境会清除 LD_LIBRARY_PATH，间接依赖也从程序所在目录加载。
& "$bin/clang.exe" @flags "$source/test/cpp/decode_file.c" "$source/main/cpp/h264_file.c" '-Wl,-rpath,$ORIGIN,--no-as-needed' `
    -lsmdaf_h264 -lavformat -lavcodec -lavutil -lswresample -o $exe
$remote = "/data/local/tmp/smdaf-h264/$Abi"
$options = @()
if ($Raw) { $options += '--raw' }
if ($Reset) { $options += '--reset' }
if ($MotionVectors) { $options += '--mvs' }
& $adb @device shell mkdir -p $remote
$paths = ($files + $decoder) | ForEach-Object { "$libs/$_" }
& $adb @device push --sync @paths $exe "$remote/" | Out-Null
try {
    & $adb @device push $Video "$remote/input" | Out-Null
    & $adb @device shell "cd $remote && chmod +x decode-$Abi && ./decode-$Abi input $options"
    if ($Raw) { & $adb @device pull "$remote/frames.yuv" "$work/frames.yuv" | Out-Null }
} finally {
    & $adb @device shell rm -f "$remote/input" "$remote/frames.yuv"
}
