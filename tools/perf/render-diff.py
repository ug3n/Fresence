# /// script
# requires-python = ">=3.11"
# dependencies = ["pillow", "numpy"]
# ///
"""Pixel comparison of two directories of PNGs (explore renders, saved screenshots), for "the look must not change" work.

uv run tools/perf/render-diff.py BEFORE AFTER [--out DIR]: for every PNG present in both trees prints the largest per-channel
difference, how many pixels differ by more than the tolerance (8 levels) and their share;
an image above the tolerance gets a before | after | heat sheet in DIR (default AFTER/../render-diff), the heat map marks
pixels over the tolerance in red and the rest of the changed ones in yellow, so the spots can be found at a glance.
Exit code 1 when any image exceeds the tolerance on more than ALLOWED_SHARE of its pixels.
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image

TOLERANCE = 8
ALLOWED_SHARE = 0.001
GAP = 8


def compare(before: Path, after: Path):
    b = np.asarray(Image.open(before).convert("RGB"), int)
    a = np.asarray(Image.open(after).convert("RGB"), int)
    if a.shape != b.shape:
        return None
    delta = np.abs(a - b).max(axis=2)
    return delta, b, a


def sheet(delta, b, a, path: Path):
    heat = np.zeros_like(b)
    heat[delta > 0] = (120, 120, 0)
    heat[delta > TOLERANCE] = (255, 0, 0)
    width = b.shape[1] * 3 + GAP * 2
    out = Image.new("RGB", (width, b.shape[0]), (68, 68, 68))
    for i, pixels in enumerate((b, a, heat)):
        out.paste(Image.fromarray(pixels.astype(np.uint8)), (i * (b.shape[1] + GAP), 0))
    path.parent.mkdir(parents=True, exist_ok=True)
    out.save(path)


def main(argv):
    if len(argv) < 2:
        sys.exit(__doc__)
    before, after = Path(argv[0]), Path(argv[1])
    out = Path(argv[argv.index("--out") + 1]) if "--out" in argv else after.parent / "render-diff"
    failed = 0
    for file in sorted(after.rglob("*.png")):
        name = file.relative_to(after)
        if not (before / name).exists():
            continue
        result = compare(before / name, file)
        if result is None:
            print(f"{name}: size differs")
            failed += 1
            continue
        delta, b, a = result
        over = int((delta > TOLERANCE).sum())
        share = over / delta.size
        if delta.max() == 0:
            continue
        print(f"{name}: max {delta.max()}, over {TOLERANCE}: {over} px ({share:.3%}), changed {int((delta > 0).sum())} px")
        if over:
            sheet(delta, b, a, out / name)
        failed += share > ALLOWED_SHARE
    if failed:
        print(f"{failed} image(s) beyond the render tolerance, sheets in {out}")
    sys.exit(1 if failed else 0)


main(sys.argv[1:])
