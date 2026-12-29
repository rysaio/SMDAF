"""Build native RIFE JNI libraries and pack the model assets for Gradle."""
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import zipfile

from prepare_rife import K4Y, NCNN, NCNN_VERSION, NIHUI, ROOT, WORK, fetch, prepare, upstream


FFMPEG = "ffmpeg-8.1"
FFMPEG_LIBS = ("avformat", "avcodec", "avutil", "swresample", "swscale")
RIFE_VERSION = "4.25-lite"
TARGETS = {
    "arm64-v8a": "aarch64-linux-android26",
    "x86_64": "x86_64-linux-android26",
}


def ffmpeg_archive():
    return fetch(f"https://ffmpeg.org/releases/{FFMPEG}.tar.xz", WORK / f"{FFMPEG}.tar.xz")


def ffmpeg_headers():
    """Use public headers matching libmpv's shared libraries; generate the Android config locally."""
    root = WORK / FFMPEG
    libraries = {"lib" + name for name in FFMPEG_LIBS}
    with tarfile.open(ffmpeg_archive()) as package:
        for entry in package:
            if entry.isfile() and entry.name.endswith(".h") and entry.name.split("/")[1] in libraries:
                out = WORK / entry.name
                out.parent.mkdir(parents=True, exist_ok=True)
                with package.extractfile(entry) as data, out.open("wb") as target:
                    shutil.copyfileobj(data, target)
    (root / "libavutil/avconfig.h").write_text(
        "#define AV_HAVE_BIGENDIAN 0\n#define AV_HAVE_FAST_UNALIGNED 1\n", encoding="ascii")
    return root


def ncnn_license():
    return fetch(f"https://raw.githubusercontent.com/Tencent/ncnn/{NCNN_VERSION}/LICENSE.txt",
                 WORK / f"sources/ncnn-{NCNN_VERSION}/LICENSE.txt")


def build(abi, ndk, aar, headers, jni, assets):
    output = jni / abi
    output.mkdir(parents=True, exist_ok=True)
    source = ROOT / "core/vfi/src/main/cpp"
    generated = WORK / "rife" / abi
    ncnn = WORK / "rife" / NCNN / abi
    model, = prepare(abi, RIFE_VERSION)
    with zipfile.ZipFile(aar) as package:
        libs = WORK / "jni" / abi
        libs.mkdir(parents=True, exist_ok=True)
        for name in ["lib" + lib + ".so" for lib in FFMPEG_LIBS] + ["libc++_shared.so"]:
            (libs / name).write_bytes(package.read(f"jni/{abi}/{name}"))
    host = "windows-x86_64" if os.name == "nt" else "linux-x86_64"
    compiler = ndk / "toolchains/llvm/prebuilt" / host / "bin" / ("clang.exe" if os.name == "nt" else "clang")
    flags = [str(compiler), "--target=" + TARGETS[abi], "-O2", "-fPIC",
             "-I" + str(source), "-I" + str(generated), "-I" + str(headers),
             "-I" + str(ncnn / "include/ncnn")]
    obj_dir = generated / "obj"
    if obj_dir.exists():
        shutil.rmtree(obj_dir)
    obj_dir.mkdir(parents=True, exist_ok=True)
    jobs = []
    objects = []
    for path in sorted(source.glob("*.c")):
        obj = obj_dir / (path.name + ".o")
        jobs.append([*flags, "-std=c11", "-c", str(path), "-o", str(obj)])
        objects.append(obj)
    for path in [*sorted(source.glob("*.cpp")), generated / "rife.cpp", generated / "warp.cpp"]:
        obj = obj_dir / (path.name + ".o")
        jobs.append([*flags, "-std=c++17", "-fno-exceptions", "-fno-rtti", "-c", str(path), "-o", str(obj)])
        objects.append(obj)
    workers = max(1, min(os.cpu_count() or 4, len(jobs)))
    with ThreadPoolExecutor(max_workers=workers) as pool:
        futures = [pool.submit(subprocess.run, cmd, check=True) for cmd in jobs]
        for future in futures:
            future.result()
    subprocess.run([str(compiler), "--target=" + TARGETS[abi], "-shared",
                    "-Wl,-soname,libsmdaf_vfi.so,-z,defs,-z,max-page-size=16384",
                    *[str(obj) for obj in objects], "-L" + str(libs), "-L" + str(ncnn / "lib"),
                    "-lncnn", "-lc++_shared", *("-l" + name for name in FFMPEG_LIBS),
                    "-lmediandk", "-landroid", "-llog", "-ldl", "-lm", "-o", str(output / "libsmdaf_vfi.so")], check=True)
    shutil.copyfile(ncnn / "lib/libncnn.so", output / "libncnn.so")
    packaged_model = assets / model.name
    packaged_model.mkdir(parents=True, exist_ok=True)
    for name in ("flownet.param", "flownet.bin"):
        shutil.copyfile(model / name, packaged_model / name)


def main(ndk, aar, jni, assets, *abis):
    ndk, aar, jni, assets = map(Path, (ndk, aar, jni, assets))
    for old in jni.iterdir() if jni.exists() else ():
        if old.name not in abis:
            shutil.rmtree(old)
    for weight in assets.glob("rife-v*/flownet.*"):
        if weight.parent.name != f"rife-v{RIFE_VERSION}":
            weight.unlink()
    headers = ffmpeg_headers()
    for abi in abis:
        build(abi, ndk, aar, headers, jni, assets)
    licenses = assets / "rife-licenses"
    licenses.mkdir(parents=True, exist_ok=True)
    for name, repo in (("nihui-rife", NIHUI), ("video2x-rife", K4Y)):
        shutil.copyfile(upstream(repo, "LICENSE"), licenses / (name + ".txt"))
    shutil.copyfile(ncnn_license(), licenses / "ncnn.txt")


if __name__ == "__main__":
    if sys.argv[1:] == ["--prepare"]:
        ffmpeg_archive()
        prepare("arm64-v8a", RIFE_VERSION)
        ncnn_license()
    elif sys.argv[1:] == ["--headers"]:
        print(ffmpeg_headers())
    else:
        main(*sys.argv[1:])
