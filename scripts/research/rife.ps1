#requires -Version 7.3
param(
    [Parameter(ParameterSetName='Video', Mandatory)][string] $Video,
    [Parameter(ParameterSetName='Video')][ValidateRange(0,240)][int] $Fps = 0,
    [Parameter(ParameterSetName='Video')][switch] $Prepare,
    [Parameter(ParameterSetName='Video')][switch] $SerialEncode,
    [Parameter(ParameterSetName='Pair', Mandatory)][string[]] $Pair,
    [Parameter(ParameterSetName='Pair', Mandatory)][ValidateRange(1,8192)][int] $Width,
    [Parameter(ParameterSetName='Pair', Mandatory)][ValidateRange(1,8192)][int] $Height,
    [Parameter(ParameterSetName='Pair')][double[]] $Time = @(0.5),
    [Parameter(ParameterSetName='Build', Mandatory)][switch] $BuildOnly,
    [ValidateSet('4.25','4.25-lite')][string[]] $Model = @('4.25-lite'),
    [ValidateSet('cpu','vulkan')][string[]] $Backend = @('vulkan'),
    [ValidateRange(0,4)][int[]] $MotionDivisor = @(0),
    [ValidateSet('arm64-v8a','armeabi-v7a','x86_64')][string] $Abi,
    [string] $Ndk = $env:ANDROID_NDK_HOME,
    [string] $Serial = $env:ANDROID_SERIAL
)

. "$PSScriptRoot/vfi-native.ps1"
$build = "$work/rife/$Abi"
$folders = python -X utf8 "$PSScriptRoot/prepare_rife.py" $Abi @Model
$ncnn = "$work/rife/ncnn-20261020-android-vulkan-shared/$Abi"
$main = "$source/main/cpp"
$extra = 'libc++_shared.so', 'libswscale.so'
foreach ($file in $extra) { Copy-Item -LiteralPath "$root/core/mpv/build/native/$Abi/$file" -Destination $libs }
$cpp = @("--target=$target", '-std=c++17', '-O2', '-fno-exceptions', '-fno-rtti',
         "-I$main", "-I$build", "-I$ncnn/include/ncnn", "-L$libs", "-L$ncnn/lib")
& "$bin/clang.exe" @cpp -shared -fPIC '-Wl,-soname,libsmdaf_rife.so,-z,defs,-z,max-page-size=16384' `
    "$main/rife_v4.cpp" "$main/rife_motion.cpp" "$build/rife.cpp" "$build/warp.cpp" -lncnn -lc++_shared -lm -o "$libs/libsmdaf_rife.so"
if ($BuildOnly) { return }

if (!(Test-Path "$headers/libswscale/swscale.h")) {
    tar.exe xf "$headers.tar.xz" -C $work --include 'ffmpeg-8.1/libswscale/*.h'
}
& "$bin/clang.exe" "--target=$target" -O2 "-I$main" "-I$headers" -c "$main/h264_file.c" -o "$build/h264_file.o"
& "$bin/clang.exe" @cpp -DVFI_PROBE "-I$headers" "$main/rife_frames.cpp" "$main/segment_writer.cpp" "$build/h264_file.o" `
    '-Wl,-rpath,$ORIGIN,--no-as-needed' -lsmdaf_rife -lncnn -lc++_shared -lsmdaf_h264 `
    -lavformat -lavcodec -lavutil -lswresample -lswscale -lmediandk -llog -ldl -lm -o "$build/rife-frames"

$remote = "/data/local/tmp/smdaf-rife-v4/$Abi"
$paths = ($files + $extra + $decoder + 'libsmdaf_rife.so') | ForEach-Object { "$libs/$_" }
& $adb @device shell mkdir -p $remote
& $adb @device push --sync @paths "$ncnn/lib/libncnn.so" "$build/rife-frames" "$remote/" | Out-Null
& $adb @device shell chmod +x "$remote/rife-frames"
if ($Pair) {
    $times = $Time | ForEach-Object { $_.ToString([Globalization.CultureInfo]::InvariantCulture) }
    $mode = "pair $Width $Height $times"
} else {
    $mode = if (!$Prepare) { "video $Fps" } elseif ($SerialEncode) { "cache-serial $Fps" } else { "cache $Fps" }
}
function Invoke-RifeProbe([string] $inputFile) {
    $stem = [IO.Path]::GetFileNameWithoutExtension($inputFile)
    & $adb @device push $inputFile "$remote/input" | Out-Null
    foreach ($folder in $folders) {
        $version = (Split-Path $folder -Leaf).Substring('rife-v'.Length)
        & $adb @device shell mkdir -p "$remote/$version"
        & $adb @device push --sync "$folder/flownet.param" "$folder/flownet.bin" "$remote/$version/" | Out-Null
        foreach ($backendName in $Backend) {
            $gpu = if ($backendName -eq 'cpu') { -1 } else { 0 }
            foreach ($divisor in $MotionDivisor) {
                if ($divisor -and $gpu -lt 0) { throw '缩小运动预测只支持 Vulkan。' }
                $output = "$build/$stem-$version-$backendName"
                if ($divisor) { $output += "-guided$divisor" }
                if ($Prepare) {
                    $job = "prepare-$([guid]::NewGuid().ToString('N'))"
                    & $adb @device shell "cd $remote && mkdir -p $job/cache"
                    try {
                        & $adb @device shell "cd $remote/$job && ln -s ../input input && ../rife-frames ../$version $gpu $mode $divisor" > "$output-$job.csv"
                        & $adb @device pull "$remote/$job/cache" "$output-$job" | Out-Null
                    } finally {
                        & $adb @device shell "cd $remote && rm -r $job"
                    }
                    Write-Output "$output-$job/segments.csv"
                } else {
                    & $adb @device shell "cd $remote && ./rife-frames $version $gpu $mode $divisor" > "$output.csv"
                    & $adb @device pull "$remote/frames.rgb" "$output.rgb" | Out-Null
                    Write-Output "$output.csv"
                }
            }
        }
    }
}
try {
    foreach ($inputFile in ($Pair ?? $Video)) { Invoke-RifeProbe $inputFile }
} finally {
    & $adb @device shell rm -f "$remote/input" "$remote/frames.rgb"
}
