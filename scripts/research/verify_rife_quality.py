"""Generate RGB24 frame pairs and measure the output against held-out frames."""

import argparse
import csv
from pathlib import Path
import sys

import numpy as np


WIDTH, HEIGHT = 1280, 720
TIMES = (0.25, 0.5, 0.75)
CASES = ("pan", "occlusion", "cut")


def fixtures():
    y, x = np.mgrid[:HEIGHT, :WIDTH]
    tile = np.random.default_rng(73).integers(0, 100, (HEIGHT // 20, WIDTH // 20))
    texture = ((x // 4 + y // 4) % 2) * 84 + tile[y // 20, x // 20]
    pattern = np.stack((40 + texture, 60 + texture // 2, 80 + texture // 3), axis=-1)
    backdrop = np.stack((30 + x % 43, 65 + y % 79, 105 + (x + y) % 101), axis=-1)

    def render(case, time):
        offset = round(time * 64)
        if case == "pan":
            return np.roll(pattern, offset, axis=1)
        if case == "cut":
            return backdrop if time < 1 else np.roll(backdrop, 55, axis=0)[..., ::-1]
        local_x = x - 530 - offset
        mask = (local_x >= 0) & (local_x < 84) & (240 <= y) & (y < 465)
        stripe = (local_x // 5 % 2) * 50
        object_rgb = np.stack((190 + stripe, 65 - stripe, 15 + stripe), axis=-1)
        return np.where(mask[..., None], object_rgb, backdrop)

    for case in CASES:
        pair = np.stack([render(case, time) for time in (0, 1)]).astype(np.uint8)
        truth = np.stack([render(case, time) for time in TIMES]).astype(np.uint8)
        region = {
            "pan": np.s_[:, 80:-80],
            "occlusion": np.s_[225:480, 510:700],
            "cut": np.s_[:, :],
        }[case]
        yield case, pair, truth, region


def measure(work, label, ratios):
    writer = csv.writer(sys.stdout)
    writer.writerow(("case", "divisor", "t", "roi_mae", "roi_psnr_db", "roi_error_gt16_pct"))
    for case, pair, truth, region in fixtures():
        for ratio in (*ratios, "hold"):
            output = (
                np.repeat(pair[:1], len(TIMES), axis=0)
                if ratio == "hold"
                else np.fromfile(work / f"{label}-{case}-{ratio}.rgb", np.uint8).reshape(truth.shape)
            )
            for time, actual, expected in zip(TIMES, output, truth, strict=True):
                error = np.abs(actual[region].astype(np.float32) - expected[region])
                mse = np.mean(error ** 2)
                psnr = 10 * np.log10(255 ** 2 / mse) if mse else np.inf
                writer.writerow((case, ratio, time, f"{error.mean():.4f}", f"{psnr:.2f}",
                                 f"{100 * np.mean(error > 16):.3f}"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("generate", "measure"))
    parser.add_argument("directory", type=Path)
    parser.add_argument("--label", default="before")
    parser.add_argument("--ratios", nargs="+", type=int, default=(0, 2, 4))
    args = parser.parse_args()
    if args.mode == "generate":
        args.directory.mkdir(parents=True, exist_ok=True)
        for case, pair, truth, _ in fixtures():
            pair.tofile(args.directory / f"{case}.rgb")
            truth.tofile(args.directory / f"{case}-truth.rgb")
    else:
        measure(args.directory, args.label, args.ratios)


if __name__ == "__main__":
    main()
