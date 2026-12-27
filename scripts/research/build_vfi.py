"""Build native RIFE JNI libraries and pack the model assets for Gradle."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import zipfile

from prepare_rife import K4Y, NCNN, NIHUI, ROOT, WORK, fetch, prepare, upstream


FFMPEG_LIBS = ("avformat", "avcodec", "avutil", "swresample", "swscale")
TARGETS = {
    "arm64-v8a": "aarch64-linux-android26",
    "armeabi-v7a": "armv7a-linux-androideabi26",
    "x86_64": "x86_64-linux-android26",
}


def ffmpeg_headers():
    root = WORK / "ffmpeg-8.1"
    if not (root / "libswscale/swscale.h").is_file() or not (root / "libavutil/avconfig.h").is_file():
        archive = fetch("https://ffmpeg.org/releases/ffmpeg-8.1.tar.xz", WORK / "ffmpeg-8.1.tar.xz")
        with tarfile.open(archive) as package:
            for entry in package:
                if entry.isfile() and entry.name.endswith(".h") and entry.name.split("/")[1] in {
                    "lib" + name for name in FFMPEG_LIBS
                }:
                    out = WORK / entry.name
                    out.parent.mkdir(parents=True, exist_ok=True)
                    with package.extractfile(entry) as data, out.open("wb") as target:
                        shutil.copyfileobj(data, target)
        (root / "libavutil/avconfig.h").write_text(
            "#define AV_HAVE_BIGENDIAN 0\n#define AV_HAVE_FAST_UNALIGNED 1\n", encoding="ascii")
    return root


def build(abi, ndk, aar, headers, jni, assets):
    output = jni / abi
    output.mkdir(parents=True, exist_ok=True)
    source = ROOT / "core/vfi/src/main/cpp"
    generated = WORK / "rife" / abi
    ncnn = WORK / "rife" / NCNN / abi
    models = prepare(abi, "4.6", "4.25-lite")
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
    objects = []
    for path in sorted(source.glob("*.c")):
        obj = generated / (path.name + ".o")
        subprocess.run([*flags, "-std=c11", "-c", path, "-o", obj], check=True)
        objects.append(obj)
    subprocess.run([*flags, "-std=c++17", "-fno-exceptions", "-fno-rtti", "-shared",
                    "-Wl,-soname,libsmdaf_vfi.so,-z,defs,-z,max-page-size=16384",
                    *sorted(source.glob("*.cpp")), generated / "rife.cpp", generated / "warp.cpp",
                    *objects, "-L" + str(libs), "-L" + str(ncnn / "lib"),
                    "-lncnn", "-lc++_shared", *("-l" + name for name in FFMPEG_LIBS),
                    "-lmediandk", "-landroid", "-llog", "-ldl", "-lm", "-o", output / "libsmdaf_vfi.so"], check=True)
    shutil.copyfile(ncnn / "lib/libncnn.so", output / "libncnn.so")
    for model in models:
        packaged_model = assets / model.name
        packaged_model.mkdir(parents=True, exist_ok=True)
        for name in ("flownet.param", "flownet.bin"):
            shutil.copyfile(model / name, packaged_model / name)


def main(ndk, aar, jni, assets, *abis):
    ndk, aar, jni, assets = map(Path, (ndk, aar, jni, assets))
    for old in jni.iterdir() if jni.exists() else ():
        if old.name not in abis:
            shutil.rmtree(old)
    headers = ffmpeg_headers()
    for abi in abis:
        build(abi, ndk, aar, headers, jni, assets)
    licenses = assets / "rife-licenses"
    licenses.mkdir(parents=True, exist_ok=True)
    for name, repo in (("nihui-rife", NIHUI), ("video2x-rife", K4Y)):
        shutil.copyfile(upstream(repo, "LICENSE"), licenses / (name + ".txt"))
    fetch("https://raw.githubusercontent.com/Tencent/ncnn/20261020/LICENSE.txt", licenses / "ncnn.txt")


if __name__ == "__main__":
    main(*sys.argv[1:])
