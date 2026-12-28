"""Compare interpolated midpoints with held-out source frames, including their native motion blur."""

import argparse
import csv
from pathlib import Path
import subprocess

import cv2
import numpy as np
from PIL import Image
import torch

from interpany import CACHE, MODELS, RIFE_MODELS, Midpoint, RifeMidpoint, predict
from prepare_rife import ROOT


def source_frames(source, start, step, count):
    if source.is_dir():
        files = sorted(path for path in source.iterdir() if path.suffix.lower() in ('.jpg', '.png'))
        for index in range(start, start + count * step, step):
            yield cv2.imread(str(files[index]))
    else:
        video = cv2.VideoCapture(str(source))
        video.set(cv2.CAP_PROP_POS_FRAMES, start)
        for index in range(count):
            if index:
                for _ in range(step - 1):
                    video.grab()
            ok, frame = video.read()
            if not ok:
                raise ValueError(f'Missing frame {start + index * step} in {source}')
            yield frame
        video.release()


def rife(pairs, shape):
    height, width = shape[:2]
    divisor = 3 if max(width, height) <= 1280 else 4
    command = (f'./scripts/research/rife.ps1 -Pair @($input) -Width {width} -Height {height} '
               f'-Model 4.25-lite -MotionDivisor {divisor},0')
    run = subprocess.run(['pwsh', '-NoProfile', '-Command', command], cwd=ROOT, check=True,
                         input='\n'.join(map(str, pairs)), stdout=subprocess.PIPE, encoding='utf-8')
    paths = [Path(line).with_suffix('.rgb') for line in run.stdout.splitlines() if line.endswith('.csv')]
    for pair, guided, full in zip(pairs, paths[::2], paths[1::2], strict=True):
        for name, path in [('RIFE', guided), ('RIFE-full', full)]:
            frame = np.fromfile(path, np.uint8).reshape(shape)[..., ::-1]
            cv2.imwrite(str(pair.with_name(f'{pair.stem}-{name}.png')), frame)


def detail(frame):
    luma = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY).astype(np.float32)
    return cv2.blur(np.abs(luma - cv2.GaussianBlur(luma, (0, 0), 1.5)), (21, 21))


def compare(folder, centers, names, masks, step):
    with (folder / 'scores.csv').open('w', newline='') as table:
        writer = csv.writer(table)
        writer.writerow(('frame', 'model', 'mae', 'detail_loss_pct', 'detail_excess_pct'))
        for index in centers:
            prefix = folder / f'{index:05d}'
            truth = cv2.imread(f'{prefix}-source.png')
            if masks:
                mask = np.asarray(Image.open(masks / f'{index:05d}.png')) > 0
            else:
                first = cv2.imread(str(folder / f'{index - step:05d}-source.png'))
                last = cv2.imread(str(folder / f'{index + step:05d}-source.png'))
                mask = np.ptp([first, truth, last], axis=0).max(axis=2) >= 24
                if not mask.any():
                    mask = np.s_[:, :]
            reference = detail(truth)[mask]
            scale = 100 / reference.sum() if reference.any() else np.nan
            for name in names:
                result = cv2.imread(f'{prefix}-{name}.png')
                error = cv2.absdiff(result, truth)[mask].mean()
                delta = detail(result)[mask] - reference
                loss = np.maximum(-delta, 0).sum() * scale
                excess = np.maximum(delta, 0).sum() * scale
                writer.writerow((index, name, f'{error:.4f}', f'{loss:.2f}', f'{excess:.2f}'))
    print(folder / 'scores.csv')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path, help='CFR video or ordered PNG/JPEG directory')
    parser.add_argument('--start', type=int, default=0, help='first input frame, zero-based')
    parser.add_argument('--step', type=int, default=1, help='frames between input and midpoint')
    parser.add_argument('--count', type=int, default=1, help='number of midpoints to reconstruct')
    parser.add_argument('--masks', type=Path, help='subject masks named by zero-based frame index, e.g. 00001.png')
    parser.add_argument('--rife', action='store_true', help='also run Android RIFE 4.25 Lite on the same pairs')
    parser.add_argument('--models', nargs='+', choices=[*MODELS, *RIFE_MODELS], default=list(MODELS),
                        help='InterpAny checkpoints; D and DR select IFRNet')
    parser.add_argument('--onnx', action='store_true', help='export and verify selected models on the first pair')
    args = parser.parse_args()
    if args.start < 0 or args.step < 1 or args.count < 1:
        parser.error('start must be nonnegative; step and count must be positive')

    torch.backends.cudnn.allow_tf32 = False
    device = 'cuda' if torch.cuda.is_available() else 'cpu'
    models = {name: (RifeMidpoint if name in RIFE_MODELS else Midpoint)(name).eval().to(device)
              for name in args.models}
    folder = CACHE / f'{args.source.stem}-{args.start}-s{args.step}-n{args.count}'
    folder.mkdir(parents=True, exist_ok=True)
    frames = source_frames(args.source, args.start, args.step, 2 * args.count + 1)
    centers = range(args.start + args.step, args.start + 2 * args.count * args.step, 2 * args.step)
    first = next(frames)
    cv2.imwrite(str(folder / f'{args.start:05d}-source.png'), first)
    pairs = []
    for index in centers:
        truth, last = next(frames), next(frames)
        prefix = folder / f'{index:05d}'
        cv2.imwrite(f'{prefix}-source.png', truth)
        cv2.imwrite(str(folder / f'{index + args.step:05d}-source.png'), last)
        for name, result in predict(models, first, last, args.onnx and index == centers.start).items():
            cv2.imwrite(f'{prefix}-{name}.png', result)
        if args.rife:
            pairs.append(prefix.with_suffix('.rgb'))
            np.stack((first, last))[..., ::-1].tofile(pairs[-1])
        first = last
    names = list(models)
    if args.rife:
        rife(pairs, first.shape)
        names.extend(['RIFE', 'RIFE-full'])
    compare(folder, centers, names, args.masks, args.step)


if __name__ == '__main__':
    main()
