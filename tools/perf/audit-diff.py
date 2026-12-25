# /// script
# requires-python = ">=3.11"
# dependencies = ["pillow", "numpy"]
# ///
"""Before/after sheets of the tiles that changed between two TileAuditScenes renders (tools/build/gradle :desktopRender:renderExplore --tests "*TileAuditScenes").

uv run tools/perf/audit-diff.py [RENDER_DIR]: compares RENDER_DIR/audit-before with RENDER_DIR/audit (default
unsynced/app/explore), writes one sheet per audit sheet into RENDER_DIR/audit-diff with only the changed tiles,
each as a before|after pair, and prints the changed count, the cut texts and the unnamed controls per sheet.
A control is a layout node marked click with no quoted text of its own and no text or description node inside its bounds.
"""
import re
import shutil
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[2]
SHEET_MARGIN_DP = 16
PIXEL_DELTA = 40
CHANGED_PIXELS = 30
PAIR_GAP = 4
CELL_GAP = 24
CAPTION = 18
MAX_WIDTH = 2400
CUT = re.compile(r' cut "')


def tiles(layout: Path):
    found, right = [], 0.0
    for line in layout.read_text().splitlines():
        try:
            x, y, w, h = map(float, line.split()[:4])
        except ValueError:
            continue
        right = max(right, x + w)
        head = line.split('"')[0]
        if "#" in head:
            found.append((line.split("#", 1)[1].strip(), x, y, w, h))
    return found, right + SHEET_MARGIN_DP


def cuts(layout: Path) -> int:
    return sum(1 for line in layout.read_text().splitlines() if CUT.search(line))


def unnamed_controls(layout: Path) -> int:
    nodes = []
    for line in layout.read_text().splitlines():
        try:
            x, y, w, h = map(float, line.split()[:4])
        except ValueError:
            continue
        nodes.append((x, y, x + w, y + h, '"' in line, " click" in line.split('"')[0]))
    return sum(
        1
        for x0, y0, x1, y1, named, click in nodes
        if click and not named and not any(n and x0 - 0.5 <= nx0 and y0 - 0.5 <= ny0 and nx1 <= x1 + 0.5 and ny1 <= y1 + 0.5 for nx0, ny0, nx1, ny1, n, _ in nodes)
    )


def changed_pairs(name: str, before_dir: Path, after_dir: Path):
    found, width_dp = tiles(after_dir / f"audit-{name}.layout.txt")
    after = Image.open(after_dir / f"audit-{name}.png").convert("RGB")
    before = Image.open(before_dir / f"audit-{name}.png").convert("RGB")
    scale = after.width / width_dp
    pairs = []
    for tile, x, y, w, h in found:
        box = (int(x * scale), int(y * scale), int((x + w) * scale), int((y + h) * scale))
        b, a = before.crop(box), after.crop(box)
        delta = np.abs(np.asarray(a, int) - np.asarray(b, int)).max(axis=2)
        if (delta > PIXEL_DELTA).sum() > CHANGED_PIXELS:
            pairs.append((tile.removeprefix(f"{name} "), b, a))
    return pairs


def sheet(pairs, path: Path):
    font = ImageFont.load_default(size=14)
    rows, row, row_width = [], [], 0
    for pair in sorted(pairs, key=lambda p: (p[1].height, p[1].width)):
        width = 2 * pair[1].width + PAIR_GAP + CELL_GAP
        if row and row_width + width > MAX_WIDTH:
            rows.append(row)
            row, row_width = [], 0
        row.append(pair)
        row_width += width
    rows.append(row)
    width = max(sum(2 * p[1].width + PAIR_GAP + CELL_GAP for p in r) for r in rows)
    height = sum(max(p[1].height for p in r) + CAPTION + CELL_GAP for r in rows)
    out = Image.new("RGB", (width, height), (68, 68, 68))
    draw = ImageDraw.Draw(out)
    top = 0
    for r in rows:
        left = 0
        for tile, b, a in r:
            draw.text((left, top), tile, fill="white", font=font)
            out.paste(b, (left, top + CAPTION))
            out.paste(a, (left + b.width + PAIR_GAP, top + CAPTION))
            left += 2 * b.width + PAIR_GAP + CELL_GAP
        top += max(p[1].height for p in r) + CAPTION + CELL_GAP
    out.save(path)


def main():
    render = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "unsynced/app/explore"
    before_dir, after_dir, out_dir = render / "audit-before", render / "audit", render / "audit-diff"
    if not before_dir.is_dir():
        sys.exit(f"no {before_dir}: copy audit/ there before the change")
    shutil.rmtree(out_dir, ignore_errors=True)
    out_dir.mkdir()
    for layout in sorted(after_dir.glob("audit-*.layout.txt")):
        name = layout.name.removeprefix("audit-").removesuffix(".layout.txt")
        if not (before_dir / layout.name).exists():
            print(f"{name}: new, no before")
            continue
        pairs = changed_pairs(name, before_dir, after_dir)
        if not pairs:
            continue
        print(
            f"{name}: {len(pairs)} changed, cut {cuts(before_dir / layout.name)} -> {cuts(layout)}, "
            f"unnamed controls {unnamed_controls(before_dir / layout.name)} -> {unnamed_controls(layout)}"
        )
        sheet(pairs, out_dir / f"{name}.png")


if __name__ == "__main__":
    main()
