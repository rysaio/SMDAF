"""Check actual segment timing, join the video without re-encoding and decode every frame."""
import argparse
import csv
from pathlib import Path
import re
import subprocess


def verify(index, ffmpeg):
    folder = index.parent
    with index.open() as f:
        rows = list(csv.DictReader(f))
    plan = []
    count = duration = earliest = 0
    for row in rows:
        start, length, ready = (int(row[k]) for k in ("start_us", "duration_us", "ready_us"))
        if start != duration:
            raise ValueError(f"segment gap at {start} us")
        earliest = max(earliest, ready - start)
        count += int(row["frames"])
        duration += length
        segment = row["segment"]
        if not re.fullmatch(r"\d+\.mp4", segment):
            raise ValueError(segment)
        plan.append(f"file '{segment}'\nduration {length / 1e6:.6f}\n")

    (folder / "playlist.ffconcat").write_text("".join(plan))
    cmd = [ffmpeg, "-hide_banner", "-nostdin"]
    subprocess.run(cmd + ["-v", "error", "-y", "-f", "concat", "-i", "playlist.ffconcat",
                          "-c", "copy", "-movflags", "+faststart", "preview.mp4"], cwd=folder, check=True)
    result = subprocess.run(cmd + ["-xerror", "-i", "preview.mp4", "-vf", "settb=1/1000000,showinfo=checksum=0",
                                   "-fps_mode", "passthrough", "-f", "null", "-"],
                            cwd=folder, capture_output=True, check=True)
    frames = re.findall(rb"\bn:\s*\d+ pts:\s*(-?\d+) .*? s:(\d+x\d+) ", result.stderr)
    if len(frames) != count:
        raise ValueError(f"decoded {len(frames)} of {count}")
    # MediaMuxer can round a fractional frame interval to a constant 90 kHz tick count.
    interval = duration / count
    tick_interval = round(interval * 0.09) / 0.09
    i = 0
    peak = 0
    for row in rows:
        for offset in range(int(row["frames"])):
            pts, size = frames[i]
            error = int(pts) - i * interval
            peak = max(peak, abs(error))
            rounding = offset * (tick_interval - interval)
            if min(abs(error), abs(error - rounding)) > 25 or size != frames[0][1]:
                raise ValueError(f"bad timing or size at frame {i}")
            i += 1
    wait = int(rows[-1].get("launch_us", "-1"))
    if wait < 0:
        wait = int(rows[-1]["ready_us"])
    report = (f"{size.decode()} {count} frames, {duration / 1e6:.3f}s, {len(rows)} segments\n"
              f"planned start {wait / 1e6:.3f}s, earliest uninterrupted start {earliest / 1e6:.3f}s, "
              f"minimum lead {(wait - earliest) / 1e6:.3f}s, peak PTS error {peak:.1f} us\n")
    print(report, end="")
    (folder / "verification.txt").write_text(report)
    if wait < earliest:
        raise ValueError("a segment would arrive late")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("index", type=Path)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    args = parser.parse_args()
    verify(args.index, args.ffmpeg)
