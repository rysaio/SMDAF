"""Exercise the Android H.264 → RIFE path using a moving target at 24 or 30 fps."""
import argparse
import csv
from pathlib import Path
import statistics
import subprocess

ROOT = Path(__file__).resolve().parents[2]
WORK = ROOT / "tmp/vfi/rife"
W, H = 158, 86


def sample(n):
    pixels = bytearray()
    for y in range(H):
        for x in range(W):
            r2 = (x - 29 - n * 4) ** 2 + (y - 43) ** 2
            color = (247, 165, 49) if r2 <= 19**2 else (25, 40, 60)
            if 14**2 < r2 < 17**2:
                color = (173, 78, 23)
            pixels.extend(color)
    return pixels


def check(path, fps):
    with path.open() as table:
        rows = list(csv.DictReader(table))
    size = W * H * 3
    rgb = path.with_suffix(".rgb").read_bytes()
    count = fps + 1
    assert len(rows) == count and len(rgb) == size * count, path
    errors, times = [], []
    for i, row in enumerate(rows):
        assert int(row["pts_us"]) == round(i * 1_000_000 / (fps * 2)), (i, row)
        assert abs(float(row["t"]) - (0.5 if i % 2 else 1)) < 0.0001, row
        if i % 2:
            times.append(int(row["inference_us"]) / 1000)
        frame = rgb[i * size:(i + 1) * size]
        xs = [p % W for p, red in enumerate(frame[::3]) if red > 130]
        assert 900 < len(xs) < 1350, (i, len(xs))
        errors.append(abs(statistics.mean(xs) - (29 + 2 * i)))
    assert max(errors) < 1.0, max(errors)
    return (f"{path.stem}  {count} frames, {len(times)} inferred, "
            f"max center error {max(errors):.3f} px, median {statistics.median(times):.2f} ms")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--fps", type=int, choices=[24, 30], default=30)
    parser.add_argument("--abi", default="arm64-v8a", choices=["arm64-v8a", "x86_64", "armeabi-v7a"])
    parser.add_argument("--ffmpeg", default="ffmpeg")
    args = parser.parse_args()
    WORK.mkdir(parents=True, exist_ok=True)
    video = WORK / f"motion-{args.fps}.mp4"
    frames = args.fps // 2 + 1
    subprocess.run([args.ffmpeg, "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24",
                    "-s", f"{W}x{H}", "-r", str(args.fps), "-i", "-", "-c:v", "libx264",
                    "-crf", "12", "-bf", "3", "-x264-params", "b-adapt=0", "-pix_fmt", "yuv420p", video],
                   input=b"".join(map(sample, range(frames))), check=True)
    subprocess.run(["pwsh", "-NoProfile", "-Command",
                    f"./scripts/research/rife.ps1 -Video tmp/vfi/rife/{video.name} -Abi {args.abi} "
                    "-Model 4.6,4.25,4.25-lite -Backend cpu,vulkan"], cwd=ROOT, check=True)
    report = []
    for model in ("4.6", "4.25", "4.25-lite"):
        for backend in ("cpu", "vulkan"):
            path = WORK / args.abi / f"{video.stem}-{model}-{backend}.csv"
            report.append(check(path, args.fps))
    text = "\n".join(report)
    print(text)
    (WORK / args.abi / f"{video.stem}.txt").write_text(text + "\n")
