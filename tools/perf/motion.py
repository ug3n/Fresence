# /// script
# requires-python = ">=3.11"
# dependencies = ["numpy"]
# ///
"""Motion defects in a screen recording or a render video: placeholder frames, blinks, jumps, dropped frames.

Used by `tools/test/sheet motion`. Frames are gray, downscaled to WIDTH and split into CELL squares; values are 0-255 RMS.

`tools/run/android motion` uses two subcommands (exit 3 on failure). `timing FRAMESTATS... --hz N` judges the median of the
timing runs (dumps of `dumpsys gfxinfo framestats`, several dumps of one run may be concatenated) in display periods
against the hitch and freeze budgets of the flow; with `--marks` only the frames inside the action marks of the app
(`marks.txt` beside each dump) are judged, and `--start MS` keeps the start latency of a tapped flow apart. `gate VIDEO FRAMESTATS --hz N` judges the findings on the video of the
recording pass and prints its frame timing without judging it.
"""
import argparse
import hashlib
import json
import math
import re
import statistics
import struct
import subprocess
import sys
from dataclasses import dataclass, field, replace
from pathlib import Path
from random import Random

import numpy as np
from numpy.lib.stride_tricks import sliding_window_view

WIDTH = 180
CELL = 12
MOVE = 2.0
SPIKE = 18.0
FLAT = 6.0
TEXTURED = 12.0
BLINK_MS = 320
FLICKER_FRAMES = 3
FLICKER_PERIODS = 3.5
SUBPIXEL_REACH = 1.5
SUBPIXEL_STEP = 0.25
SUBPIXEL_EXPLAINED = 0.85
SUBPIXEL_FRAME = 12.0
RETURN_SHARE = 0.35
JUMP_PER_60HZ_FRAME = 12.0
JUMP_OVER_TYPICAL = 2.0
JUMP_OVER_SURROUNDING = 2.0
JUMP_CARRIED_SHARE = 0.98
SNAP = 15.0
MAX_PAN = 60
SLID_CELLS = 3
SCALE_MIN, SCALE_MAX = 0.9, 1.1
SCALED_MIN_MOVE = CELL // 2
SCALED_SPEED = 2 * CELL
PAN_GAIN = 0.7
EXPLAINED = 10.0
SECOND_LAYER_SHARE = 0.05
GAP_MS = 50
QUIET_MS = 120
MIN_FRAMES = 4
EDGE_RATIO = 2.5
EDGE_TRAVEL = 0.25
EDGE_MIN_STEPS = 3
EDGE_MIN_STEP_PX = 2
EDGE_MAX_STEP = 0.6
EDGE_BORDER = 0.25
STALL_MS = 25
DRAG_FRAMES = 10
DRAG_SPREAD = 1.5
PAN_PEAKS = 4
PAN_LEFT = 0.5
PAN_MARGINAL = 0.45
CUT_SHARE = 0.5
STEP_OVER_NEIGHBOURS = 1.6
STEP_MIN_PX = 2.0
HELD_PERIODS = 1.5
CRAWL_SHARE = 0.25
ALIAS_SPREAD = 3
ALIAS_OVER = 1.25
MIN_CELLS = {"placeholder": 4, "flicker": 2}
PASSING_GROUPS = 3
IDLE_GAP_MS = 500
IDLE_VSYNC_MS = 250
HITCH_PERIODS = 3
FREEZE_PERIODS = 6
RECORDING_ONLY = {"gap"}
SKIPPED_FRAME = 8
CORRUPT_FRAME_MS = 60_000
MARKS_FILE = "marks.txt"
MARK = re.compile(r"^action=(\S*) at=(\d+)", re.M)
MARK_LEAD_MS = 50
EARLY_WINDOW_MS = 50
OPEN_MARK_SETTLE_MS = 1000
DUMP_START = "Applications Graphics Acceleration Info"
WINDOW = re.compile(r"^\s*Window: (.+)$")
ROW = re.compile(r"^\d+(,-?\d+)+,?$")
RING_FRAMES = 120
TOUCH = re.compile(r"^touch=(\w+) at=(\d+)")
EPISODE = re.compile(r"^episode action=(\S+) samples=(\d+) overflow=(\d+)")
SAMPLE = re.compile(r"^sample action=(\S+) at=(\d+) value=(\S+) target=(\S+)")
SAMPLE_RECT = re.compile(r" rect=(\S+)")
START_WINDOW_MS = 1000
JUMP_OVER_NEIGHBOURS = 2.0
JUMP_FLOOR = 0.02
PLAN_EVENT_MS = 4
SWIPE_DEFAULT_MS = 300
TAP_HOLD_MS = 90
SLOWING_FROM = 0.75
FLICK_LIFT_SPEED = 0.6
DRAG_LIFT_SPEED = 0.0
DRAG_HOLD_MS = 60
SECOND_FINGER_MS = 16
CHAOS_REACH = 0.6
CHAOS_TAP_ONE_IN = 8
CHAOS_MAX_TAP_MS = 120
CHAOS_MAX_LEGS = 5
CHAOS_MAX_STEPS = 8
CHAOS_MIN_STEP_MS = 4
CHAOS_MAX_STEP_MS = 24
CHAOS_HOLD_ONE_IN = 4
CHAOS_MAX_HOLD_MS = 150
CHAOS_LONG_HOLD_ONE_IN = 10
CHAOS_MAX_LONG_HOLD_MS = 1200
CHAOS_JERK_ONE_IN = 4
CHAOS_JERK_MS = 4
CHAOS_MAX_GAP_MS = 700
LANDING_SLACK = 0.02
SYSTEM_FILE = "system.txt"
CLOCK_MAGIC = b"#VV1NSC0PET1ME2#"
CLOCK_MAGIC_LEGACY = b"#VV1NSC0PET1ME!#"
DUMP_CLOCKS = re.compile(r"Uptime: (\d+) Realtime: (\d+)")
FULL_FILE = "framestats-full.txt"
FRAME_ROWS_PAD_MS = 35
FRAME_ROWS_MAX = 40
EXPECT =re.compile(r"^(?P<kind>\w+) (?P<action>\w+)(?:#(?P<occurrence>[1-9]\d*))?(?: (?P<start>-?\d+)\.\.(?P<end>-?\d+) ms)?"
                    r" x (?P<x1>[\d.]+)\.\.(?P<x2>[\d.]+) y (?P<y1>[\d.]+)\.\.(?P<y2>[\d.]+): (?P<reason>\S.*)$")
EXPECT_USAGE = "<kind> <action>[#N] [<from>..<to> ms] x <x1>..<x2> y <y1>..<y2>: <reason>"
IME_SOURCE = re.compile(r"(?<![A-Za-z])m?[Tt]ype=(?:ITYPE_IME|ime)(?![A-Za-z_])")
SOURCE_FRAME = re.compile(r"(?<![A-Za-z])m?[Ff]rame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
SOURCE_VISIBLE = re.compile(r"(?<![A-Za-z])m?[Vv]isible=(true|false)")
BACK_RUNNING = re.compile(r"mBackAnimationInProgress=(true|false)")
BACK_TYPE = re.compile(r"mLastBackType=(?:TYPE_)?(\w+)")
FOCUS = re.compile(r"mCurrentFocus=(.*)")
SYSTEM_BACK_TYPES = {"RETURN_TO_HOME", "CROSS_ACTIVITY", "CROSS_TASK", "DIALOG_CLOSE"}
BACK_PROTO = re.compile(r"^backproto=([0-9a-f]*)$")
BACK_PROTO_FIELD = 12
BACK_PROTO_TYPES = {0: "DIALOG_CLOSE", 1: "RETURN_TO_HOME", 2: "CROSS_ACTIVITY", 3: "CROSS_TASK", 4: "CALLBACK"}
BACK_PROTO_WIRE = {1: 0, 2: 0, 3: 0, 4: 2, 5: 0}
WHOLE_SCREEN = (0.0, 1.0, 0.0, 1.0)
# The keyboard can grow between two samples (Gboard adds its number row as the focused field leaves) and a cell on
# its top edge holds keyboard pixels, so the sampled frame's top reaches this share of the screen higher.
IME_TOP_SLACK = 0.02
# The IME inset reads hidden as its slide out starts; the keys stay drawn for this long after that sample.
IME_LEAVE_SECONDS = 0.35
GRID_EPSILON = 1e-6
TEXT_WHITESPACE = b"\t\n\r"


@dataclass
class Finding:
    kind: str
    start: float
    end: float
    detail: str = ""
    cells: set = field(default_factory=set)
    box: tuple[float, float, float, float] | None = None

    def line(self) -> str:
        return f"{self.kind:<11} {self.start * 1000:6.0f}-{self.end * 1000:.0f} ms  {self.detail}"


def decode(video: str, region: str | None = None) -> tuple[np.ndarray, np.ndarray]:
    filters = []
    if region:
        x, y, w, h = region.split(",")
        filters.append(f"crop={w}:{h}:{x}:{y}")
    filters += [f"scale={WIDTH}:-2", "format=gray"]
    chain = ",".join(filters)
    probe = json.loads(subprocess.check_output(
        ["ffprobe", "-v", "error", "-select_streams", "v", "-show_entries", "frame=best_effort_timestamp_time",
         "-of", "json", video]))
    times = np.array([float(f["best_effort_timestamp_time"]) for f in probe["frames"]])
    first = subprocess.check_output(["ffmpeg", "-v", "error", "-i", video, "-vf", chain, "-frames:v", "1", "-f", "rawvideo", "-"])
    raw = subprocess.check_output(
        ["ffmpeg", "-v", "quiet", "-i", video, "-vf", chain, "-fps_mode", "passthrough", "-f", "rawvideo", "-"])
    frames = np.frombuffer(raw, np.uint8).reshape(-1, len(first) // WIDTH, WIDTH).astype(np.float32)
    count = min(len(frames), len(times))
    return frames[:count], times[:count]


def cells(frames: np.ndarray) -> np.ndarray:
    count, height, width = frames.shape
    rows, cols = height // CELL, width // CELL
    return frames[:, :rows * CELL, :cols * CELL].reshape(count, rows, CELL, cols, CELL).transpose(0, 1, 3, 2, 4)


def rms(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    return np.sqrt(((a - b) ** 2).mean(axis=(-1, -2)))


def shifted(frame: np.ndarray, dy: int, dx: int) -> np.ndarray:
    out = np.full_like(frame, np.nan)
    height, width = frame.shape
    out[max(dy, 0):height + min(dy, 0), max(dx, 0):width + min(dx, 0)] = \
        frame[max(-dy, 0):height + min(-dy, 0), max(-dx, 0):width + min(-dx, 0)]
    return out


CARRIED_KEPT = 64
carried_cache: dict[tuple, np.ndarray] = {}


def carried(previous: np.ndarray, current: np.ndarray) -> np.ndarray:
    """The previous frame moved by the scroll or pager pan that best explains the current one, NaN where nothing
    was carried in. The placeholder and flicker passes ask for the same pair of frames, so the answer is kept by the
    content of the pair; callers only read it."""
    key = tuple((frame.shape, frame.dtype.str, hashlib.blake2b(np.ascontiguousarray(frame), digest_size=16).digest()) for frame in (previous, current))
    if key not in carried_cache:
        if len(carried_cache) >= CARRIED_KEPT:
            del carried_cache[next(iter(carried_cache))]
        carried_cache[key] = carry(previous, current)
    return carried_cache[key]


def carry(previous: np.ndarray, current: np.ndarray) -> np.ndarray:
    still = rms(previous, current)
    if still <= MOVE:
        return previous
    best = best_pan(previous, current, np.ones(previous.shape, bool), still * PAN_GAIN, previous)
    unexplained = ~(np.abs(best - current) < EXPLAINED)
    if unexplained.mean() > SECOND_LAYER_SHARE and not np.isnan(best - current)[unexplained].all():
        second = best_pan(previous, current, unexplained, np.sqrt(np.nanmean(((best - current)[unexplained]) ** 2)) * PAN_GAIN, None)
        if second is not None:
            best = np.where(unexplained & (np.abs(second - current) < EXPLAINED), second, best)
    return best


def best_pan(previous: np.ndarray, current: np.ndarray, where: np.ndarray, limit: float, default: np.ndarray | None) -> np.ndarray | None:
    best = default
    height, width = previous.shape
    vertical = min(MAX_PAN, height - 1)
    horizontal = min(MAX_PAN, width - 1)
    for dy, dx in [(d, 0) for d in range(-vertical, vertical + 1)] + [(0, d) for d in range(-horizontal, horizontal + 1)]:
        moved = shifted(previous, dy, dx)
        error = np.sqrt(np.nanmean(((moved - current)[where]) ** 2)) if (where & ~np.isnan(moved)).any() else np.inf
        if error < limit:
            best, limit = moved, error
    return best


def pan(previous: np.ndarray, current: np.ndarray, layers: int = 1) -> tuple[tuple[int, int], np.ndarray]:
    """The shift of the moving layer between two frames, from the peaks of their phase correlation, and the change it
    leaves per pixel: each pixel is matched by the unmoved previous frame or by it shifted by one of up to `layers`
    shifts, the largest layer first; a pixel nothing was carried into by the unmoved one."""
    height, width = previous.shape
    window = np.outer(np.hanning(height), np.hanning(width))
    before = np.fft.rfft2((previous - previous.mean()) * window)
    after = np.fft.rfft2((current - current.mean()) * window)
    cross = after * np.conj(before)
    surface = np.fft.irfft2(cross / np.maximum(np.abs(cross), 1e-6), s=previous.shape)
    still = np.abs(previous - current)
    best = (0, 0), still
    peaks: list[tuple[int, int]] = []
    for flat in np.argsort(surface, axis=None)[::-1][:PAN_PEAKS * 16]:
        y, x = divmod(int(flat), width)
        dy, dx = (y if y <= height // 2 else y - height), (x if x <= width // 2 else x - width)
        if all(abs(dy - py) + abs(dx - px) > 2 for py, px in peaks):
            peaks.append((dy, dx))
        if len(peaks) == PAN_PEAKS:
            break
    moved = {peak: np.abs(shifted(previous, *peak) - current) for peak in peaks}
    for layer in range(layers):
        _, base = best
        for peak, error in moved.items():
            left = np.fmin(error, base)
            if (left ** 2).mean() < (best[1] ** 2).mean():
                best = (peak if layer == 0 else best[0]), left
    return best


def edge_candidates(frame: np.ndarray, axis: int) -> list[int]:
    """The column (axis 0) or row (axis 1) with the strongest mean pixel gradient across the frame, if it stands out:
    the straight border of a page or sheet."""
    along = np.abs(np.diff(frame, axis=1)).mean(axis=0) if axis == 0 else np.abs(np.diff(frame, axis=0)).mean(axis=1)
    strongest = int(np.argmax(along))
    return [strongest] if along[strongest] >= EDGE_RATIO * max(float(np.median(along)), 1.0) else []


@dataclass
class Edge:
    axis: int
    size: int
    path: dict[int, int]

    def covers(self, index: int, row: int, col: int) -> bool:
        """The cell lies in the area the edge has swept since it appeared, plus a cell of tolerance."""
        first, last = min(self.path), max(self.path)
        if not first <= index <= last + 1:
            return False
        start, now = self.path[first], self.path[min(index, last)]
        if start < EDGE_BORDER * self.size:
            start = 0
        elif start > (1 - EDGE_BORDER) * self.size:
            start = self.size
        low, high = sorted((start, now))
        cell = col if self.axis == 0 else row
        return cell * CELL < high + CELL and (cell + 1) * CELL > low - CELL


def edges(frames: np.ndarray) -> list[Edge]:
    """Straight borders that travel one way across at least EDGE_TRAVEL of the frame in consecutive frames (a page or
    sheet covering or uncovering the screen). A frame the recorder repeated keeps the position."""
    found = []
    for axis in (0, 1):
        size = frames.shape[2 if axis == 0 else 1]
        candidates = [edge_candidates(frame, axis) for frame in frames]
        for direction in (1, -1):
            previous: list[tuple[int, list]] = []
            paths, extended = [], set()
            for index, positions in enumerate(candidates):
                current = []
                for position in positions:
                    options = [(before, path) for before, path in previous if 0 <= (position - before) * direction <= EDGE_MAX_STEP * size]
                    _, path = max(options, key=lambda o: (o[0] - o[1][0][1]) * direction, default=(0, []))
                    extended.add(id(path))
                    path = path + [(index, position)]
                    paths.append(path)
                    current.append((position, path))
                previous = current
            for path in paths:
                travel = (path[-1][1] - path[0][1]) * direction
                steps = sum(abs(b[1] - a[1]) >= EDGE_MIN_STEP_PX for a, b in zip(path, path[1:]))
                if id(path) not in extended and travel >= EDGE_TRAVEL * size and steps >= EDGE_MIN_STEPS:
                    found.append(Edge(axis, size, dict(path)))
    return found


def placeholders(frames: np.ndarray, times: np.ndarray, borders: list[Edge] | None = None) -> list[Finding]:
    """A textured cell goes flat (an empty fill, a bare disc) for up to BLINK_MS and is textured again. A flat area
    that a scroll or pager pan carried into the cell, or that a page covering or uncovering the screen brought, is not
    one. The page moves by the step of its border, which is known even when the room under it moves at another speed
    and no single pan explains the frame."""
    borders = borders or []
    texture = cells(frames).std(axis=(-1, -2))
    flat = texture < FLAT
    before = np.full_like(texture, np.nan)
    before[1:] = texture[:-1]
    for index in np.nonzero((flat[1:] & (texture[:-1] > TEXTURED)).any(axis=(1, 2)))[0] + 1:
        before[index] = cells(carried(frames[index - 1], frames[index])[None])[0].std(axis=(-1, -2))
        for edge in borders:
            if index in edge.path and index - 1 in edge.path:
                step = edge.path[index] - edge.path[index - 1]
                with_page = shifted(frames[index - 1], *((0, step) if edge.axis == 0 else (step, 0)))
                before[index] = np.fmin(before[index], cells(with_page[None])[0].std(axis=(-1, -2)))
    found = []
    for row, col in np.ndindex(texture.shape[1:]):
        index = 1
        while index < len(frames):
            if not flat[index, row, col] or not before[index, row, col] > TEXTURED:
                index += 1
                continue
            end = index
            while end + 1 < len(frames) and flat[end + 1, row, col]:
                end += 1
            after = end + 1
            blink = after < len(frames) and texture[after, row, col] > TEXTURED and times[after] - times[index] <= BLINK_MS / 1000
            if blink and not any(edge.covers(index, row, col) for edge in borders) and not moved_away(frames[index - 1], frames[index], row, col) \
                    and not slid(frames[index - 1], frames[index], row, col):
                found.append(Finding("placeholder", times[index], times[after], cells={(row, col)}))
            index = after
    return found


def moved_away(previous: np.ndarray, current: np.ndarray, row: int, col: int) -> bool:
    """The cell's picture is found up to MAX_PAN px away along one axis in the current frame: a layer slid on while the
    rest of the frame held still (rows of a sheet coming out from under a fixed bar), which no pan of the whole frame
    explains, and uncovered what lay behind it. A move of half a pixel counts, an offset where the previous frame
    repeats the picture (a periodic texture) does not."""
    for axis in (0, 1):
        before, after = np.moveaxis(previous, axis, 0), np.moveaxis(current, axis, 0)
        start, across = (row, col) if axis == 0 else (col, row)
        top, left = start * CELL, across * CELL
        picture = before[top:top + CELL, left:left + CELL]
        pictures = [picture]
        if top + CELL < len(before):
            pictures.append((picture + before[top + 1:top + CELL + 1, left:left + CELL]) / 2)
        for at in range(max(top - MAX_PAN, 0), min(top + MAX_PAN, len(after) - CELL) + 1):
            if at != top and rms(picture, before[at:at + CELL, left:left + CELL]) >= EXPLAINED \
                    and min(rms(p, after[at:at + CELL, left:left + CELL]) for p in pictures) < EXPLAINED:
                return True
    return False


def slid(previous: np.ndarray, current: np.ndarray, row: int, col: int, reach: int = MAX_PAN) -> bool:
    """The cell is part of a textured block of SLID_CELLS cells along one axis that moved as one between the frames:
    the current block is the previous picture up to MAX_PAN px away (or half a pixel past it), the cell itself
    included. Content of a sheet sliding under a fixed bar crosses the cells while the rest of the frame holds still,
    so no pan of the whole frame explains it. The block may end inside the cell at a fixed edge (a list clipped above
    a fixed row): past the edge the cell holds what it held. A cell that blanked or showed another picture inside the
    moving block still differs from where its picture came from."""
    scroll = pan(previous, current)[0]
    for axis in (0, 1):
        before, after = np.moveaxis(previous, axis, 0), np.moveaxis(current, axis, 0)
        start, across = (row, col) if axis == 0 else (col, row)
        left = across * CELL
        for first in (start - SLID_CELLS + 1, start):
            top, bottom = first * CELL, (first + SLID_CELLS) * CELL
            if top < 0 or bottom > len(after):
                continue
            block = after[top:bottom, left:left + CELL]
            still = before[top:bottom, left:left + CELL]
            cell = slice((start - first) * CELL, (start - first + 1) * CELL)
            shifts = np.arange(-reach, reach + 1)
            shifts = shifts[(shifts != 0) & (top - shifts >= 0) & (bottom - shifts + 1 <= len(before))]
            if not len(shifts):
                continue
            rows = (top - shifts)[:, None] + np.arange(bottom - top)
            source = before[rows, left:left + CELL]
            moved = np.concatenate([source, (source + before[rows + 1, left:left + CELL]) / 2])
            uncovered = np.tile(np.where(np.abs(shifts - scroll[axis]) <= 1, shifts, 0), 2)
            flat_moved = moved.reshape(len(moved), -1)
            judged = (flat_moved.std(axis=1) > TEXTURED) & (np.sqrt(((flat_moved - still.reshape(-1)) ** 2).mean(axis=1)) >= EXPLAINED)
            if judged.any() and explained_blocks(moved[judged], still, block, cell, uncovered[judged]).any():
                return True
    return False


def explained_up_to_edge(moved: np.ndarray, still: np.ndarray, block: np.ndarray, cell: slice, uncovered: int) -> bool:
    """The block is the moved picture, or the moved picture cut at a line inside the cell with the unmoved picture
    past the cut on either side, within EXPLAINED over the block and over the cell. When the block moved with the
    scroll of the whole frame by `uncovered` rows, content moving away from the cut uncovers that many rows beside it
    (a list scrolling down from under a fixed bar) that the previous frame hid under the unmoved picture: those rows
    are not judged. The cut is then a line both frames show, or any flat stretch of the list would pass for the bar."""
    return bool(explained_blocks(moved[None], still, block, cell, np.array([uncovered]))[0])


def explained_blocks(moved: np.ndarray, still: np.ndarray, block: np.ndarray, cell: slice, uncovered: np.ndarray) -> np.ndarray:
    """`explained_up_to_edge` of many moved pictures at once: moved is (candidates, rows, columns), uncovered one
    value per candidate. Sums of the row errors over the head and the tail of a cut come from prefix sums, so every
    cut of every candidate is judged in one pass."""
    off = ((moved - block) ** 2).mean(axis=2)
    held = ((still - block) ** 2).mean(axis=1)
    limit = EXPLAINED ** 2
    explained = (off.mean(axis=1) < limit) & (off[:, cell].mean(axis=1) < limit)
    lines = (np.abs(np.diff(still.mean(axis=1))) > EXPLAINED) & (np.abs(np.diff(block.mean(axis=1))) > EXPLAINED)
    size, first, last = off.shape[1], cell.start, cell.stop
    on_sum = np.concatenate((np.zeros((len(off), 1)), np.cumsum(off, axis=1, dtype=np.float64)), axis=1)
    held_sum = np.broadcast_to(np.concatenate(([0.0], np.cumsum(held, dtype=np.float64))), on_sum.shape)
    edges = np.arange(first + 1, last)[None, :]
    cut = lines[edges - 1]
    depth, behind = np.abs(uncovered)[:, None], uncovered[:, None]

    def at(sums: np.ndarray, index: np.ndarray) -> np.ndarray:
        return np.take_along_axis(sums, np.broadcast_to(index, (len(sums), index.shape[1])), axis=1)

    for moved_head in (True, False):
        if moved_head:
            skip = cut & (behind < 0)
            gap_from = np.maximum(edges - depth, 0)
            gap_to = np.broadcast_to(edges, skip.shape)
            gap_from_cell = np.maximum(edges - depth, first)
            moving = np.broadcast_to(edges, skip.shape)
            head, tail = on_sum, held_sum
        else:
            skip = cut & (behind > 0)
            gap_from = np.broadcast_to(edges, skip.shape)
            gap_to = np.minimum(edges + depth, size)
            gap_from_cell = gap_from
            moving = size - edges
            head, tail = held_sum, on_sum
        gap_to_cell = np.minimum(gap_to, last)
        gap = np.where(skip, gap_to - gap_from, 0)
        gap_cell = np.where(skip, gap_to_cell - gap_from_cell, 0)
        gap_off = np.where(skip, at(on_sum, gap_to) - at(on_sum, gap_from), 0.0)
        gap_off_cell = np.where(skip, at(on_sum, gap_to_cell) - at(on_sum, gap_from_cell), 0.0)
        total = at(head, edges) + (tail[:, size:size + 1] - at(tail, edges)) - gap_off
        in_cell = (at(head, edges) - head[:, first:first + 1]) + (tail[:, last:last + 1] - at(tail, edges)) - gap_off_cell
        judged = size - gap
        judged_cell = (last - first) - gap_cell
        ok = (moving - gap > 0) & (total < limit * np.maximum(judged, 1)) & ((judged_cell == 0) | (in_cell < limit * np.maximum(judged_cell, 1)))
        explained |= ok.any(axis=1)
    return explained


def flickers(frames: np.ndarray, times: np.ndarray) -> list[Finding]:
    """A cell jumps to another picture and comes back to nearly the first within FLICKER_FRAMES (a stale or glyph frame)
    and FLICKER_PERIODS frame periods. A recording hole between the two stretches the frames that follow it over its
    length, and a page held across it that moves back afterwards is a reversal, not a blink.

    A cell an object flies through also leaves and returns. Over a flat background (a scrim, an empty surface) that is
    normal motion, so only a textured cell counts; over a textured one the background has usually moved on meanwhile
    (a fading scrim, a scrolling list), so the return must be much closer than the jump.
    """
    grid = cells(frames)
    texture = grid.std(axis=(-1, -2))
    reach = pan_reach(times)
    span = FLICKER_PERIODS * np.median(np.diff(times)) if len(times) > 1 else np.inf
    found = []
    for before in range(len(frames) - 2):
        step = rms(grid[before], grid[before + 1])
        spiking = (step > SPIKE) & (texture[before] > TEXTURED)
        if spiking.any():
            moved = cells(carried(frames[before], frames[before + 1])[None])[0]
            unexplained = np.isnan(moved).any(axis=(-1, -2))
            step = np.where(unexplained, 0.0, np.minimum(step, rms(np.nan_to_num(moved), grid[before + 1])))
            spiking &= step > SPIKE
        for row, col in zip(*np.nonzero(spiking)):
            for after in range(before + 2, min(before + 2 + FLICKER_FRAMES, len(frames))):
                if times[after] - times[before + 1] > span:
                    break
                if rms(grid[before, row, col], grid[after, row, col]) < step[row, col] * RETURN_SHARE:
                    if not slid(frames[before], frames[before + 1], row, col):
                        moving = nudged(frames[before], frames[before + 1], row, col) \
                            or passed_through(frames[before:before + 3], row, col, reach[before:before + 2]) \
                            or (rms(frames[before], frames[before + 1]) <= SUBPIXEL_FRAME
                                and subpixel_residual(frames[before], frames[before + 1], row, col) <= SUBPIXEL_EXPLAINED * step[row, col])
                        kind = "passed" if moving else "flicker"
                        found.append(Finding(kind, times[before + 1], times[after], cells={(row, col)}))
                    break
    return found


def subpixel_residual(previous: np.ndarray, current: np.ndarray, row: int, col: int) -> float:
    """The RMS change of the cell left after the previous picture is moved by the best shift of at most SUBPIXEL_REACH
    px along each axis, in steps of SUBPIXEL_STEP (bilinear). A page that slows to rest and is pulled back by the next
    touch moves by fractions of a pixel of the scaled frame, which changes a textured cell as much as a blink does."""
    top, left = row * CELL, col * CELL
    height, width = previous.shape
    ys, xs = np.mgrid[top:top + CELL, left:left + CELL].astype(np.float32)
    cell = current[top:top + CELL, left:left + CELL]
    offsets = np.arange(-SUBPIXEL_REACH, SUBPIXEL_REACH + SUBPIXEL_STEP / 2, SUBPIXEL_STEP)
    best = np.inf
    for dy in offsets:
        for dx in offsets:
            y, x = np.clip(ys - dy, 0, height - 1), np.clip(xs - dx, 0, width - 1)
            y0, x0 = np.floor(y).astype(int), np.floor(x).astype(int)
            y1, x1 = np.minimum(y0 + 1, height - 1), np.minimum(x0 + 1, width - 1)
            fy, fx = y - y0, x - x0
            moved = previous[y0, x0] * (1 - fy) * (1 - fx) + previous[y0, x1] * (1 - fy) * fx \
                + previous[y1, x0] * fy * (1 - fx) + previous[y1, x1] * fy * fx
            best = min(best, float(np.sqrt(((moved - cell) ** 2).mean())))
    return best


def nudged(previous: np.ndarray, current: np.ndarray, row: int, col: int) -> bool:
    """The cell is its previous picture moved by up to a pixel along one axis: every pixel lies between the previous
    pixel and its neighbour on one side, give or take FLAT. A sharp edge that shifts by a phone pixel or two and back
    changes a cell of the scaled-down frame as much as a blink does."""
    top, left = row * CELL, col * CELL
    cell = current[top:top + CELL, left:left + CELL]
    held = previous[top:top + CELL, left:left + CELL]
    for dy, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        if top - dy < 0 or left - dx < 0 or top - dy + CELL > len(previous) or left - dx + CELL > previous.shape[1]:
            continue
        neighbour = previous[top - dy:top - dy + CELL, left - dx:left - dx + CELL]
        outside = np.maximum(np.minimum(held, neighbour) - cell, 0) + np.maximum(cell - np.maximum(held, neighbour), 0)
        if np.sqrt((outside ** 2).mean()) < FLAT:
            return True
    return False


def pan_reach(times: np.ndarray) -> np.ndarray:
    """MAX_PAN per frame interval, times the frame periods it spans: content keeps its speed across a frame the
    recording dropped and lands that much further."""
    gaps = np.diff(times)
    if len(gaps) == 0:
        return np.zeros(0, dtype=int)
    periods = np.clip(np.rint(gaps / np.median(gaps)), 1, FLICKER_FRAMES)
    return (MAX_PAN * periods).astype(int)


def passed_through(three: np.ndarray, row: int, col: int, reach: np.ndarray | None = None) -> bool:
    """The cell's picture moved on into the jump frame and the picture it jumped to moves on into the next one: content
    passing through the cell faster than a cell a frame, one that slides out from under a fixed bar included, where
    nothing in the frame before shows where the new picture came from. A blink leaves no picture that moves on, and the
    jump back out of one starts from a picture that did not come from anywhere."""
    before, spike, following = three
    into, out = reach if reach is not None else (MAX_PAN, MAX_PAN)
    return travelled(before, spike, row, col, into) \
        and (travelled(spike, following, row, col, out) or slid(spike, following, row, col, out))


def travelled(spike: np.ndarray, following: np.ndarray, row: int, col: int, reach: int = MAX_PAN) -> bool:
    """The textured picture of the cell is found again further along one axis in the next frame. The picture may end
    at a fixed edge inside the cell (a list clipped under a bar), with at least half of it moving; past the edge the
    cell holds what it held. A picture that scales on its way is found again by scaled()."""
    limit = FLAT ** 2
    for axis in (0, 1):
        jumped, next_frame = np.moveaxis(spike, axis, 0), np.moveaxis(following, axis, 0)
        start, across = (row, col) if axis == 0 else (col, row)
        top, left = start * CELL, across * CELL
        if top < 1 or top + CELL + 1 > len(next_frame):
            continue
        picture = jumped[top:top + CELL, left:left + CELL]
        held = row_misses(picture, next_frame, top, left)
        for at in range(max(top - reach, 1), min(top + reach, len(next_frame) - CELL - 1) + 1):
            if abs(at - top) < 2 or rms(picture, jumped[at:at + CELL, left:left + CELL]) < EXPLAINED:
                continue
            moved = row_misses(picture, next_frame, at, left)
            for cut in range(CELL // 2 + 1):
                for fixed, moving in ((slice(0, cut), slice(cut, CELL)), (slice(CELL - cut, CELL), slice(0, CELL - cut))):
                    misses = np.concatenate([held[fixed], moved[moving]])
                    if misses.mean() < limit and held[moving].mean() >= limit and picture[moving].std() > TEXTURED:
                        return True
    return scaled(spike, following, row, col, reach)


def scaled(spike: np.ndarray, following: np.ndarray, row: int, col: int, reach: int) -> bool:
    """The textured picture of the cell, resized by SCALE_MIN to SCALE_MAX, is found again at least SCALED_MIN_MOVE px
    away along an axis, within SCALED_SPEED px a frame period (`reach` counts MAX_PAN per period), on both axes in the
    next frame: an object flying and shrinking or growing at once, like a photo flying to a button. The pixels of the
    next frame count as the range they span give or take a pixel, as in row_misses, and the match is tighter than a
    rigid one, as a resized small picture fits many textures."""
    reach = reach * SCALED_SPEED // MAX_PAN
    top, left = row * CELL, col * CELL
    picture = spike[top:top + CELL, left:left + CELL]
    if picture.std() <= TEXTURED or rms(picture, following[top:top + CELL, left:left + CELL]) < EXPLAINED:
        return False
    y0, x0 = max(top - reach, 0), max(left - reach, 0)
    window = np.pad(following[y0:top + CELL + reach, x0:left + CELL + reach], 1, mode="edge")
    height, width = window.shape[0] - 2, window.shape[1] - 2
    near = np.stack([window[dy:dy + height, dx:dx + width] for dy in range(3) for dx in range(3)])
    for size in range(round(CELL * SCALE_MIN), round(CELL * SCALE_MAX) + 1):
        if min(height, width) < size:
            continue
        resized = resize(picture, size)
        low = sliding_window_view(near.min(axis=0), (size, size))
        high = sliding_window_view(near.max(axis=0), (size, size))
        outside = np.maximum(low - resized, 0) + np.maximum(resized - high, 0)
        error = (outside ** 2).mean(axis=(-1, -2))
        dy = (y0 - top + np.arange(error.shape[0]) + (size - CELL) / 2)[:, None]
        dx = (x0 - left + np.arange(error.shape[1]) + (size - CELL) / 2)[None, :]
        error[np.maximum(abs(dy), abs(dx)) < SCALED_MIN_MOVE] = np.inf
        if error.min() < (FLAT / 2) ** 2:
            return True
    return False


def resize(picture: np.ndarray, size: int) -> np.ndarray:
    at = (np.arange(size) + 0.5) * len(picture) / size - 0.5
    first = np.clip(np.floor(at).astype(int), 0, len(picture) - 1)
    second = np.minimum(first + 1, len(picture) - 1)
    share = np.clip(at - first, 0, 1)
    rows = picture[first] * (1 - share)[:, None] + picture[second] * share[:, None]
    return rows[:, first] * (1 - share) + rows[:, second] * share


def row_misses(picture: np.ndarray, frame: np.ndarray, at: int, left: int) -> np.ndarray:
    """Per row of the picture, the mean square of how far its pixels fall outside the range the frame holds at that
    place give or take a pixel along the rows: a picture moved by a fraction of a pixel stays inside it."""
    rows = len(picture)
    near = np.stack([frame[at + shift:at + shift + rows, left:left + picture.shape[1]] for shift in (-1, 0, 1)])
    outside = np.maximum(near.min(axis=0) - picture, 0) + np.maximum(picture - near.max(axis=0), 0)
    return (outside ** 2).mean(axis=1)


def merge(found: list[Finding]) -> list[Finding]:
    """Cells that blink on the same frames are one defect; a lone cell or a blink of its own timing is content."""
    merged: list[Finding] = []
    for finding in sorted(found, key=lambda f: (f.kind, f.start, f.end)):
        last = merged[-1] if merged else None
        if last and (last.kind, last.start, last.end) == (finding.kind, finding.start, finding.end):
            last.end = max(last.end, finding.end)
            last.cells |= finding.cells
        else:
            merged.append(finding)
    merged = [f for f in merged if f.kind in MIN_CELLS and len(f.cells) >= MIN_CELLS[f.kind] and not passing(f, merged)]
    for finding in merged:
        rows = [r for r, _ in finding.cells]
        cols = [c for _, c in finding.cells]
        finding.detail = (f"{len(finding.cells)} cells, x {min(cols) * CELL}-{(max(cols) + 1) * CELL} "
                          f"y {min(rows) * CELL}-{(max(rows) + 1) * CELL} of {WIDTH} px wide")
    return merged


def passing(finding: Finding, found: list[Finding]) -> bool:
    """An object flying over a textured background makes cells along its path flicker one after another: several
    overlapping flicker groups with staggered timing, the cells content was seen passing through included. A real blink
    comes and goes on the same frames everywhere."""
    if finding.kind != "flicker":
        return False
    staggered = {(f.start, f.end) for f in found
                 if f.kind in ("flicker", "passed") and f.start <= finding.end and finding.start <= f.end}
    return len(staggered) >= PASSING_GROUPS


def transitions(frames: np.ndarray, times: np.ndarray) -> list[Finding]:
    """Runs of whole-frame change, each judged for jumps and dropped frames.

A jump is a frame that changes far more than the transition's typical frame: an instant state change, or an eased tween
whose fastest frame is its first. A spring from rest has no such frame. A change too short to judge that still moves much
of the frame is a snap: a state switched with no motion at all.
"""
    change = np.concatenate([[0.0], rms(frames[1:], frames[:-1])])
    moving = change > MOVE
    found = []
    index = 1
    while index < len(frames):
        if not moving[index]:
            index += 1
            continue
        start = end = index
        while end + 1 < len(frames) and (moving[end + 1] or moves_soon(moving, times, end + 1)):
            end += 1
        index = end + 1
        if end - start + 1 >= MIN_FRAMES:
            found += judge(change[start:end + 1], times[start - 1:end + 1], frames[start - 1:end + 1])
        elif change[start:end + 1].max() > SNAP:
            steps = ", ".join(f"{c:.0f}" for c in change[start:end + 1])
            found.append(Finding("snap", times[start - 1], times[end], f"{end - start + 1} frames, RMS {steps}"))
    return found


def moves_soon(moving: np.ndarray, times: np.ndarray, index: int) -> bool:
    later = index
    while later < len(moving) and times[later] - times[index] < QUIET_MS / 1000:
        if moving[later]:
            return True
        later += 1
    return False


def speeds(change: np.ndarray, spans: np.ndarray) -> np.ndarray:
    """Change per 60 Hz frame. A frame that arrives after a stalled one carries the motion the stall held back, so the
    two share their speed: the catch-up after a dropped frame is not a jump. The recorder may show the same stall as a
    duplicate frame at the normal spacing: a held frame after a moving one, followed by a step of at most twice the
    step before it. That step holds at most two frames of the pace before the held frame, so it reads at that pace. When
    the compositor latches the late buffer and drops the next one, the doubled step comes one frame later: a step at the
    pace, then one of at most twice it, the two together within three frames of the pace, and both read at that pace."""
    speed = change / np.maximum(spans * 60, 1)
    for at in np.nonzero(spans[:-1] > STALL_MS / 1000)[0]:
        speed[at] = speed[at + 1] = (change[at] + change[at + 1]) / ((spans[at] + spans[at + 1]) * 60)
    before = np.concatenate([[0.0], speed[:-1]])[:-1]
    duplicate = (change[:-1] < MOVE) & (before > MOVE) & (change[1:] > MOVE) & (speed[1:] <= 2 * before)
    for at in np.nonzero(duplicate[:-1])[0]:
        pace, first, second = before[at], speed[at + 1], speed[at + 2]
        if change[at + 2] > MOVE and second <= 2 * pace and first + second <= 3 * pace:
            speed[at + 2] = min(second, pace)
    speed[1:][duplicate] = np.minimum(speed[1:][duplicate], before[duplicate])
    return speed


def steady(per_frame: np.ndarray) -> np.ndarray:
    """Frames inside a run of at least DRAG_FRAMES moving frames whose speed stays within DRAG_SPREAD of each other:
    content following a pointer that moves at a steady speed. A jump is a skip of a few frames, not such a run."""
    inside = np.zeros(len(per_frame), bool)
    moving = np.nonzero(per_frame > MOVE)[0]
    for first in range(len(moving)):
        last = first
        while last + 1 < len(moving) and moving[last + 1] - moving[last] <= 2 and \
                per_frame[moving[first:last + 2]].max() <= DRAG_SPREAD * per_frame[moving[first:last + 2]].min():
            last += 1
        if last - first + 1 >= DRAG_FRAMES:
            inside[moving[first:last + 1]] = True
    return inside


def stands_out(per_frame: np.ndarray, candidates: np.ndarray) -> np.ndarray:
    """Candidates that stand over their surroundings. A run of consecutive candidates is compared with the frames just
    outside it, so a jump spread over two big frames stays one; a run whose slowest frame is not over
    JUMP_OVER_SURROUNDING times the larger outside step is fast motion with pacing noise."""
    kept = candidates.copy()
    at = 0
    while at < len(candidates):
        if not candidates[at]:
            at += 1
            continue
        end = at
        while end + 1 < len(candidates) and candidates[end + 1]:
            end += 1
        outside = [per_frame[i] for i in (at - 1, end + 1) if 0 <= i < len(per_frame)]
        if outside and per_frame[at:end + 1].min() <= JUMP_OVER_SURROUNDING * max(outside):
            kept[at:end + 1] = False
        at = end + 1
    return kept


def slides(change: np.ndarray, spans: np.ndarray, frames: np.ndarray, candidates: np.ndarray) -> np.ndarray:
    """A frame the shifted previous frame explains is motion when its step is in line with the shifted frames next to
    it, however much it changes: a page at the peak of its spring. A step out of line (a doubled step) is a jump, and
    so is a frame between two shifted ones where no shift explains most of what changed (a cut).

    A step is compared with the nearest shifted frame on each side that moves the same way; a neighbour moving another
    way follows another layer (a scaled page, the room behind a back gesture), so that side has none. A doubled step
    stands over both neighbours, so acceleration out of a turn is motion. Held frames (still, late, or moving under a
    quarter of the step after them) and the step that catches up share one rate: content that keeps its place in time is a hitch for the frame timing, not a jump.
    A step is in line when the neighbours' step explains the frame as well (a wrong correlation peak), or when it and
    an adjacent step together keep the pace of the frames around them, the short one at least a third of the long one
    (a display faster than the recorder puts one or two of its frames into each recorded one). With one neighbour a
    frame can only lose a jump, with none it keeps what the change alone says. A frame whose best pan leaves over
    PAN_MARGINAL of its change (a note that shrinks while it flies) has no trustworthy step: it keeps what the change
    alone says."""
    moving = change > MOVE
    shifts = np.full((len(change), 2), np.nan)
    shifts[~moving] = 0.0
    cut = np.zeros(len(change), bool)
    best_pans = np.zeros((len(change), 2))
    marginal = np.zeros(len(change), bool)
    for at in np.nonzero(moving)[0]:
        shift, left = pan(frames[at], frames[at + 1])
        best_pans[at] = shift
        marginal[at] = np.sqrt((left ** 2).mean()) > PAN_MARGINAL * change[at]
        if np.sqrt((left ** 2).mean()) <= PAN_LEFT * change[at]:
            shifts[at] = shift
        else:
            _, layered = pan(frames[at], frames[at + 1], layers=2)
            changed = (np.abs(frames[at + 1] - frames[at]) > EXPLAINED).mean()
            cut[at] = (layered > EXPLAINED).mean() > CUT_SHARE * changed
    steps = np.hypot(shifts[:, 0], shifts[:, 1])
    periods = np.maximum(spans / np.median(spans), 1)
    rate = np.where(spans > QUIET_MS / 1000, np.nan, steps / periods)
    held = periods > HELD_PERIODS
    caught_up = rate.copy()
    for at in np.nonzero(moving)[0]:
        first = at
        while first > 0 and not np.isnan(rate[first - 1]) and \
                (not moving[first - 1] or held[first - 1] or steps[first - 1] < CRAWL_SHARE * steps[at]):
            first -= 1
        if first < at:
            caught_up[at] = steps[first:at + 1].sum() / periods[first:at + 1].sum()

    def same_way(a: int, b: int) -> bool:
        return float(np.dot(shifts[a], shifts[b])) > 0.5 * steps[a] * steps[b]

    def neighbour(at: int, way: int) -> int | None:
        near = at + way
        while 0 <= near < len(change) and not moving[near]:
            near += way
        if 0 <= near < len(change) and not np.isnan(rate[near]) and same_way(at, near):
            return near
        return None

    def in_line_with(at: int, around: list[int]) -> bool:
        """The best single pan of a frame no pan explains well (a page that shrinks or fades while it moves) goes the
        way of its neighbours' shifts and is not over STEP_OVER_NEIGHBOURS times their larger step: the fit is
        marginal, the motion goes on. A cut is a frame whose pan goes another way or is far larger."""
        step = float(np.hypot(*best_pans[at]))
        return all(float(np.dot(best_pans[at], shifts[n])) > 0 for n in around) \
            and step <= STEP_OVER_NEIGHBOURS * steps[around].max() + STEP_MIN_PX

    def paced(at: int, other: int) -> bool:
        pair = sorted((at, other))
        short, long = sorted((steps[at], steps[other]))
        outer = [n for n in (neighbour(pair[0], -1), neighbour(pair[1], 1)) if n is not None]
        pace = steps[pair].sum() / periods[pair].sum()
        return bool(outer) and short * ALIAS_SPREAD >= long and pace <= ALIAS_OVER * rate[outer].max()

    jumps = candidates.copy()
    for at in np.nonzero(moving)[0]:
        if np.isnan(rate[at]):
            around = [i for i in (at - 1, at + 1) if 0 <= i < len(rate) and moving[i] and not np.isnan(rate[i])]
            jumps[at] |= len(around) == 2 and cut[at] and change[at] > JUMP_PER_60HZ_FRAME and not in_line_with(at, around)
            continue
        if marginal[at]:
            continue
        around = [n for n in (neighbour(at, -1), neighbour(at, 1)) if n is not None]
        if not around:
            continue
        top = float(rate[around].max())
        reading = min(rate[at], caught_up[at])
        out = reading > STEP_OVER_NEIGHBOURS * top and reading - top >= STEP_MIN_PX
        if out:
            dy, dx = np.round(np.mean([shifts[n] / periods[n] for n in around], axis=0) * periods[at]).astype(int)
            left = np.fmin(np.abs(shifted(frames[at], int(dy), int(dx)) - frames[at + 1]), np.abs(frames[at] - frames[at + 1]))
            out = np.sqrt(np.nanmean(left ** 2)) > PAN_LEFT * change[at]
        if out:
            out = not any(paced(at, n) for n in around if abs(n - at) == 1)
        jumps[at] = out if len(around) == 2 else jumps[at] and out
    return jumps


def carried_span(energy: np.ndarray) -> range:
    """The cells left after trimming each end by up to half of the share outside JUMP_CARRIED_SHARE."""
    edge = (1 - JUMP_CARRIED_SHARE) / 2 * energy.sum()
    first = int(np.searchsorted(np.cumsum(energy), edge, side="right"))
    last = len(energy) - int(np.searchsorted(np.cumsum(energy[::-1]), edge, side="right"))
    return range(first, max(last, first + 1))


def carrying_cells(before: np.ndarray, after: np.ndarray) -> set[tuple[int, int]]:
    """The cell rectangle that holds the frame's change, so a jump of the system keyboard alone is placed inside it
    while the status bar clock ticks above."""
    rows, cols = before.shape[0] // CELL, before.shape[1] // CELL
    delta = (after[:rows * CELL, :cols * CELL] - before[:rows * CELL, :cols * CELL]) ** 2
    energy = delta.reshape(rows, CELL, cols, CELL).sum(axis=(1, 3))
    return {(row, col) for row in carried_span(energy.sum(axis=1)) for col in carried_span(energy.sum(axis=0))}


def judge(change: np.ndarray, times: np.ndarray, frames: np.ndarray | None = None) -> list[Finding]:
    """change[i] happened between times[i] and times[i + 1], from frames[i] to frames[i + 1]."""
    start, end = times[0], times[-1]
    spans = np.diff(times)
    found = [Finding("transition", start, end, f"{len(change)} frames, change {change.sum():.0f}")]
    per_frame = speeds(change, spans)
    jumps = []
    typical = np.median(per_frame[per_frame > MOVE])
    followed = steady(per_frame)
    candidates = (per_frame > JUMP_PER_60HZ_FRAME) & (per_frame > typical * JUMP_OVER_TYPICAL) & ~followed
    candidates = stands_out(per_frame, candidates)
    if frames is not None:
        candidates = slides(change, spans, frames, candidates)
    for at in np.nonzero(candidates)[0]:
        if jumps and jumps[-1].end == times[at]:
            jumps[-1].end = times[at + 1]
            jumps[-1].detail += f", {change[at]:.0f}"
        else:
            jumps.append(Finding("jump", times[at], times[at + 1], f"RMS per frame {change[at]:.0f}"))
        if frames is not None:
            jumps[-1].cells |= carrying_cells(frames[at], frames[at + 1])
    found += jumps
    for at in np.nonzero(spans[1:] > GAP_MS / 1000)[0] + 1:
        found.append(Finding("gap", times[at], times[at + 1], f"no new frame for {spans[at] * 1000:.0f} ms"))
    return found


def analyse(frames: np.ndarray, times: np.ndarray) -> list[Finding]:
    found = merge(placeholders(frames, times, edges(frames)) + flickers(frames, times)) + transitions(frames, times)
    return sorted(found, key=lambda f: (f.start, f.kind != "transition"))


def percentile(values: list[float], share: float) -> float:
    ordered = sorted(values)
    return ordered[min(len(ordered) - 1, round(share * (len(ordered) - 1)))]


def scan_dumps(text: str) -> tuple[list[dict[str, list[tuple[float, float, float]]]], int]:
    """Per dump of `dumpsys gfxinfo framestats`, per window: (intended vsync, completed, vsync) in ms of the frames not
    skipped, in time order, and the count of rows left out for an empty cell (a row the read cut short). A popup or a
    sheet is a window of its own with its own ring."""
    dumps: list[dict[str, set]] = [{}]
    malformed = 0
    window, column = "", None
    for line in text.splitlines():
        if line.startswith(DUMP_START):
            if dumps[-1]:
                dumps.append({})
            continue
        if named := WINDOW.match(line):
            window = named.group(1).strip()
            continue
        if line.startswith("Flags,"):
            header = line.split(",")
            if not {"IntendedVsync", "FrameCompleted"} <= set(header):
                column = None
                malformed += 1
                continue
            column = {name: header.index(name) for name in ("Flags", "IntendedVsync", "FrameCompleted")}
            column["Vsync"] = header.index("Vsync") if "Vsync" in header else column["IntendedVsync"]
            continue
        if column is None or not ROW.match(line):
            continue
        fields = line.split(",")
        if len(fields) <= max(column.values()):
            continue
        try:
            flags, intended, vsync, completed = (int(fields[column[name]]) for name in ("Flags", "IntendedVsync", "Vsync", "FrameCompleted"))
        except ValueError:
            malformed += 1
            continue
        if flags & SKIPPED_FRAME:
            continue
        if intended > 0 and 0 < completed - intended <= CORRUPT_FRAME_MS * 1e6:
            dumps[-1].setdefault(window, set()).add((intended / 1e6, completed / 1e6, vsync / 1e6))
    return [{name: sorted(rows) for name, rows in dump.items()} for dump in dumps], malformed


def parse_dumps(text: str) -> list[dict[str, list[tuple[float, float, float]]]]:
    return scan_dumps(text)[0]


def malformed_rows(text: str) -> int:
    return scan_dumps(text)[1]


def parse_windows(text: str) -> dict[str, list[tuple[float, float, float]]]:
    merged: dict[str, set] = {}
    for dump in parse_dumps(text):
        for name, rows in dump.items():
            merged.setdefault(name, set()).update(rows)
    return {name: sorted(rows) for name, rows in merged.items()}


def parse_framestats(text: str) -> list[tuple[float, float]]:
    """(intended vsync, completed) in ms of the frames not skipped, all windows, in time order."""
    return sorted({(start, done) for rows in parse_windows(text).values() for start, done, _ in rows})


def ring_overruns(text: str) -> dict[str, int]:
    """Reads after which a window may have lost frames: a full ring with no frame in common with the read before."""
    seen: dict[str, list] = {}
    lost: dict[str, int] = {}
    for dump in parse_dumps(text):
        for name, rows in dump.items():
            before = seen.get(name)
            if before and len(rows) >= RING_FRAMES and rows[0][0] > before[-1][0]:
                lost[name] = lost.get(name, 0) + 1
            seen[name] = rows
    return lost


def full_rows(text: str) -> tuple[dict[tuple[str, tuple[str, ...]], dict[int, dict[str, int]]], str, int]:
    """Every row of every dump with all its columns, skipped frames included: per (window, header) the rows by
    IntendedVsync (a later dump's row of the same frame replaces the earlier one, it has more columns filled), the
    clock line of the first dump and the count of dumps."""
    found: dict[tuple[str, tuple[str, ...]], dict[int, dict[str, int]]] = {}
    clocks, dumps = "", 0
    window, columns = "", None
    for line in text.splitlines():
        if line.startswith(DUMP_START):
            dumps += 1
        elif not clocks and DUMP_CLOCKS.search(line):
            clocks = line.strip()
        elif named := WINDOW.match(line):
            window, columns = named.group(1).strip(), None
        elif line.startswith("Flags,"):
            names = tuple(name for name in line.split(",") if name)
            columns = names if "IntendedVsync" in names else None
        elif columns is not None and ROW.match(line):
            values = line.rstrip(",").split(",")
            if len(values) >= len(columns):
                row = dict(zip(columns, map(int, values)))
                if row["IntendedVsync"] > 0:
                    found.setdefault((window, columns), {})[row["IntendedVsync"]] = row
    return found, clocks, max(dumps, 1)


def merge_dumps(text: str) -> str:
    """One dump of the whole pass in the format of `dumpsys gfxinfo framestats`: a block per window, each frame once,
    in IntendedVsync order. The ring holds RING_FRAMES frames, so a poll shorter than that many frames makes the
    reads overlap and the merge has every frame of the pass."""
    found, clocks, dumps = full_rows(text)
    lines = [DUMP_START, clocks, f"merged from {dumps} dumps"]
    for (window, columns), rows in found.items():
        lines += ["", f"Window: {window}", "---PROFILEDATA---", ",".join(columns) + ","]
        lines += [",".join(str(rows[at][name]) for name in columns) + "," for at in sorted(rows)]
        lines.append("---PROFILEDATA---")
    return "\n".join(lines) + "\n"


def row_line(at: int, row: dict[str, int], clock: "VideoClock") -> str:
    intended, done = at / 1e6, row.get("FrameCompleted", 0) / 1e6
    flags = row.get("Flags", 0)
    completed = f"{clock.from_uptime(done) * 1000:9.1f} completed, {done - intended:6.1f} ms" if 0 < done - intended <= CORRUPT_FRAME_MS \
        else "      n/a completed"
    return (f"    {clock.from_uptime(intended) * 1000:9.1f} intended, {completed}, flags {flags}{' skipped' if flags & SKIPPED_FRAME else ''}"
            f", vsync id {row.get('FrameTimelineVsyncId', 0)}"
            + (f", input +{(row['HandleInputStart'] - at) / 1e6:.1f} ms" if row.get("InputEventId") else ""))


def window_rows(text: str, clock: "VideoClock", start_s: float, end_s: float) -> list[str]:
    """The framestats rows that overlap a window of the video clock (start_s..end_s, padded by FRAME_ROWS_PAD_MS), as
    ms on that clock: intended, completed, duration, the flags column, whether the frame was skipped. A row with a
    corrupt completion is placed by its intended time alone. A window with no row says framestats_missing."""
    low = clock.uptime(start_s) - FRAME_ROWS_PAD_MS
    high = clock.uptime(end_s) + FRAME_ROWS_PAD_MS
    lines = []
    for rows in full_rows(text)[0].values():
        for at, row in rows.items():
            intended, done = at / 1e6, row.get("FrameCompleted", 0) / 1e6
            end = done if 0 < done - intended <= CORRUPT_FRAME_MS else intended
            if intended <= high and end >= low:
                lines.append((at, row_line(at, row, clock)))
    if not lines:
        return ["    framestats_missing"]
    kept = [line for _, line in sorted(lines)]
    return kept[:FRAME_ROWS_MAX] + ([f"    ... {len(kept) - FRAME_ROWS_MAX} more rows in {FULL_FILE}"] if len(kept) > FRAME_ROWS_MAX else [])


def parse_marks(text: str, since: float) -> list[tuple[float, float]]:
    """Spans in ms while the app marked a running transition: `action=<codes> at=<nanos>` lines, no codes when none
    runs. Marks before `since` belong to an earlier run, except one that opened up to MARK_LEAD_MS before the first
    frame: the action starts before the first frame it draws."""
    windows, opened = [], None
    for codes, at in MARK.findall(text):
        now = int(at) / 1e6
        if now < since - MARK_LEAD_MS:
            continue
        if codes and opened is None:
            opened = now
        elif not codes and opened is not None:
            windows.append((opened, now))
            opened = None
    return windows + ([(opened, math.inf)] if opened is not None else [])


def judged_spans(text: str, since: float, only: str | None = None) -> list[tuple[float, float]]:
    """The mark windows to judge: all of them, or only those of the action a flow names with `judge:`."""
    return action_spans(text, since, only) if only else parse_marks(text, since)


@dataclass
class Episode:
    action: str
    samples: list[tuple[float, float, float]]
    overflow: int = 0


@dataclass
class MotionLog:
    touches: list[tuple[str, float]]
    episodes: list[Episode]
    spans: dict[str, list[tuple[float, float]]] = field(default_factory=dict)


def action_spans(text: str, since: float, action: str) -> list[tuple[float, float]]:
    spans, opened = [], None
    for codes, at in MARK.findall(text):
        now = int(at) / 1e6
        if now < since - MARK_LEAD_MS:
            continue
        running = action in codes.split("+")
        if running and opened is None:
            opened = now
        elif not running and opened is not None:
            spans.append((opened, now))
            opened = None
    return spans + ([(opened, math.inf)] if opened is not None else [])


def running_until(log: MotionLog, episode: Episode) -> float:
    """An action runs until its mark closes, also when its progress stopped changing before that."""
    first, end = episode.samples[0][0], episode.samples[-1][0]
    return max([end] + [closed for opened, closed in log.spans.get(episode.action, []) if opened - MARK_LEAD_MS <= first <= closed])


def parse_log(text: str, since: float) -> MotionLog:
    """Touches (`touch=down|slop|up at=<nanos>`) and progress episodes (`episode action=...` followed by its
    `sample action=... at=<frame nanos> value=... target=...` lines) of one run."""
    touches, episodes = [], []
    for line in text.splitlines():
        if touch := TOUCH.match(line):
            if (at := int(touch.group(2)) / 1e6) >= since - START_WINDOW_MS:
                touches.append((touch.group(1), at))
        elif head := EPISODE.match(line):
            episodes.append(Episode(head.group(1), [], int(head.group(3))))
        elif (sample := SAMPLE.match(line)) and episodes and episodes[-1].action == sample.group(1):
            episodes[-1].samples.append((int(sample.group(2)) / 1e6, float(sample.group(3)), float(sample.group(4))))
    kept = [episode for episode in episodes if episode.samples and episode.samples[0][0] >= since]
    spans = {action: action_spans(text, since, action) for action in {episode.action for episode in kept}}
    return MotionLog(sorted(touches, key=lambda touch: touch[1]), sorted(kept, key=lambda episode: episode.samples[0][0]), spans)


def marked(frames: list, windows: list[tuple[float, float]]) -> list:
    """Frames that overlap a window. The mark lands after the composition that starts the transition, so a frame
    completed up to MARK_LEAD_MS before it still counts."""
    return [frame for frame in frames if any(frame[1] >= opened - MARK_LEAD_MS and frame[0] <= closed for opened, closed in windows)]


def run_frames(text: str, marks: str | None) -> tuple[list[tuple[float, float]], int | None]:
    """Frames to judge and the number of mark windows they come from; None when the whole recording is judged."""
    frames = parse_framestats(text)
    windows = parse_marks(marks, frames[0][0]) if marks and frames else []
    return (marked(frames, windows), len(windows)) if windows else (frames, None)


def handled(frames: list, up: tuple[str, float]) -> list:
    """The frames from the first one intended at or after the up: it is the first to consume the release. A frame
    intended before the up that completes after it drew the state from before the tap."""
    return [frame for frame in frames if frame[0] >= up[1]]


def tap_start(text: str, marks: str, only: str | None = None) -> tuple[list[tuple[float, float]], float]:
    """A tapped transition starts moving after the frame that composed it, so that frame and the frames queued behind
    it (intended before it completed) are start latency, not frames in motion. Returns the frames in motion of all
    windows and the worst start latency. A window opened by a tap with a logged up measures from the up to the
    completion of the first frame intended at or after it: frames intended before the up are idle. Without touches it
    measures from the intended vsync of the first frame of the window to the last of those queued behind it."""
    frames = parse_framestats(text)
    windows = parse_marks(marks, frames[0][0]) if marks and frames else []
    log = parse_log(marks, frames[0][0]) if windows else None
    moving, latency, closed = set(), 0.0, -math.inf
    for window in windows:
        inside = marked(frames, [window])
        up = tapped(log, window[0], closed) if log and log.touches else None
        closed = window[1]
        if up:
            inside = handled(inside, up)
        if not inside:
            continue
        first_start, first_done = inside[0]
        queued = [done for start, done in inside if start < first_done]
        latency = max(latency, round(first_done - up[1]) if up else round(max(queued) - first_start))
        moving.update(frame for frame in inside if frame[0] >= first_done)
    return sorted(moving), latency


NAN = float("nan")


@dataclass
class Timing:
    frames: int
    p50: float
    p90: float
    worst: float
    hitches: int
    freezes: int
    dropped: int
    longest_gap: float
    start: float = NAN
    drops: float = NAN
    follow: float = NAN
    rest: float = NAN
    early: float = NAN

    def line(self) -> str:
        if not self.frames:
            return "frames 0"
        progress = ", ".join(f"{name} {value:.0f}" + ("" if name == "drops" else " ms")
                             for name in ("drops", "start", "follow", "rest") if not math.isnan(value := getattr(self, name)))
        return (f"frames {self.frames:g}, frame time ms p50 {self.p50:.1f} p90 {self.p90:.1f} max {self.worst:.1f}, "
                f"hitches {self.hitches:g}, freezes {self.freezes:g}, dropped vsyncs {self.dropped:g}, "
                f"longest present gap {self.longest_gap:.0f} ms" + (f", {progress}" if progress else ""))


def timing(frames: list, period: float) -> Timing:
    """Frame time is completed minus intended vsync. A hitch lasts HITCH_PERIODS display periods or more, a freeze
    FREEZE_PERIODS. Dropped vsyncs are the periods missing between the intended vsyncs of consecutive frames; a delta
    over IDLE_VSYNC_MS is idle time, not drops."""
    if not frames:
        return Timing(0, 0, 0, 0, 0, 0, 0, 0)
    times = [frame[1] - frame[0] for frame in frames]
    deltas = [b[0] - a[0] for a, b in zip(frames, frames[1:])]
    gaps = [b[1] - a[1] for a, b in zip(frames, frames[1:]) if b[1] - a[1] < IDLE_GAP_MS]
    return Timing(len(times), percentile(times, 0.5), percentile(times, 0.9), max(times),
                  sum(t >= HITCH_PERIODS * period for t in times), sum(t >= FREEZE_PERIODS * period for t in times),
                  sum(max(0, round(d / period) - 1) for d in deltas if d <= IDLE_VSYNC_MS), max(gaps, default=0))


def window_timing(windows: dict[str, list], period: float) -> Timing:
    """Frame timing over all windows; dropped vsyncs and present gaps within each window, so a popup's frames do not
    fill a gap of the window under it."""
    parts = [timing(rows, period) for rows in windows.values() if rows]
    times = [row[1] - row[0] for rows in windows.values() for row in rows]
    if not times:
        return Timing(0, 0, 0, 0, 0, 0, 0, 0)
    return Timing(len(times), percentile(times, 0.5), percentile(times, 0.9), max(times), sum(p.hitches for p in parts),
                  sum(p.freezes for p in parts), sum(p.dropped for p in parts), max(p.longest_gap for p in parts))


def join(samples: list[tuple[float, float, float]], windows: dict[str, list], period: float) -> tuple[list, list[float]]:
    """The frame each sample drew: the sample's frame time is the vsync the app animated for. Samples join the window
    that matches most of them; returns the frame per sample (None when none matches) and that window's completions."""
    best: tuple[list, list[float]] = ([None] * len(samples), [])
    for rows in windows.values():
        frames = []
        for at, *_ in samples:
            near = [(min(abs(row[2] - at), abs(row[0] - at)), row) for row in rows]
            distance, row = min(near, default=(math.inf, None))
            frames.append(row if distance <= period / 2 else None)
        if sum(f is not None for f in frames) > sum(f is not None for f in best[0]):
            best = (frames, sorted(row[1] for row in rows))
    return best


def missing(completions: list[float], first: float, last: float, period: float) -> list[tuple[float, int]]:
    points = [done for done in completions if first <= done <= last]
    return [(a, count) for a, b in zip(points, points[1:]) if (count := round((b - a) / period) - 1) > 0]


def latest(touches: list[tuple[str, float]], kinds: set[str], after: float, before: float) -> tuple[str, float] | None:
    return next((touch for touch in reversed(touches) if touch[0] in kinds and after < touch[1] <= before), None)


@dataclass
class Progress:
    drops: float = NAN
    start: float = NAN
    follow: float = NAN
    rest: float = NAN
    episodes: int = 0
    overflow: int = 0
    gaps: list[tuple[float, int]] = field(default_factory=list)


def worst(current: float, value: float) -> float:
    return value if math.isnan(current) else max(current, value)


def progress(windows: dict[str, list], log: MotionLog, period: float) -> Progress:
    """Metrics of the progress log. `drops`: display periods with no completed frame between two frames whose progress
    differs (a rest, a held finger and the tail of a mark have no change and count nothing). `start` (a tap) and
    `follow` (a drag past the slop): from the touch to the completion of the first frame whose progress changed.
    `rest`: from the release or tap to the completion of the last change."""
    result = Progress(episodes=len(log.episodes))
    ended = -math.inf
    for episode in log.episodes:
        samples = episode.samples
        result.overflow += episode.overflow
        frames, completions = join(samples, windows, period)
        changes = [k for k in range(1, len(samples)) if samples[k][1] != samples[k - 1][1]]
        if changes:
            result.drops = 0 if math.isnan(result.drops) else result.drops
        for k in changes:
            still = k == 1 or samples[k - 1][1] == samples[k - 2][1]
            if not still and frames[k - 1] and frames[k]:
                gaps = missing(completions, frames[k - 1][1], frames[k][1], period)
                result.drops += sum(count for _, count in gaps)
                result.gaps += gaps
        if changes:
            first, last = changes[0], changes[-1]
            since = max(ended, samples[first][0] - START_WINDOW_MS)
            touch = latest(log.touches, {"up", "slop"}, since, samples[first][0])
            if touch and frames[first]:
                if touch[0] == "up":
                    result.start = worst(result.start, frames[first][1] - touch[1])
                else:
                    result.follow = worst(result.follow, frames[first][1] - touch[1])
            release = latest(log.touches, {"up"}, since, samples[last][0])
            if release and frames[last]:
                result.rest = worst(result.rest, frames[last][1] - release[1])
        ended = max(ended, samples[-1][0])
    return result


def rate(samples: list[tuple[float, float, float]], k: int, period: float) -> float:
    return abs(samples[k][1] - samples[k - 1][1]) / max(1, round((samples[k][0] - samples[k - 1][0]) / period))


def interrupt(log: MotionLog, period: float) -> tuple[str | None, str]:
    """A second touch that lands while an action runs must take it over: the logged target changes after the touch,
    and the progress step on the next frame stays within JUMP_OVER_NEIGHBOURS of its neighbour frames."""
    for down in [at for kind, at in log.touches if kind == "down"]:
        for episode in log.episodes:
            samples = episode.samples
            if not samples[0][0] < down <= running_until(log, episode):
                continue
            held = [s for s in samples if s[0] <= down][-1][2]
            after = [s for e in log.episodes if e.action == episode.action for s in e.samples if down < s[0] <= down + START_WINDOW_MS]
            changed = next((s for s in after if s[2] != held), None)
            if changed is None:
                return "interrupt_no_effect", f"interrupt: {episode.action} kept its target {held:g} after the touch"
            k = next((k for k in range(len(samples)) if samples[k][0] > down), 0)
            if 2 <= k < len(samples) - 1:
                span = max(s[1] for s in samples) - min(s[1] for s in samples)
                step, before, next_step = rate(samples, k, period), rate(samples, k - 1, period), rate(samples, k + 1, period)
                if step > JUMP_OVER_NEIGHBOURS * max(before, next_step) and step > JUMP_FLOOR * span:
                    return "interrupt_jump", (f"interrupt: {episode.action} jumped by {step:.3g} per period after the touch, "
                                              f"neighbours {before:.3g} and {next_step:.3g}")
            return None, f"interrupt: {episode.action} took the touch, target {held:g} -> {changed[2]:g} {changed[0] - down:.0f} ms after it"
    return "interrupt_missed", "interrupt: no touch landed while an action ran"


@dataclass
class Run:
    timing: Timing
    windows: int | None
    log: MotionLog | None = None
    overruns: dict[str, int] = field(default_factory=dict)
    interrupt: tuple[str | None, str] | None = None
    slow: list[str] = field(default_factory=list)
    malformed: int = 0
    open_mark: int | None = None
    error: str | None = None


def thread_split(text: str) -> dict[float, str]:
    """Per intended vsync in ms, the main thread time (input to sync queued) and the RenderThread time (sync to swap)."""
    found = {}
    for rows in full_rows(text)[0].values():
        for at, row in rows.items():
            if {"HandleInputStart", "SyncQueued", "SyncStart", "SwapBuffers"} <= row.keys():
                ui, rt = row["SyncQueued"] - row["HandleInputStart"], row["SwapBuffers"] - row["SyncStart"]
                if ui >= 0 and rt >= 0:
                    found[at / 1e6] = f" (ui {ui / 1e6:.0f} rt {rt / 1e6:.0f})"
    return found


def slow_frames(windows: dict[str, list], spans: list[tuple[float, float]], origin: float, period: float,
                threads: dict[float, str] | None = None) -> list[str]:
    """The judged hitches and freezes in time order, each placed after the open of its mark window (after the first
    frame of the run when it has no marks), with its thread split when known."""
    found = []
    for start, done, *_ in sorted(row for rows in windows.values() for row in rows):
        if done - start < HITCH_PERIODS * period:
            continue
        kind = "freeze" if done - start >= FREEZE_PERIODS * period else "hitch"
        place = next((f"mark {number} {start - opened:+.0f} ms" for number, (opened, closed) in enumerate(spans, 1)
                      if done >= opened - MARK_LEAD_MS and start <= closed), f"run {start - origin:+.0f} ms")
        found.append(f"{kind} {done - start:.0f} ms at {place}{(threads or {}).get(start, '')}")
    return found


def early_hitches(windows: dict[str, list], span: tuple[float, float], period: float) -> int:
    """Hitches and freezes in the first EARLY_WINDOW_MS of a mark window, the frame straddling its open included."""
    opened = span[0]
    return sum(1 for rows in windows.values() for start, done, *_ in rows
               if done - start >= HITCH_PERIODS * period and start < opened + EARLY_WINDOW_MS and done > opened)


def drop_places(gaps: list[tuple[float, int]], spans: list[tuple[float, float]]) -> list[str]:
    """Each run of missed periods placed after the open of its mark window, by the completion of the frame before it."""
    return [f"drop {count} at " + next((f"mark {number} {done - opened:+.0f} ms" for number, (opened, closed) in enumerate(spans, 1)
                                        if opened - MARK_LEAD_MS <= done <= closed), f"{done:.0f}")
            for done, count in sorted(gaps)]


def tapped(log: MotionLog, opened: float, closed_before: float) -> tuple[str, float] | None:
    """The up of a tap (no slop since its down) that opened a mark window."""
    touch = latest(log.touches, {"up", "slop", "down"}, max(closed_before, opened - START_WINDOW_MS), opened)
    if touch is None or touch[0] != "up":
        return None
    down = latest(log.touches, {"down"}, -math.inf, touch[1])
    slid = down is not None and latest(log.touches, {"slop"}, down[1], touch[1]) is not None
    return None if slid else touch


def judge_run(text: str, mark: str | None, period: float, tap: bool, interrupts: bool = False, only: str | None = None) -> Run:
    """Timing of one run inside its mark windows. A window opened by a tap (or any window of a flow with a start
    budget when the log has no touches) keeps its composing frames out of hitches and freezes (tap_start)."""
    windows = parse_windows(text)
    frames = parse_framestats(text)
    skipped = malformed_rows(text)
    if not frames:
        return Run(Timing(0, 0, 0, 0, 0, 0, 0, 0), None, malformed=skipped)
    since = frames[0][0]
    spans = judged_spans(mark, since, only) if mark else []
    log = parse_log(mark, since) if mark is not None else None
    if not spans:
        return Run(window_timing(windows, period), None, log, ring_overruns(text), slow=slow_frames(windows, [], since, period, thread_split(text)), malformed=skipped)
    spans, cut = cut_open_mark(spans, log)
    kept: set = set()
    closed = -math.inf
    for span in spans:
        inside = marked(frames, [span])
        up = tapped(log, span[0], closed) if log and log.touches else None
        if up:
            inside = handled(inside, up)
        if inside and (up or (tap and not (log and log.touches))):
            first_done = inside[0][1]
            kept.update(frame for frame in inside if frame[0] >= first_done)
        else:
            kept.update(inside)
        closed = span[1]
    judged = {name: [row for row in rows if (row[0], row[1]) in kept] for name, rows in windows.items()}
    result = window_timing(judged, period)
    result.early = early_hitches(judged, spans[-1], period)
    error = None
    drops: list[str] = []
    own = [episode for episode in log.episodes if timed_episode(episode, log, spans, only)] if log else []
    if own:
        metrics = progress(windows, replace(log, episodes=own), period)
        result.drops, result.start, result.follow, result.rest = metrics.drops, metrics.start, metrics.follow, metrics.rest
        drops = drop_places(metrics.gaps, spans)
    elif log and log.episodes:
        error = (f"error: the timed steps produced no progress episode of {only or 'the marked actions'}, "
                 f"the log holds {', '.join(sorted({episode.action for episode in log.episodes}))}")
    elif tap:
        result.start = tap_start(text, mark, only)[1]
    return Run(result, len(spans), log, ring_overruns(text), interrupt(log, period) if interrupts and log else None,
               slow_frames(judged, spans, since, period, thread_split(text)) + drops, skipped, cut, error)


def timed_episode(episode: Episode, log: MotionLog, spans: list[tuple[float, float]], only: str | None) -> bool:
    """An episode feeds the progress metrics when it is of the action the flow judges, or without a judged action when
    its mark runs inside a judged span: an episode left by a setup step is not the flow's own."""
    if only:
        return episode.action == only
    return any(opened <= closed_span and closed >= opened_span
               for opened, closed in log.spans.get(episode.action, []) for opened_span, closed_span in spans)


def cut_open_mark(spans: list[tuple[float, float]], log: MotionLog | None) -> tuple[list[tuple[float, float]], int | None]:
    """A mark that never closed and has a finger release inside it ends OPEN_MARK_SETTLE_MS after the last release,
    so the idle frames after it are not judged; returns the spans and the number of the cut mark."""
    if not spans or spans[-1][1] != math.inf or not log:
        return spans, None
    opened = spans[-1][0]
    releases = [at for kind, at in log.touches if kind == "up" and at >= opened]
    if not releases:
        return spans, None
    return spans[:-1] + [(opened, releases[-1] + OPEN_MARK_SETTLE_MS)], len(spans)


def nan_median(values: list[float]) -> float:
    present = [value for value in values if not math.isnan(value)]
    return statistics.median(present) if present else NAN


def median(runs: list[Timing]) -> Timing:
    return Timing(*(nan_median([getattr(run, name) for run in runs]) for name in Timing.__dataclass_fields__))


BUDGETED = ("hitches", "freezes", "drops", "start", "follow", "rest", "early")


def timing_verdict(runs: list[Timing], budgets: dict[str, float] | None, indicative: bool = False) -> list[str]:
    """Median over the runs against the budgets of the flow on this phone; one reason per kind. No budgets: reported,
    not judged."""
    if indicative or budgets is None:
        return []
    if any(run.frames == 0 for run in runs):
        return ["no_frames"]
    middle = median(runs)
    return [f"{kind}={getattr(middle, kind):g}>{budgets[kind]:g}" for kind in BUDGETED
            if kind in budgets and not math.isnan(getattr(middle, kind)) and getattr(middle, kind) > budgets[kind]]


def judge_runs(texts: list[str], period: float, marks: list[str] | None, tap: bool, interrupts: bool = False,
               only: str | None = None) -> list[Run]:
    return [judge_run(text, mark, period, tap, interrupts, only) for text, mark in zip(texts, marks or [None] * len(texts))]


def marked_runs(runs: list[Run], marks: list[str] | None) -> list[Run]:
    """The runs the median and the budget line are taken over: a run with no action marks is reported and left out;
    when none has marks all are kept so the report still prints."""
    if marks is None:
        return runs
    return [run for run in runs if run.windows is not None] or runs


def run_reasons(runs: list[Run], marks: list[str] | None) -> list[str]:
    """Reasons that hold whatever the budgets: no marks in half of the runs or more, an interrupt that fails in most
    runs."""
    unmarked = sum(run.windows is None for run in runs)
    reasons = ["no_marks"] if marks is not None and unmarked and unmarked * 2 >= len(runs) else []
    reasons += ["no_episode"] if any(run.error for run in runs) else []
    failed = [run.interrupt[0] for run in runs if run.interrupt and run.interrupt[0]]
    for reason in sorted(set(failed)):
        if failed.count(reason) * 2 > len(runs):
            reasons.append(reason)
    return reasons


def timing_report(texts: list[str], hz: float, budgets: dict[str, float] | None, indicative: bool = False,
                  marks: list[str] | None = None, tap: bool = False, interrupts: bool = False, phone: str | None = None,
                  only: str | None = None, chaos: bool = False) -> list[str]:
    period = 1000 / hz
    landings_off = 0
    runs = judge_runs(texts, period, marks, tap or bool(budgets and "start" in budgets), interrupts, only)
    counted = marked_runs(runs, marks)
    timings = [run.timing for run in counted]
    lines = [f"timing pass, {len(runs)} runs, display period {period:.1f} ms ({hz:g} Hz), hitch >= {HITCH_PERIODS} periods, "
             f"freeze >= {FREEZE_PERIODS} periods"]
    for number, run in enumerate(runs, 1):
        if marks is None:
            scope = ""
        elif run.windows is None:
            scope = ", no action marks, left out of the median" if run not in counted else ", no action marks"
        else:
            scope = f", inside {run.windows} action marks"
        lines.append(f"  run {number}: {run.timing.line()}{scope}")
        if run.windows is not None and run.log is not None and not run.log.episodes:
            lines.append("    no progress log: the marked actions have no progress reader")
        if run.error:
            lines.append(f"    {run.error}")
        if run.open_mark:
            lines.append(f"    mark {run.open_mark} never closed: judged up to {OPEN_MARK_SETTLE_MS} ms after the last release")
        if run.malformed:
            lines.append(f"    warning: {run.malformed} malformed framestats rows left out")
        lines += [f"    framestats ring passed between reads {count} times in {name or 'the window'}" for name, count in run.overruns.items()]
        if run.log is not None and (overflow := sum(e.overflow for e in run.log.episodes)):
            lines.append(f"    progress buffer full, {overflow} samples dropped")
        if run.interrupt:
            lines.append(f"    {run.interrupt[1]}")
        if run.slow:
            lines.append(f"    slow frames: {', '.join(run.slow)}")
        if chaos:
            judged, off = chaos_landing(run.log, only) if run.log else (0, [])
            landings_off += len(off)
            lines.append(f"    chaos: {judged} ups judged, {len(off)} land past a rest state beside the release")
            lines += [f"      {line}" for line in off]
    if chaos:
        lines.append(f"  chaos_landing={landings_off}")
    if len(counted) > 1:
        lines.append(f"  median: {median(timings).line()}")
    if phone is not None:
        lines.append(f"  as a budget line: budget {phone}: {budget_line(counted)}")
    if indicative:
        lines.append("frame timing is indicative only (emulator or unpinned rate) and does not fail the gate")
    elif budgets is None:
        lines.append("no budget for this phone: frame timing is reported, not judged")
    reasons = run_reasons(runs, marks) + timing_verdict(timings, budgets, indicative)
    reasons += [f"chaos_landing={landings_off}"] if landings_off else []
    return lines + ["motion_failed " + " ".join(reasons) if reasons else "motion_ok"]


def budget_line(runs: list[Run]) -> str:
    middle = median([run.timing for run in runs])
    return " ".join(f"{kind}={math.ceil(value)}" for kind in BUDGETED if kind != "early" and not math.isnan(value := getattr(middle, kind)))


def baseline(texts: list[str], hz: float, marks: list[str] | None = None, tap: bool = False,
             only: str | None = None) -> list[str]:
    runs = judge_runs(texts, 1000 / hz, marks, tap, only=only)
    counted = marked_runs(runs, marks)
    rows = [f"run {number}: {run.timing.line()}" + ("" if run in counted else ", no action marks, left out of the median")
            for number, run in enumerate(runs, 1)]
    return [budget_line(counted)] + rows


def video_reasons(found: list[Finding], ignore: set[str], excused: list[Finding] = ()) -> list[str]:
    reasons = [] if any(f.kind == "transition" for f in found) else ["no_motion"]
    passed = {id(f) for f in excused}
    return reasons + sorted({f"finding_{f.kind}" for f in found
                             if f.kind not in {"transition", *RECORDING_ONLY, *ignore} and id(f) not in passed})


@dataclass
class VideoClock:
    start_ms: float
    uptime_offset_ms: float

    def from_elapsed(self, ms: float) -> float:
        return (ms - self.start_ms) / 1000

    def from_uptime(self, ms: float) -> float:
        return self.from_elapsed(ms + self.uptime_offset_ms)

    def uptime(self, seconds: float) -> float:
        return self.start_ms + seconds * 1000 - self.uptime_offset_ms


def first_frame_elapsed(data: bytes) -> float | None:
    """elapsedRealtime in ms of the first frame from the Winscope metadata of screenrecord (Android 12+): v2 is the
    magic, uint32 version, int64 offset, uint32 count and an int64 ns per frame; legacy is the magic, uint32 count and
    an int64 us per frame. The video's frame times start at the first of them."""
    if (at := data.find(CLOCK_MAGIC)) >= 0 and struct.unpack_from("<I", data, at + 28)[0]:
        return struct.unpack_from("<q", data, at + 32)[0] / 1e6
    if (at := data.find(CLOCK_MAGIC_LEGACY)) >= 0 and struct.unpack_from("<I", data, at + 16)[0]:
        return struct.unpack_from("<q", data, at + 20)[0] / 1e3
    return None


def video_clock(data: bytes, framestats: str) -> VideoClock | None:
    """The app's marks are on the uptime clock, screenrecord's frames and the system samples on elapsedRealtime; a
    gfxinfo dump of the same pass prints both."""
    start = first_frame_elapsed(data)
    clocks = DUMP_CLOCKS.search(framestats)
    if start is None or clocks is None:
        return None
    return VideoClock(start, int(clocks.group(2)) - int(clocks.group(1)))


@dataclass
class Expectation:
    kind: str
    action: str
    occurrence: int | None
    window: tuple[float, float] | None
    box: tuple[float, float, float, float]
    reason: str
    text: str


def parse_expectations(flow: str) -> list[Expectation]:
    found = []
    for line in flow.splitlines():
        if not line.startswith("expect: "):
            continue
        text = line[len("expect: "):].strip()
        if not (match := EXPECT.match(text)):
            raise ValueError(f"expect line {text!r}: use {EXPECT_USAGE}")
        part = match.groupdict()
        window = (float(part["start"]), float(part["end"])) if part["start"] is not None else None
        box = tuple(float(part[name]) for name in ("x1", "x2", "y1", "y2"))
        if (window and window[0] >= window[1]) or not (0 <= box[0] < box[1] <= 1 and 0 <= box[2] < box[3] <= 1):
            raise ValueError(f"expect line {text!r}: a window runs forward and a region is fractions 0..1 of the screen")
        found.append(Expectation(part["kind"], part["action"], int(part["occurrence"]) if part["occurrence"] else None,
                                 window, box, part["reason"], text))
    return found


def expectation_spans(expectation: Expectation, marks: str, clock: VideoClock) -> list[tuple[float, float]]:
    """Video seconds the expectation covers: its window from the start of each span of its action recorded in the
    video (or only the Nth), or the whole span."""
    spans = action_spans(marks, clock.uptime(0), expectation.action)
    if expectation.occurrence:
        spans = spans[expectation.occurrence - 1:expectation.occurrence]
    if expectation.window:
        spans = [(opened + expectation.window[0], opened + expectation.window[1]) for opened, _ in spans]
    return [(clock.from_uptime(start), clock.from_uptime(end)) for start, end in spans]


def place(found: list[Finding], shape: tuple[int, int], region: str | None, size: tuple[int, int]) -> None:
    """The screen box of each finding with cells, in fractions of the recorded screen."""
    height, width = shape
    x0, y0, crop_w, crop_h = (float(v) for v in region.split(",")) if region else (0.0, 0.0, *map(float, size))
    for finding in found:
        if not finding.cells:
            continue
        rows = [r for r, _ in finding.cells]
        cols = [c for _, c in finding.cells]
        finding.box = ((x0 + min(cols) * CELL * crop_w / width) / size[0], (x0 + (max(cols) + 1) * CELL * crop_w / width) / size[0],
                       (y0 + min(rows) * CELL * crop_h / height) / size[1], (y0 + (max(rows) + 1) * CELL * crop_h / height) / size[1])


@dataclass
class Grid:
    x0: float
    y0: float
    cell_w: float
    cell_h: float

    def around(self, box: tuple[float, float, float, float]) -> tuple[float, float, float, float]:
        """The cells a box touches and one more cell on each side, in fractions of the screen."""
        def low(at: float, origin: float, cell: float) -> float:
            return origin + (math.floor((at - origin) / cell + GRID_EPSILON) - 1) * cell

        def high(at: float, origin: float, cell: float) -> float:
            return origin + (math.ceil((at - origin) / cell - GRID_EPSILON) + 1) * cell

        return (low(box[0], self.x0, self.cell_w), high(box[1], self.x0, self.cell_w),
                low(box[2], self.y0, self.cell_h), high(box[3], self.y0, self.cell_h))


def screen_grid(shape: tuple[int, int], region: str | None, size: tuple[int, int]) -> Grid:
    height, width = shape
    x0, y0, crop_w, crop_h = (float(v) for v in region.split(",")) if region else (0.0, 0.0, *map(float, size))
    return Grid(x0 / size[0], y0 / size[1], CELL * crop_w / width / size[0], CELL * crop_h / height / size[1])


@dataclass
class Tolerance:
    grid: Grid | None
    period: float


NO_TOLERANCE = Tolerance(None, 0.0)


def inside(box: tuple[float, float, float, float] | None, area: tuple[float, float, float, float]) -> bool:
    x1, x2, y1, y2 = box or WHOLE_SCREEN
    return area[0] <= x1 and x2 <= area[1] and area[2] <= y1 and y2 <= area[3]


def during(finding: Finding, span: tuple[float, float], slack: float = 0.0) -> bool:
    return span[0] - slack <= finding.start and finding.end <= span[1] + slack


def expects(expectation: Expectation, spans: list[tuple[float, float]], finding: Finding, tolerance: Tolerance) -> bool:
    area = tolerance.grid.around(expectation.box) if tolerance.grid else expectation.box
    return finding.kind == expectation.kind and inside(finding.box, area) and any(during(finding, s, tolerance.period) for s in spans)


@dataclass
class SystemSample:
    at: float
    ime: tuple[float, float, float, float] | None
    back: bool
    focus: str


def ime_frame(line: str) -> tuple[int, int, int, int] | None:
    for source in line.split("InsetsSource")[1:] or [line]:
        if IME_SOURCE.search(source) and (frame := SOURCE_FRAME.search(source)) and \
                (visible := SOURCE_VISIBLE.search(source)) and visible.group(1) == "true":
            left, top, right, bottom = map(int, frame.groups())
            if right > left and bottom > top:
                return left, top, right, bottom
    return None


def varint(data: bytes, at: int) -> tuple[int, int] | None:
    value, shift = 0, 0
    while at < len(data) and shift < 70:
        byte = data[at]
        value |= (byte & 0x7F) << shift
        at, shift = at + 1, shift + 7
        if not byte & 0x80:
            return value, at
    return None


def printable(data: bytes) -> bool:
    return all(32 <= byte < 127 or byte in TEXT_WHITESPACE for byte in data)


def back_fields(data: bytes) -> dict[int, int | bytes] | None:
    """BackNavigationProto (`windowmanagerservice.proto`): 1 animation_in_progress, 2 last_back_type, 3 show_wallpaper,
    4 main_open_activity, 5 animation_running. ProtoOutputStream leaves out false, 0 and empty values."""
    fields, at = {}, 0
    while at < len(data):
        if (tag := varint(data, at)) is None:
            return None
        key, at = tag
        number, wire = key >> 3, key & 7
        if BACK_PROTO_WIRE.get(number) != wire or (value := varint(data, at)) is None:
            return None
        if wire == 2:
            length, at = value
            if at + length > len(data):
                return None
            fields[number], at = data[at:at + length], at + length
        else:
            fields[number], at = value
    return fields


def back_proto(tail: bytes) -> tuple[bool, str] | None:
    """Running state and type of the system back from the tail of `dumpsys window --proto`. Android 16 prints no back
    state in the text dump; WindowManagerService writes BackNavigationController.dumpDebug as the last field (12) of
    WindowManagerServiceDumpProto, so the tail ends with that message. A system animation sets animation_in_progress
    (`mBackAnimationInProgress = builder != null`), an app's own callback does not. A candidate of printable bytes only
    is the text of a dump: a running state or a type always holds a control byte."""
    for at in range(len(tail) - 1):
        if tail[at] != (BACK_PROTO_FIELD << 3 | 2) or (length := varint(tail, at + 1)) is None:
            continue
        size, start = length
        if start + size == len(tail) and not printable(tail[at:]) and (fields := back_fields(tail[start:])) is not None:
            kind = fields.get(2, 0)
            kind = kind - (1 << 64) if isinstance(kind, int) and kind >= 1 << 63 else kind
            return bool(fields.get(1, 0)), BACK_PROTO_TYPES.get(kind, "UNDEFINED")
    return None


def parse_system(text: str, clock: VideoClock) -> tuple[str, list[SystemSample]]:
    """`tools/run/android motion` samples `dumpsys window` beside the recording: a `panel WxH` and an `app <id>` line, then
    per sample `sample at=<seconds of /proc/uptime>` (elapsedRealtime), the IME source, back and focus lines and
    `backproto=<hex>`, the tail of `dumpsys window --proto` that holds the back state (its only form on Android 16)."""
    panel, app, samples = (0, 0), "", []
    running, kind = False, ""
    for line in text.splitlines():
        if line.startswith("panel "):
            panel = tuple(int(v) for v in line.split()[1].split("x"))
        elif line.startswith("app "):
            app = line.split()[1]
        elif line.startswith("sample at="):
            samples.append(SystemSample(clock.from_elapsed(float(line.split("=")[1]) * 1000), None, False, ""))
            running, kind = False, ""
        elif samples:
            sample = samples[-1]
            if sample.ime is None and panel[0] and (frame := ime_frame(line)):
                sample.ime = (frame[0] / panel[0], frame[2] / panel[0], frame[1] / panel[1], frame[3] / panel[1])
            if back := BACK_RUNNING.search(line):
                running = back.group(1) == "true"
            if back := BACK_TYPE.search(line):
                kind = back.group(1)
            if (proto := BACK_PROTO.match(line.strip())) and (state := back_proto(bytes.fromhex(proto.group(1)))):
                running, kind = state
            sample.back = running and kind in SYSTEM_BACK_TYPES
            if focus := FOCUS.search(line):
                sample.focus = focus.group(1).strip()
    return app, samples


def runs(values: list) -> list[tuple[int, int]]:
    """First and last index of each run of equal consecutive values other than None and False."""
    found, first = [], None
    for i, value in enumerate(values + [None]):
        if first is not None and value != values[first]:
            found.append((first, i - 1))
            first = None
        if first is None and value:
            first = i
    return found


def ime_spans(samples: list[SystemSample]) -> list[tuple[float, float, tuple[float, float, float, float]]]:
    """The IME is read every poll, so a frame shows from the sample before the first one that sees it to the sample
    after the last."""
    return [(samples[first - 1].at if first else -math.inf, samples[last + 1].at if last + 1 < len(samples) else math.inf,
             samples[first].ime) for first, last in runs([s.ime for s in samples])]


def back_spans(samples: list[SystemSample], app: str) -> list[tuple[float, float]]:
    """A system back animation (to home, another activity or task) scales the app window from the sample before the
    first one that sees it to the sample after the last; when the app then loses the focus, to the end of the video."""
    spans = []
    for first, last in runs([s.back for s in samples]):
        left = any(app not in later.focus for later in samples[last + 1:] if later.focus)
        end = math.inf if left or last + 1 == len(samples) else samples[last + 1].at
        spans.append((samples[first - 1].at if first else -math.inf, end))
    return spans


def window_lines(times: np.ndarray, frames: np.ndarray, marks: str, clock: VideoClock, start_ms: float, end_ms: float) -> list[str]:
    """Video frames between start_ms and end_ms of the video clock (gap to the previous frame, RMS change against it)
    merged in time with the app's marks, touches and motion samples of the same pass, moved onto that clock."""
    rows = []
    for i, at in enumerate(times * 1000):
        if start_ms <= at <= end_ms:
            gap = at - times[i - 1] * 1000 if i else 0.0
            change = float(np.sqrt(np.mean((frames[i] - frames[i - 1]) ** 2))) if i else 0.0
            rows.append((at, f"{at:9.1f} frame {i} gap {gap:.1f} ms rms {change:.1f}"))
    for line in marks.splitlines():
        if mark := MARK.match(line):
            nanos, text = mark.group(2), f"mark {mark.group(1) or '-'}"
        elif touch := TOUCH.match(line):
            nanos, text = touch.group(2), f"touch {touch.group(1)}"
        elif sample := SAMPLE.match(line):
            rect = SAMPLE_RECT.search(line)
            nanos = sample.group(2)
            text = f"sample {sample.group(1)} value={sample.group(3)} target={sample.group(4)}" + (f" rect={rect.group(1)}" if rect else "")
        else:
            continue
        at = clock.from_uptime(int(nanos) / 1e6) * 1000
        if start_ms <= at <= end_ms:
            rows.append((at, f"{at:9.1f} {text}"))
    return [text for _, text in sorted(rows, key=lambda row: row[0])]


def frames_report(video: str, framestats: str, start_ms: float, end_ms: float, region: str | None) -> list[str]:
    clock = video_clock(Path(video).read_bytes(), Path(framestats).read_text())
    if clock is None:
        return ["clock: no screenrecord metadata or gfxinfo clocks, the marks cannot be placed on the video"]
    frames, times = decode(video, region)
    marks = Path(framestats).with_name(MARKS_FILE)
    return ([f"clock: video 0 ms is uptime {clock.uptime(0):.1f} ms; a sample is at its frame's vsync, its rect the pose drawn one frame before"]
            + window_lines(times, frames, marks.read_text() if marks.exists() else "", clock, start_ms, end_ms)
            + ["framestats rows (intended and completed on the video clock):"]
            + window_rows(Path(framestats).read_text(), clock, start_ms / 1000, end_ms / 1000))


def system_report(video: bytes, system: str) -> list[str]:
    if (start := first_frame_elapsed(video)) is None:
        return ["system: no screenrecord metadata in the video, the samples have no clock"]
    app, samples = parse_system(system, VideoClock(start, 0))

    def ms(at: float) -> str:
        return "start" if at == -math.inf else "end" if at == math.inf else f"{at * 1000:.0f}"

    return ([f"system: {len(samples)} samples, ime visible in {sum(s.ime is not None for s in samples)}, system back in {sum(s.back for s in samples)}"]
            + [f"system back {ms(start)}..{ms(end)} ms" for start, end in back_spans(samples, app)]
            + [f"ime {ms(start)}..{ms(end)} ms" for start, end, _ in ime_spans(samples)])


def video_verdict(found: list[Finding], ignore: set[str], expected: list[tuple[Expectation, list[tuple[float, float]]]],
                  ime: list[tuple[float, float, tuple[float, float, float, float]]], back: list[tuple[float, float]],
                  tolerance: Tolerance = NO_TOLERANCE) -> tuple[list[str], list[Finding]]:
    """Report lines of the findings and the findings that do not fail: a kind the flow ignores (kind-wide), one inside
    the visible IME or during a system back animation, one inside a flow's expectation within the tolerance. An
    expectation that matched no finding is listed as unused."""
    lines, excused, used = [], [], set()
    for finding in found:
        label = None
        if finding.kind in {"transition", *RECORDING_ONLY}:
            pass
        elif finding.kind in ignore:
            label = "ignore (kind-wide) " + finding.line()
        elif any(during(finding, (start, end + IME_LEAVE_SECONDS)) and inside(finding.box, (box[0], box[1], box[2] - IME_TOP_SLACK, box[3]))
                 for start, end, box in ime):
            label = "system ime " + finding.line()
        elif any(during(finding, span) for span in back):
            label = "system back " + finding.line()
        else:
            for number, (expectation, spans) in enumerate(expected):
                if expects(expectation, spans, finding, tolerance):
                    label = f"expected {finding.kind} {finding.start * 1000:.0f}-{finding.end * 1000:.0f} ms ({expectation.reason})"
                    used.add(number)
                    break
        if label:
            excused.append(finding)
        lines.append(f"  {label or finding.line()}")
    lines += [f"  unused expect: {expectation.text}" for number, (expectation, _) in enumerate(expected) if number not in used]
    return lines, excused


def video_size(video: str) -> tuple[int, int]:
    width, height = subprocess.check_output(["ffprobe", "-v", "error", "-select_streams", "v", "-show_entries",
                                             "stream=width,height", "-of", "csv=p=0", video], text=True).split(",")[:2]
    return int(width), int(height)


def finding_frames(found: list[Finding], stats: str, clock: VideoClock | None, path: Path) -> list[str]:
    """Writes the merged framestats of the pass to `path` and lists, per finding, the rows that cover its window."""
    merged = merge_dumps(stats)
    path.write_text(merged)
    rows = sum(len(frames) for frames in full_rows(merged)[0].values())
    lines = [f"framestats: {path.name}, {rows} rows of {full_rows(stats)[2]} dumps"]
    if clock is None:
        return lines + ["  framestats_missing: no clock, the findings cannot be placed on the framestats"]
    for finding in (f for f in found if f.kind != "transition"):
        lines += [f"  framestats rows for {finding.line()}"] + window_rows(merged, clock, finding.start, finding.end)
    return lines


def first_mark_lines(marks: str, clock: VideoClock) -> list[str]:
    """The video time of the first action mark of the pass: the origin `votes` measures the findings from."""
    spans = parse_marks(marks, clock.uptime(0))
    return [f"{FIRST_MARK_LABEL} {clock.from_uptime(spans[0][0]) * 1000:.0f} ms"] if spans else []


def gate(video: str, framestats: str, hz: float, region: str | None, ignore: set[str], flow: str = "") -> list[str]:
    """Findings on the screen recording. Its frame timing is printed but never fails: the recorder loads the phone,
    so a gap seen here is not judged (the timing pass is). The flow's `ignore:` and `expect:` lines, the app's marks
    and the system samples beside the framestats excuse findings (video_verdict)."""
    stats = Path(framestats).read_text()
    recorded = timing(parse_framestats(stats), 1000 / hz)
    lines = [f"video pass, under recording (never fails): {recorded.line()}"]
    frames, times = decode(video, region)
    lines.append(f"video: {len(frames)} frames" + (f", region {region}" if region else ""))
    found = analyse(frames, times) if len(frames) >= MIN_FRAMES else []
    tolerance = NO_TOLERANCE
    if found:
        size = video_size(video)
        place(found, frames.shape[1:], region, size)
        tolerance = Tolerance(screen_grid(frames.shape[1:], region, size), 1 / hz)
    ignore = ignore | set(flow_field(flow, "ignore").split())
    expectations = parse_expectations(flow)
    clock = video_clock(Path(video).read_bytes(), stats)
    marks, system = (Path(framestats).with_name(name) for name in (MARKS_FILE, SYSTEM_FILE))
    expected, ime, back = [], [], []
    if clock is None:
        lines.append("clock: no screenrecord metadata or gfxinfo clocks, expectations and system surfaces not applied")
        expected = [(expectation, []) for expectation in expectations]
    else:
        expected = [(e, expectation_spans(e, marks.read_text() if marks.exists() else "", clock)) for e in expectations]
        if system.exists():
            app, samples = parse_system(system.read_text(), clock)
            ime, back = ime_spans(samples), back_spans(samples, app)
            lines.append(f"system: {len(samples)} samples, ime visible in {sum(s.ime is not None for s in samples)}"
                         + "".join(f" (x {box[0]:.2f}..{box[1]:.2f} y {box[2]:.2f}..{box[3]:.2f})" for box in sorted({s.ime for s in samples if s.ime}))
                         + f", system back in {sum(s.back for s in samples)}")
        else:
            lines.append(f"system: no {SYSTEM_FILE}, the IME and the system back are not masked")
        lines += first_mark_lines(marks.read_text() if marks.exists() else "", clock)
    for kind in sorted(ignore):
        lines.append(f"ignore (kind-wide): {kind}")
    verdict, excused = video_verdict(found, ignore, expected, ime, back, tolerance)
    reasons = video_reasons(found, ignore, excused)
    return lines + verdict + finding_frames(found, stats, clock, Path(framestats).with_name(FULL_FILE)) \
        + ["motion_failed " + " ".join(reasons) if reasons else "motion_ok"]


VOTE_SPAN_MS = 300
FINDING_LINE = re.compile(r"^  (\w+)\s+(\d+)-(\d+) ms")
FIRST_MARK_LABEL = "first action mark:"
FIRST_MARK_LINE = re.compile(rf"^{FIRST_MARK_LABEL} (-?\d+) ms", re.M)


@dataclass
class Vote:
    kind: str
    start: float
    end: float
    runs: set[int]
    first: float = math.inf
    last: float = -math.inf
    placed: bool = True


def failed_reasons(report: str) -> list[str]:
    last = report.rstrip().splitlines()[-1] if report.strip() else ""
    if last == "motion_ok":
        return []
    return last.split()[1:] if last.startswith("motion_failed") else ["gate_error"]


def vote_groups(reports: list[str]) -> tuple[list[Vote], list[str]]:
    """Findings that fail a run (no expect, ignore or system surface excuses them), grouped by kind and by spans within
    VOTE_SPAN_MS of each other across runs, each measured from its run's first action mark (video time when a run
    has none); the other reasons of a run, counted per name."""
    found: list[tuple[str, float, float, int, float, float, bool]] = []
    others: dict[str, set[int]] = {}
    for number, report in enumerate(reports, 1):
        reasons = failed_reasons(report)
        kinds = {reason[len("finding_"):] for reason in reasons if reason.startswith("finding_")}
        for reason in reasons:
            if not reason.startswith("finding_"):
                others.setdefault(reason, set()).add(number)
        origin = FIRST_MARK_LINE.search(report)
        shift = float(origin.group(1)) if origin else 0.0
        for line in report.splitlines():
            if (match := FINDING_LINE.match(line)) and match.group(1) in kinds:
                start, end = float(match.group(2)), float(match.group(3))
                found.append((match.group(1), start - shift, end - shift, number, start, end, origin is not None))
    groups: list[Vote] = []
    for kind, start, end, number, first, last, placed in sorted(found):
        near = next((g for g in groups if g.kind == kind and start <= g.end + VOTE_SPAN_MS and end >= g.start - VOTE_SPAN_MS), None)
        if near:
            near.start, near.end = min(near.start, start), max(near.end, end)
            near.first, near.last = min(near.first, first), max(near.last, last)
            near.runs.add(number)
            near.placed = near.placed and placed
        else:
            groups.append(Vote(kind, start, end, {number}, first, last, placed))
    return groups, [f"{reason}\t{' '.join(map(str, sorted(runs)))}" for reason, runs in sorted(others.items())]


def votes(reports: list[str]) -> list[str]:
    """The video findings of several recorded passes judged by majority: a group in more than half of the runs fails
    (3 of 5, 2 of 3, 1 of 1), a group in fewer is a note for baseline.md and does not fail."""
    total = len(reports)
    groups, others = vote_groups(reports)
    lines = [f"video votes over {total} recorded passes, a finding fails when more than half of them show it"]
    reasons = []
    for group in groups:
        runs = " ".join(map(str, sorted(group.runs)))
        span = f"{group.first:.0f}-{group.last:.0f} ms"
        relative = f"{group.start:+.0f}..{group.end:+.0f} ms after the first action mark" if group.placed else ""
        if len(group.runs) * 2 > total:
            lines.append(f"  voted {group.kind} {span} in {len(group.runs)} of {total} runs ({runs})" + (f", {relative}" if relative else ""))
            reasons.append(f"finding_{group.kind}")
        else:
            lines.append(f"  note: finding_{group.kind} {span} in {len(group.runs)} of {total} video runs ({runs}), "
                         + (f"{relative}, " if relative else "") + "a baseline.md note, not judged")
    for entry in others:
        reason, runs = entry.split("\t")
        count = len(runs.split())
        if count * 2 > total:
            lines.append(f"  voted {reason} in {count} of {total} runs ({runs})")
            reasons.append(reason)
        else:
            lines.append(f"  note: {reason} in {count} of {total} video runs ({runs}), not judged")
    reasons = sorted(set(reasons))
    return lines + ["motion_failed " + " ".join(reasons) if reasons else "motion_ok"]


def flow_budget(flow: str, phone: str) -> dict[str, float] | None:
    prefix = f"budget {phone}:"
    return parse_budget(next((line[len(prefix):].strip() for line in flow.splitlines() if line.startswith(prefix)), None))


def flow_field(flow: str, key: str) -> str:
    return next((line[len(key) + 2:].strip() for line in flow.splitlines() if line.startswith(f"{key}: ")), "")


def tapped_flow(flow: str) -> bool:
    return any("start" in parse_budget(line.partition(":")[2]) for line in flow.splitlines() if line.startswith("budget "))


def header(phone: str, build: str, hz: float, pinned: bool, services: str) -> list[str]:
    """`services` is the value of `settings get secure enabled_accessibility_services`."""
    enabled = [service for service in services.split(":") if service.strip() not in ("", "null")]
    return [f"phone: {phone}", f"build: {build}",
            f"refresh: {hz:g} Hz " + ("pinned" if pinned else "peak, left to the system: frame timing is reported, not judged"),
            "accessibility: " + (", ".join(enabled) if enabled else "none")]


def cold(text: str, mark: str | None, hz: float, only: str | None = None) -> str:
    """The warm pass is the first run of a flow after an install and compiles its shaders."""
    return f"cold: {judge_run(text, mark, 1000 / hz, False, only=only).timing.line()}, not judged"


def parse_budget(text: str | None) -> dict[str, float] | None:
    """`hitches=13 freezes=0 start=150` of a flow's `budget <phone>:` line; None when the phone has no line."""
    if text is None:
        return None
    budgets = {"hitches": 0.0, "freezes": 0.0}
    for item in text.split():
        kind, _, value = item.partition("=")
        if kind not in BUDGETED or not value:
            raise ValueError(f"budget item {item!r}: use {', '.join(BUDGETED)} with =<number>")
        budgets[kind] = float(value)
    return budgets


def lift_speed(kind: str) -> float:
    return FLICK_LIFT_SPEED if kind == "flick" else DRAG_LIFT_SPEED


def stroke(kind: str, x1: int, y1: int, x2: int, y2: int, ms: int) -> list[tuple[int, str, int, int]]:
    """A flick or drag: full speed until SLOWING_FROM of its time, then slowing linearly to its lift-off speed (a share
    of the full speed); a drag holds still for DRAG_HOLD_MS before the up."""
    def speed(u: float) -> float:
        return 1.0 if u <= SLOWING_FROM else 1.0 - (1.0 - lift_speed(kind)) * (u - SLOWING_FROM) / (1.0 - SLOWING_FROM)

    steps = max(1, ms // PLAN_EVENT_MS)
    weights = [speed((i + 0.5) / steps) for i in range(steps)]
    total, travelled, events = sum(weights), 0.0, [(0, "down", x1, y1)]
    for i, weight in enumerate(weights, 1):
        travelled += weight / total
        events.append((round(ms * i / steps), "move", round(x1 + (x2 - x1) * travelled), round(y1 + (y2 - y1) * travelled)))
    return events + [(ms + (DRAG_HOLD_MS if kind == "drag" else 0), "up", x2, y2)]


def swipe(x1: int, y1: int, x2: int, y2: int, ms: int = SWIPE_DEFAULT_MS) -> list[tuple[int, str, int, int]]:
    """The path and time of `input swipe`: constant speed, the up at the end point when the time is over."""
    steps = max(1, ms // PLAN_EVENT_MS)
    moves = [(round(ms * i / steps), "move", round(x1 + (x2 - x1) * i / steps), round(y1 + (y2 - y1) * i / steps))
             for i in range(1, steps + 1)]
    return [(0, "down", x1, y1)] + moves + [(ms, "up", x2, y2)]


def pinch(x1: int, y1: int, x2: int, y2: int, ms: int, factor: float) -> list[tuple]:
    """Two fingers land on the points SECOND_FINGER_MS apart, move at constant speed to the points scaled by factor
    about their middle (over 1 spreads, under 1 pinches), hold DRAG_HOLD_MS still and lift in the reverse order."""
    mx, my = (x1 + x2) / 2, (y1 + y2) / 2

    def fingers(scale: float) -> tuple[int, int, int, int]:
        return (round(mx + (x1 - mx) * scale), round(my + (y1 - my) * scale), round(mx + (x2 - mx) * scale), round(my + (y2 - my) * scale))

    steps = max(1, ms // PLAN_EVENT_MS)
    start, end = SECOND_FINGER_MS, SECOND_FINGER_MS + ms
    moves = [(start + round(ms * i / steps), "move", *fingers(1 + (factor - 1) * i / steps)) for i in range(1, steps + 1)]
    last = fingers(factor)
    return ([(0, "down", x1, y1), (start, "down2", x1, y1, x2, y2)] + moves
            + [(end + DRAG_HOLD_MS, "up2", *last), (end + DRAG_HOLD_MS + SECOND_FINGER_MS, "up", *last[:2])])


def chaos(seed: int, touches: int, x1: int, y1: int, x2: int, y2: int) -> list[tuple[int, str, int, int]]:
    """Seeded touches inside the box the way `twitch` of the JVM tests makes them (client/ui/screens/src/jvmTest/.../Twitchy.kt):
    a tap, or one to five legs in any direction with holds and a jerk back before the up; CHAOS_MAX_GAP_MS at most
    between an up and the next down, so many land on a running move. One pointer, no cancel: Inject.java plays one."""
    random = Random(seed)
    reach = CHAOS_REACH * max(x2 - x1, y2 - y1)

    def inside(x: float, y: float) -> tuple[int, int]:
        return round(min(max(x, x1), x2)), round(min(max(y, y1), y2))

    events, at = [], 0
    for _ in range(touches):
        x, y = inside(random.uniform(x1, x2), random.uniform(y1, y2))
        events.append((at, "down", x, y))
        if random.randrange(CHAOS_TAP_ONE_IN) == 0:
            at += random.randint(1, CHAOS_MAX_TAP_MS)
        else:
            last = (0, 0)
            for _ in range(random.randint(1, CHAOS_MAX_LEGS)):
                angle, length = random.uniform(0, 2 * math.pi), reach * random.random()
                fx, fy = x, y
                x, y = inside(fx + length * math.cos(angle), fy + length * math.sin(angle))
                steps, step_ms = random.randint(1, CHAOS_MAX_STEPS), random.randint(CHAOS_MIN_STEP_MS, CHAOS_MAX_STEP_MS)
                for step in range(1, steps + 1):
                    at += step_ms
                    events.append((at, "move", round(fx + (x - fx) * step / steps), round(fy + (y - fy) * step / steps)))
                if random.randrange(CHAOS_LONG_HOLD_ONE_IN) == 0:
                    at += random.randint(1, CHAOS_MAX_LONG_HOLD_MS)
                elif random.randrange(CHAOS_HOLD_ONE_IN) == 0:
                    at += random.randint(1, CHAOS_MAX_HOLD_MS)
                last = (x - fx, y - fy)
            if random.randrange(CHAOS_JERK_ONE_IN) == 0:
                share = random.random() / 4
                x, y = inside(x - last[0] * share, y - last[1] * share)
                at += CHAOS_JERK_MS
                events.append((at, "move", x, y))
        events.append((at, "up", x, y))
        at += random.randint(0, CHAOS_MAX_GAP_MS)
    return events


def chaos_landing(log: MotionLog, only: str | None = None) -> tuple[int, list[str]]:
    """Each up judged on the first progress sample after it and before the next down: the target is one of the two
    rest states the value lies between. Value and target come from one frame, as a pager re-bases its position at
    rest. Returns the ups judged and the ones that land elsewhere."""
    samples = sorted((at, value, target, episode.action) for episode in log.episodes if not only or episode.action == only
                     for at, value, target in episode.samples)
    judged, off = 0, []
    for number, (kind, up) in enumerate(log.touches):
        if kind != "up":
            continue
        until = next((at for later, at in log.touches[number + 1:] if later == "down"), up + START_WINDOW_MS)
        first = next((sample for sample in samples if up < sample[0] <= until), None)
        if first is None:
            continue
        at, value, target, action = first
        judged += 1
        if not math.floor(value) - LANDING_SLACK <= target <= math.ceil(value) + LANDING_SLACK:
            off.append(f"{action} let go at {up:.0f} ms heads for {target:g} from {value:g}")
    return judged, off


def plan(steps: list[str]) -> list[str]:
    """Touch plan for dev/tools/beds/Inject.java: `tap:x,y` (down, TAP_HOLD_MS, up), `swipe:x1,y1,x2,y2[,ms]`, `flick:` and
    `drag:x1,y1,x2,y2,ms`, `longdrag:x,y,dx,dy,hold,ms` (a drag by dx,dy after the finger held still for hold ms),
    `chaos:seed,touches,x1,y1,x2,y2` (chaos), `pinch:x1,y1,x2,y2,ms,factor` (pinch), and `then:<ms>` between two inputs: the next one
    starts that long after the previous up."""
    lines, at, gap = [], 0, 0
    for step in steps:
        kind, _, args = step.partition(":")
        if kind == "then":
            gap = int(args)
            continue
        numbers = [int(float(value)) for value in args.split(",")]
        if kind == "tap":
            x, y = numbers[:2]
            events = [(0, "down", x, y), (TAP_HOLD_MS, "up", x, y)]
        elif kind in ("flick", "drag"):
            events = stroke(kind, *numbers[:5])
        elif kind == "longdrag":
            x1, y1, dx, dy, hold, ms = numbers[:6]
            events = [(0, "down", x1, y1)] + [(hold + offset, action, x, y) for offset, action, x, y in stroke("drag", x1, y1, x1 + dx, y1 + dy, ms)[1:]]
        elif kind == "swipe":
            events = swipe(*numbers[:5])
        elif kind == "chaos":
            events = chaos(*numbers[:6])
        elif kind == "pinch":
            events = pinch(*numbers[:5], float(args.split(",")[5]))
        else:
            raise ValueError(f"no touch plan step {step!r}")
        at += gap if lines else 0
        lines += [" ".join(map(str, (at + offset, *rest))) for offset, *rest in events]
        at += events[-1][0]
        gap = 0
    return lines


PRESS_RMS = 12.0
RESPONSE_RMS = 8.0
NOISE_MARGIN = 3.0
PRESS_BLOCK = 6


def box_mask(shape: tuple[int, int], box: tuple[int, int, int, int], panel: tuple[int, int]) -> np.ndarray:
    height, width = shape
    x1, y1, x2, y2 = box
    sx, sy = width / panel[0], height / panel[1]
    mask = np.zeros(shape, bool)
    mask[int(y1 * sy):math.ceil(y2 * sy), int(x1 * sx):math.ceil(x2 * sx)] = True
    return mask


def area_change(a: np.ndarray, b: np.ndarray, mask: np.ndarray) -> float:
    """The largest RMS change of a PRESS_BLOCK square at least half inside the mask, so a small dot counts on a
    whole screen."""
    height, width = (size - size % PRESS_BLOCK for size in mask.shape)

    def blocks(values: np.ndarray) -> np.ndarray:
        return values[:height, :width].reshape(height // PRESS_BLOCK, PRESS_BLOCK, width // PRESS_BLOCK, PRESS_BLOCK).sum(axis=(1, 3))

    counts = blocks(mask.astype(np.float32))
    inside = counts >= PRESS_BLOCK * PRESS_BLOCK / 2
    if not inside.any():
        return 0.0
    return float(np.sqrt((blocks((a - b) ** 2 * mask)[inside] / counts[inside]).max()))


def press_response(frames: np.ndarray, times: np.ndarray, press: np.ndarray, ui: np.ndarray) -> tuple[float | None, float | None]:
    """The press frame is the first change inside the pressed element (the show_touches dot); the response is the first
    frame from it whose ui area, the pressed element left out, differs from the frame before the press by more than
    NOISE_MARGIN times the largest frame-to-frame change of that area before the press. Returns the press time and the
    delay to the response, in seconds."""
    pressed = next((i for i in range(1, len(frames)) if area_change(frames[i], frames[i - 1], press) > PRESS_RMS), None)
    if pressed is None:
        return None, None
    area = ui & ~press
    noise = max((area_change(frames[i], frames[i - 1], area) for i in range(1, pressed)), default=0.0)
    bar = max(RESPONSE_RMS, NOISE_MARGIN * noise)
    before = frames[pressed - 1]
    hit = next((i for i in range(pressed, len(frames)) if area_change(frames[i], before, area) > bar), None)
    return float(times[pressed]), (float(times[hit] - times[pressed]) if hit is not None else None)


def press_line(video: str, panel: tuple[int, int], press: tuple[int, int, int, int], ui: tuple[int, int, int, int] | None) -> str:
    frames, times = decode(video)
    shape = frames.shape[1:]
    ui_mask = box_mask(shape, ui, panel) if ui else np.ones(shape, bool)
    at, delay = press_response(frames, times, box_mask(shape, press, panel), ui_mask)
    if at is None:
        return "no_press"
    return f"press_at={at:.3f} " + (f"delay_ms={delay * 1000:.0f}" if delay is not None else "no_response")


def numbers(text: str) -> tuple[int, ...]:
    return tuple(int(value) for value in text.split(","))


RUN_LINE = re.compile(r"^\s+run \d+: (.*)$", re.M)
RUN_COLUMN = re.compile(r"(p50|hitches|freezes|dropped vsyncs|drops|start|follow|rest) ([\d.]+)")


REGION_BLINK = 3.0
REGION_BLINK_KEEP = 5.0
BLACK_LUMA = 10.0
STALL_CHANGE = 0.2
STALL_SECONDS = 0.1


def region_blinks(frames: np.ndarray, times: np.ndarray) -> list[Finding]:
    """One frame of a resting region that differs from both neighbours while the neighbours match: a picture dropped for a frame."""
    found = []
    for i in range(2, len(frames) - 1):
        before = float(np.abs(frames[i] - frames[i - 1]).mean())
        after = float(np.abs(frames[i] - frames[i + 1]).mean())
        across = float(np.abs(frames[i - 1] - frames[i + 1]).mean())
        resting = float(np.abs(frames[i - 1] - frames[i - 2]).mean())
        steady = resting < REGION_BLINK and across * REGION_BLINK_KEEP < min(before, after)
        if before > REGION_BLINK and after > REGION_BLINK and steady:
            found.append(Finding("blink", float(times[i]), float(times[i + 1]), f"change {before:.1f}/{after:.1f}, neighbours {across:.1f}"))
    return found


def black_holes(frames: np.ndarray, times: np.ndarray) -> list[Finding]:
    """A run of black frames of a region between two frames that show a picture."""
    dark = frames.mean(axis=(1, 2)) < BLACK_LUMA
    found, start = [], None
    for i, black in enumerate(dark):
        if black and start is None and i > 0:
            start = i
        elif not black and start is not None:
            found.append(Finding("black", float(times[start]), float(times[i]), f"{i - start} frames"))
            start = None
    return found


def stalls(frames: np.ndarray, times: np.ndarray, longest: float = STALL_SECONDS) -> list[Finding]:
    """A gap longer than `longest` between two frames that changed the region, while it moves before and after: a held pose or a missed present."""
    moved = np.flatnonzero(np.abs(np.diff(frames, axis=0)).mean(axis=(1, 2)) > STALL_CHANGE) + 1
    found = []
    for before, after in zip(moved, moved[1:]):
        gap = float(times[after] - times[before])
        if gap > longest:
            found.append(Finding("stall", float(times[before]), float(times[after]), f"{gap * 1000:.0f} ms without a change"))
    return found


COUNTER_CLIP = Path(__file__).resolve().parents[2] / "client/ui/screens/src/commonMain/composeResources/files/demo_clip.mp4"
COUNTER_BLUE = (25.0, 75.0)
COUNTER_FILL = 0.25
COUNTER_MIN_WIDTH = 0.5
COUNTER_ASPECT_SLACK = 0.12
COUNTER_SIZE = (24, 48)
COUNTER_MATCH = 0.2
COUNTER_WRAP = 10
COUNTER_WINDOW = 1.0
COUNTER_ADVANCE = 10
COUNTER_GAP = 0.3
COUNTER_ENDED = 2


@dataclass
class CounterRead:
    at: float
    frame: int


def longest_run(flags: np.ndarray) -> tuple[int, int] | None:
    best, start = None, None
    for i, flag in enumerate(list(flags) + [False]):
        if flag and start is None:
            start = i
        elif not flag and start is not None:
            if best is None or i - start > best[1] - best[0]:
                best = (start, i)
            start = None
    return best


def counter_box(frame: np.ndarray) -> tuple[int, int, int, int] | None:
    """The blue field of the counter clip: rows, then columns, mostly of its luma."""
    blue = (frame >= COUNTER_BLUE[0]) & (frame <= COUNTER_BLUE[1])
    rows = longest_run(blue.mean(axis=1) > COUNTER_FILL)
    if rows is None:
        return None
    cols = longest_run(blue[rows[0]:rows[1]].mean(axis=0) > COUNTER_FILL)
    return None if cols is None else (rows[0], rows[1], cols[0], cols[1])


def counter_face(frame: np.ndarray, box: tuple[int, int, int, int]) -> np.ndarray:
    top, bottom, left, right = box
    face = resize_to(frame[top:bottom, left:right], COUNTER_SIZE)
    return (face - face.mean()) / (face.std() + 1e-6)


def resize_to(picture: np.ndarray, size: tuple[int, int]) -> np.ndarray:
    rows = np.linspace(0, picture.shape[0] - 1, size[0]).round().astype(int)
    cols = np.linspace(0, picture.shape[1] - 1, size[1]).round().astype(int)
    return picture[np.ix_(rows, cols)]


def counter_faces(clip_frames: np.ndarray) -> tuple[np.ndarray, float]:
    """Faces of every frame of the counter clip and the width over height of its blue field."""
    boxes = [counter_box(frame) for frame in clip_frames]
    top, bottom, left, right = boxes[0]
    return np.stack([counter_face(frame, box) for frame, box in zip(clip_frames, boxes)]), (right - left) / (bottom - top)


def counter_reads(frames: np.ndarray, times: np.ndarray, faces: np.ndarray, aspect: float) -> list[CounterRead]:
    """The counter clip's frame number in every recorded frame that shows it whole and at least half the screen wide."""
    reads = []
    for frame, at in zip(frames, times):
        box = counter_box(frame)
        if box is None:
            continue
        top, bottom, left, right = box
        if right - left < frame.shape[1] * COUNTER_MIN_WIDTH or abs((right - left) / (bottom - top) / aspect - 1) > COUNTER_ASPECT_SLACK:
            continue
        misses = np.abs(faces - counter_face(frame, box)).mean(axis=(1, 2))
        best = int(misses.argmin())
        if misses[best] < COUNTER_MATCH:
            reads.append(CounterRead(float(at), best))
    return reads


def counter_verdict(reads: list[CounterRead], length: int) -> tuple[bool, list[str]]:
    """Every visit of the clip, reads with no gap over COUNTER_GAP, has to play."""
    if not reads:
        return False, ["counter: never seen whole in the recording"]
    visits = [[reads[0]]]
    for before, after in zip(reads, reads[1:]):
        if after.at - before.at > COUNTER_GAP:
            visits.append([])
        visits[-1].append(after)
    ended = [visit for visit in visits if visit[0].frame >= length - 1 - COUNTER_ENDED]
    judged = [visit for visit in visits if visit not in ended]
    verdicts = [visit_verdict(visit, length) for visit in judged]
    stalled = any(not visit.advanced for visit in verdicts)
    stray = any(visit.backs for visit in verdicts)
    ok = bool(judged) and not stalled and not stray
    named = [name for name, found in (("stalled", stalled), ("stray frames", stray)) if found]
    return ok, [line for visit in verdicts for line in visit.lines] + [
        f"counter: {len(judged)} visits judged, {len(ended)} on the ended clip skipped, {', '.join(named) or 'plays'}"]


@dataclass
class VisitVerdict:
    advanced: bool
    backs: list[str]
    lines: list[str]


def visit_verdict(reads: list[CounterRead], length: int, advance: int = COUNTER_ADVANCE, window: float = COUNTER_WINDOW) -> VisitVerdict:
    """A visit stalls when the counter does not move by `advance` frames within `window` of its first read, and shows a stray
    frame when it steps back once it moved. A step away from the clip's last frames is a loop or a replay, not a step back."""
    opened = reads[0].at
    first = reads[0].frame
    early = [read for read in reads if read.at <= opened + window]
    moved = 0
    previous = first
    for read in early:
        step = read.frame - previous
        moved += step + length if step < 0 and previous >= length - COUNTER_WRAP and read.frame <= COUNTER_WRAP else max(step, 0)
        previous = read.frame
    backs, played = [], False
    for before, after in zip(reads, reads[1:]):
        looped = before.frame >= length - COUNTER_WRAP
        if played and after.frame < before.frame and not looped:
            backs.append(f"back {before.frame:04d} -> {after.frame:04d} at {after.at * 1000:.0f} ms")
        played = played or after.frame > before.frame
    last = reads[-1]
    lines = [f"counter: first {first:04d} at {opened * 1000:.0f} ms, {len(early)} reads in {window:.1f} s, advanced {moved} frames (need {advance})",
             f"counter: {len(reads)} reads, last {last.frame:04d} at {last.at * 1000:.0f} ms, {len(backs)} steps back"] + backs
    return VisitVerdict(moved >= advance, backs, lines)


def counter_report(video: str, clip: Path = COUNTER_CLIP) -> tuple[bool, list[str]]:
    faces, aspect = counter_faces(decode(str(clip))[0])
    frames, times = decode(video)
    return counter_verdict(counter_reads(frames, times, faces, aspect), len(faces))


def region_report(video: str, region: str, kind: str, since: float = 0.0, until: float = float("inf")) -> list[str]:
    frames, times = decode(video, region)
    inside = (times >= since) & (times <= until)
    frames, times = frames[inside], times[inside]
    found = {"blink": region_blinks, "black": black_holes, "stall": stalls}[kind](frames, times)
    return [finding.line() for finding in found] + [f"{kind}: {len(found)}"]


def run_summary(out: Path) -> list[str]:
    def text(name: str) -> str:
        return (out / name).read_text(errors="replace") if (out / name).exists() else ""
    timing, report = text("timing.txt"), text("report.txt").strip().splitlines()
    build = next((line.removeprefix("build: ") for line in timing.splitlines() if line.startswith("build: ")), "unknown")
    runs = [dict(RUN_COLUMN.findall(m[1])) for m in RUN_LINE.finditer(timing)]
    keys = [key for key in ("hitches", "freezes", "dropped vsyncs", "drops", "start", "follow", "rest", "p50") if any(key in run for run in runs)]
    columns = {key: [run.get(key, "-") for run in runs] for key in keys}
    lines = [f"{out.parent.name}/{out.name}  {report[-1] if report else 'no verdict'}  {text('sf.txt').strip() or 'sf_dropped: none'}  build {build}",
             "  runs " + "  ".join(f"{key} {','.join(values)}" for key, values in columns.items() if values)]
    lines += ["  " + line.strip() for line in timing.splitlines() if line.strip().startswith(("median:", "as a budget line"))]
    return lines


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    pass_timing = commands.add_parser("timing", help="verdict of the timing runs: framestats files, one per run")
    pass_timing.add_argument("framestats", nargs="+")
    pass_timing.add_argument("--hz", type=float, required=True)
    pass_timing.add_argument("--flow", help="flow file; its `budget <phone>:` line sets the budgets, no line: reported, not judged")
    pass_timing.add_argument("--phone", help="phone name of the budget line and the header")
    pass_timing.add_argument("--build", default="unknown", help="build of the header")
    pass_timing.add_argument("--a11y", default="", help="enabled accessibility services for the header")
    pass_timing.add_argument("--unpinned", action="store_true", help="refresh rate left to the system: reported, not judged")
    pass_timing.add_argument("--cold", help="framestats of the warm pass, printed as the cold: line")
    pass_timing.add_argument("--indicative", action="store_true", help="frame timing is reported but does not fail (emulator)")
    pass_timing.add_argument("--baseline", action="store_true", help="print the budget line for the median of the runs")
    pass_timing.add_argument("--marks", action="store_true", help=f"judge only the frames inside the action marks in {MARKS_FILE} beside each dump")
    pass_timing.add_argument("--tap", action="store_true", help="a tapped flow: keep the composing frames of a mark window out of hitches when the log has no touches")
    pass_timing.add_argument("--interrupt", action="store_true", help="judge the second input of the flow's touch plan from the log")
    pass_timing.add_argument("--chaos", action="store_true", help="judge where each up of a chaos: step heads from the log (chaos_landing)")
    pass_video = commands.add_parser("gate", help="findings on the video of the recording pass")
    pass_video.add_argument("video")
    pass_video.add_argument("framestats")
    pass_video.add_argument("--hz", type=float, required=True)
    pass_video.add_argument("--region")
    pass_video.add_argument("--ignore", default="", help="finding kinds that do not fail the gate, comma separated")
    pass_video.add_argument("--flow", help=f"flow file: its `ignore:` and `expect:` lines; {MARKS_FILE} and {SYSTEM_FILE} are read beside the framestats")
    pass_votes = commands.add_parser("votes", help="majority verdict over the gate reports of several recorded passes")
    pass_votes.add_argument("reports", nargs="+")
    pass_system = commands.add_parser("system", help=f"system back and IME spans of a {SYSTEM_FILE} on the clock of the video it was sampled beside")
    pass_system.add_argument("video")
    pass_system.add_argument("system")
    pass_frames = commands.add_parser("frames", help=f"video frames of a window next to the marks, touches and motion samples of {MARKS_FILE} beside the framestats, on the video clock")
    pass_frames.add_argument("video")
    pass_frames.add_argument("framestats")
    pass_frames.add_argument("--from", dest="start", type=float, required=True, help="ms on the video clock, as in a finding")
    pass_frames.add_argument("--to", dest="end", type=float, required=True)
    pass_frames.add_argument("--region", help="x,y,w,h of the video the RMS change is measured in")
    pass_plan = commands.add_parser("plan", help="touch plan for Inject.java from tap:, swipe:, flick:, drag: and then: steps")
    pass_plan.add_argument("steps", nargs="+")
    pass_press = commands.add_parser("press", help="delay from a press (show_touches on) to the first frame the UI answers it")
    pass_press.add_argument("video")
    pass_press.add_argument("--panel", required=True, help="panel size W,H in px, the space of the boxes")
    pass_press.add_argument("--press", required=True, help="pressed element box x1,y1,x2,y2")
    pass_press.add_argument("--ui", help="box x1,y1,x2,y2 where the answer shows; default the whole screen")
    pass_summary = commands.add_parser("summary", help="one block per kept motion result dir: verdict, sf_dropped, build, the per-run columns and the median")
    pass_summary.add_argument("dirs", nargs="+")
    for kind, about in (("blink", "one-frame drops of a region's picture"), ("black", "black runs of a region between two shown frames"), ("stall", "gaps between changed frames of a moving region")):
        pass_region = commands.add_parser(kind, help=f"{about} in a recording; exit 3 when any")
        pass_region.add_argument("video")
        pass_region.add_argument("--region", required=True, help="x,y,w,h in video pixels")
        pass_region.add_argument("--since", type=float, default=0.0, help="video second the check starts at")
        pass_region.add_argument("--until", type=float, default=float("inf"), help="video second the check ends at")
    pass_counter = commands.add_parser("counter", help="the demo counter clip advances after it opens and never steps back; exit 3 when it stalls or shows a stray frame")
    pass_counter.add_argument("video")
    args = parser.parse_args()
    if args.command == "counter":
        ok, lines = counter_report(args.video)
        print("\n".join(lines))
        return 0 if ok else 3
    if args.command in ("blink", "black", "stall"):
        lines = region_report(args.video, args.region, args.command, args.since, args.until)
        print("\n".join(lines))
        return 0 if lines[-1].endswith(": 0") else 3
    if args.command == "summary":
        print("\n".join(line for out in args.dirs for line in run_summary(Path(out))))
        return 0
    if args.command == "press":
        print(press_line(args.video, numbers(args.panel), numbers(args.press), numbers(args.ui) if args.ui else None))
        return 0
    if args.command == "plan":
        print("\n".join(plan(args.steps)))
        return 0
    if args.command == "votes":
        lines = votes([Path(path).read_text() if Path(path).exists() else "" for path in args.reports])
        print("\n".join(lines))
        return 0 if lines[-1] == "motion_ok" else 3
    if args.command == "frames":
        print("\n".join(frames_report(args.video, args.framestats, args.start, args.end, args.region)))
        return 0
    if args.command == "system":
        print("\n".join(system_report(Path(args.video).read_bytes(), Path(args.system).read_text())))
        return 0
    if args.command == "timing":
        texts = [Path(path).read_text() for path in args.framestats]
        marks = None
        if args.marks:
            files = [Path(path).with_name(MARKS_FILE) for path in args.framestats + ([args.cold] if args.cold else [])]
            marks = [file.read_text() if file.exists() else "" for file in files]
        flow = Path(args.flow).read_text() if args.flow else ""
        only = flow_field(flow, "judge") or None
        head = header(args.phone, args.build, args.hz, not args.unpinned, args.a11y) if args.phone else []
        if args.cold:
            head.append(cold(Path(args.cold).read_text(), marks.pop() if marks else None, args.hz, only))
        budgets = flow_budget(flow, args.phone) if args.phone else None
        tap = args.tap or tapped_flow(flow)
        measured = baseline(texts, args.hz, marks, tap, only) if args.baseline else []
        lines = (measured[1:] + [f"budget {args.phone or '<phone>'}: {measured[0]}"] if args.baseline
                 else head + timing_report(texts, args.hz, budgets, args.indicative or args.unpinned, marks, tap, args.interrupt, args.phone, only, args.chaos))
    else:
        lines = gate(args.video, args.framestats, args.hz, args.region, set(filter(None, args.ignore.split(","))),
                     Path(args.flow).read_text() if args.flow else "")
    print("\n".join(lines))
    return 0 if getattr(args, "baseline", False) or lines[-1] == "motion_ok" else 3


if __name__ == "__main__":
    sys.exit(main())
