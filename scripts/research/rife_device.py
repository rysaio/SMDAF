"""Time SM8850 pre-processing, or interpolate adjacent packed RGB24 frames for quality checks."""

import argparse
import csv
import os
from pathlib import Path
import statistics
import subprocess
import sys
import uuid

from prepare_rife import ROOT, WORK

ABI = 'arm64-v8a'
LIBS = ROOT / 'core/mpv/build/native' / ABI
VFI = ROOT / 'core/vfi/build/generated/vfi/jniLibs' / ABI
QNN = ROOT / 'core/vfi-qnn/build/generated/htp81'
RUNTIME = QNN / 'jniLibs' / ABI
PROBE = WORK / 'htp-bench'


def build(sdk):
    windows = sys.platform == 'win32'
    local = WORK / 'android-ndk-r28c'
    ndk = Path(os.environ.get('ANDROID_NDK_HOME') or (local if local.is_dir() else sdk / 'ndk/28.2.13676358'))
    host = 'windows-x86_64/bin/clang.exe' if windows else 'linux-x86_64/bin/clang'
    compiler = ndk / 'toolchains/llvm/prebuilt' / host
    sources = ROOT / 'core/vfi-qnn/src'
    subprocess.run([compiler, '--target=aarch64-linux-android26', '-std=c++17', '-O3', '-DVFI_PROBE',
                    f'-I{ROOT}/core/vfi/src/main/cpp', f'-I{WORK}/htp81/include',
                    sources / 'test/cpp/benchmark.cpp', sources / 'main/cpp/qnn_rife.cpp',
                    f'-L{VFI}', f'-L{RUNTIME}', f'-L{LIBS}', '-Wl,-rpath,$ORIGIN,-z,max-page-size=16384',
                    '-lsmdaf_vfi', '-lQnnHtp', '-lQnnSystem', '-lc++_shared', '-ldl', '-llog', '-lm',
                    '-o', PROBE / 'bench'], check=True, cwd=PROBE,
                   env={**os.environ, 'TEMP': str(PROBE), 'TMP': str(PROBE), 'TMPDIR': str(PROBE)})


def measure(source, rgb=None, phase=.5, rebuild=True):
    sdk = Path(os.environ['ANDROID_HOME'])
    PROBE.mkdir(parents=True, exist_ok=True)
    if rebuild:
        build(sdk)

    def adb(*args):
        result = subprocess.run([sdk / 'platform-tools/adb', *args], capture_output=True,
                                text=True, encoding='utf-8')
        if result.returncode:
            raise RuntimeError(result.stderr or result.stdout)
        return result.stdout

    if adb('shell', 'getprop ro.soc.model').strip().upper() != 'SM8850':
        raise ValueError('Expected an SM8850 device')
    base = '/data/local/tmp/smdaf-htp81'
    job = base + '/' + uuid.uuid4().hex
    adb('shell', 'mkdir', '-p', job)
    libs = [LIBS / f'lib{n}.so' for n in ('c++_shared', 'avformat', 'avcodec', 'avutil', 'swresample', 'swscale')]
    model = QNN / 'assets/rife-v4.25-qnn'
    adb('push', '--sync', PROBE / 'bench', *libs, *VFI.glob('*.so'), *RUNTIME.glob('libQnn*.so'), model, base+'/')
    suffix = 'rgb' if rgb else 'mp4'
    output = PROBE / f'{source.stem}-4.25-qnn.{suffix}'
    args = f' {rgb[0]} {rgb[1]} {phase}' if rgb else ''
    try:
        adb('push', source, job + '/input')
        report = adb('shell', f'cd {job} && chmod +x ../bench && LD_LIBRARY_PATH={base} ../bench {base}/{model.name}{args}')
        output.with_suffix('.csv').write_text(report, encoding='utf-8')
        adb('pull', job+'/output.'+suffix, output)
    finally:
        adb('shell', 'rm', '-r', job)
    rows = list(csv.reader(report.splitlines()))
    buffers = {int(row[2]): int(row[4]) for row in rows if row[0] == 'bind'}
    if buffers:
        print(f'{len(buffers)} shared buffers, {sum(buffers.values()) / 2**20:.2f} MiB')
    times = [int(row[2])/1000 for row in rows if row[0] == 'step']
    if len(times) > 5:
        sample = times[5:]
        p95 = sorted(sample)[(95*len(sample)-1)//100]
        print(f'{len(times)} calls, warm P50 {statistics.median(sample):.2f} ms, P95 {p95:.2f} ms')
    print(f'wall {int(rows[-1][-1])/1e6:.3f} s, {output}')
    return output


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    parser.add_argument('--rgb', type=int, nargs=2, metavar=('WIDTH', 'HEIGHT'))
    parser.add_argument('--phase', type=float, default=.5)
    args = parser.parse_args()
    measure(args.source, args.rgb, args.phase)
