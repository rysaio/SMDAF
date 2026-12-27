"""Prepare pinned nihui sources, Android Vulkan headers and models in tmp/vfi."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import re
import shutil
import subprocess
import sys
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[2]
WORK = ROOT / "tmp/vfi"
NIHUI = "nihui/rife-ncnn-vulkan/a7532fc3f9f8f008cd6eecd6f2ffe2a9698e0cf7"
K4Y = "k4yt3x/librife-ncnn-vulkan/f1de3a97c49e1bed4a625aa8eef92586a4871e74"
NCNN = "ncnn-20261020-android-vulkan-shared"


def fetch(url, path):
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        partial = path.with_suffix(path.suffix + ".part")
        with urllib.request.urlopen(url, timeout=90) as response, partial.open("wb") as out:
            shutil.copyfileobj(response, out)
        partial.replace(path)
    return path


def upstream(repo, name):
    return fetch(f"https://raw.githubusercontent.com/{repo}/{name}",
                 WORK / "sources" / repo.split("/")[-1] / name)


def prepare(abi, *versions):
    dest = WORK / "rife" / abi
    dest.mkdir(parents=True, exist_ok=True)
    with ThreadPoolExecutor(6) as pool:
        models = [pool.submit(upstream, NIHUI if version == "4.6" else K4Y,
                              f"models/rife-v{version}/flownet.{ext}")
                  for version in versions for ext in ("param", "bin")]
        shaders = []
        for repo in (NIHUI, K4Y):
            upstream(repo, "LICENSE")
        # The fork removes the pack8 path retired by ncnn.
        for repo, filename in [(NIHUI, "rife.cpp"), (NIHUI, "rife.h"),
                               (K4Y, "warp.cpp"), (K4Y, "rife_ops.h")]:
            source = upstream(repo, "src/" + filename)
            shutil.copyfile(source, dest / filename)
            for shader in re.findall(r'#include "(\w+\.comp)\.hex\.h"', source.read_text()):
                shaders.append(pool.submit(upstream, NIHUI, "src/" + shader))
        for task in shaders:
            path = task.result()
            data = path.read_bytes()
            data = data[data.index(b"#version"):]
            (dest / (path.name + ".hex.h")).write_text(
                f"static const char {path.stem}_comp_data[] = {{" +
                ",".join(map(str, data)) + "};\n")

    patch = (ROOT / "core/vfi/nihui-android.patch").read_text()
    subprocess.run(["git", "apply", "--directory=" + dest.relative_to(ROOT).as_posix()],
                   cwd=ROOT, input=patch.encode(), check=True)
    for shader in (ROOT / "core/vfi/src/main/cpp").glob("motion_*.comp"):
        (dest / (shader.name + ".h")).write_text(
            f'static const char {shader.stem}[] = R"glsl({shader.read_text()})glsl";\n')
    if not (WORK / "rife" / NCNN / abi / "lib/libncnn.so").exists():
        archive = fetch(f"https://github.com/Tencent/ncnn/releases/download/20261020/{NCNN}.zip",
                        WORK / "rife" / (NCNN + ".zip"))
        with zipfile.ZipFile(archive) as package:
            package.extractall(WORK / "rife", [p for p in package.namelist()
                                               if p.startswith(f"{NCNN}/{abi}/")])
    return list(dict.fromkeys(task.result().parent for task in models))


if __name__ == "__main__":
    for directory in prepare(*sys.argv[1:]):
        print(directory)
