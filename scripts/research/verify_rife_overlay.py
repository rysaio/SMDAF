"""Check Android midpoints on a panning image with fixed and moving burned-in text."""

import argparse
from pathlib import Path
import subprocess

import cv2
import numpy as np

from prepare_rife import ROOT, WORK


def fixtures(image):
    h, w = image.shape[:2]
    for name, dx, dy in [('fixed', 0, 0), ('slow', .5, .25), ('scroll', -9.75, 1.5), ('pan', None, None)]:
        frames, masks = [], []
        for t in (-1, 0, 1):
            shift = np.float32([[1, 0, t * 13.25], [0, 1, t * -2.5]])
            frame = cv2.warpAffine(image, shift, (w, h), borderMode=cv2.BORDER_REFLECT)
            mask = np.zeros((h, w), np.uint8)
            if dx is not None:
                for x, y, scale in [(31, 44, .65), (173, h - 59, 1.25)]:
                    origin = (round((x + t * dx) * 4), round((y + t * dy) * 4))
                    for thickness, color in [(6, 8), (2, 245)]:
                        args = ('SMDAF | 60 fps', origin, cv2.FONT_HERSHEY_DUPLEX, scale * 4)
                        layer = np.zeros((h * 4, w * 4), np.uint8)
                        cv2.putText(layer, *args, 255, thickness * 4)
                        alpha = cv2.resize(layer, (w, h), interpolation=cv2.INTER_AREA)
                        mask = np.maximum(mask, alpha)
                        frame = np.rint(frame + (color - frame.astype(np.float32)) * (alpha[..., None] / 255.)).astype(np.uint8)
            frames.append(frame)
            masks.append(mask)
        region = np.maximum.reduce(masks) > 0 if dx is not None else np.ones((h, w), bool)
        yield name, frames, region


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('image', type=Path)
    parser.add_argument('--model', default='4.25-qnn', choices=('4.25-qnn', '4.25', '4.25-lite'))
    parser.add_argument('--divisor', type=int, default=2)
    args = parser.parse_args()
    folder = WORK / 'overlay'
    folder.mkdir(exist_ok=True, parents=True)
    image = cv2.resize(cv2.imread(str(args.image)), (854, 478))
    cases = list(fixtures(image))
    paths = []
    for name, (first, _, last), _ in cases:
        path = folder / f'overlay-{name}.rgb'
        np.stack([first, last])[..., ::-1].tofile(path)
        paths.append(path)
    if args.model == '4.25-qnn':
        from rife_device import measure
        results = [measure(path, (854, 478), rebuild=i == 0) for i, path in enumerate(paths)]
    else:
        cmd = (f'./scripts/research/rife.ps1 -Pair @($input) -Width 854 -Height 478 '
               f'-Model {args.model} -MotionDivisor {args.divisor}')
        run = subprocess.run(['pwsh', '-NoProfile', '-Command', cmd], cwd=ROOT, check=True,
                             input='\n'.join(map(str, paths)), stdout=subprocess.PIPE, encoding='utf-8')
        results = [Path(line).with_suffix('.rgb') for line in run.stdout.splitlines() if line.endswith('.csv')]
    print('case,roi_mae,full_mae')
    for (name, (_, truth, _), region), path in zip(cases, results, strict=True):
        actual = np.fromfile(path, np.uint8).reshape(image.shape)[..., ::-1]
        error = cv2.absdiff(actual, truth)
        print(f'{name},{error[region].mean():.4f},{error.mean():.4f}')


if __name__ == '__main__':
    main()
