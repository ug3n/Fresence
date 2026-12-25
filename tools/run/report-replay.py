#!/usr/bin/env python3
"""Touches of a dev report for tools/run/android replay: report-replay.py plan|info <report folder> <width> <height>.

plan prints Inject.java lines, "<at ms> <down|move|up> <x> <y>", the first touch at 0 ms, positions scaled from the
report's screen to the given one. A gesture cut by the 20 s window (moves before any down) and every pointer but the
first are dropped. info prints the plan's length in ms and the route the first touch landed on: the latest route change
or frame screen mark at the first down, else the first one after it, else the report's route at send. restore prints the
demo name and the `restore` intent extra (room, scroll, viewer) of the latest state keyframe at or before the first down,
and fails for a report with no keyframe. compare <phone shot> <first frame> prints the mean difference of the two
downscaled gray images without the status bar and fails above MISMATCH_LIMIT.
"""

import json
import sys
from pathlib import Path

NS_PER_MS = 1_000_000
PHASES = {"down": "down", "move": "move", "up": "up", "cancel": "up"}


def plan(report, events, width, height):
    screen_w, screen_h = report["device"]["screen_px"]
    touches = [e for e in events if e["type"] == "touch" and e.get("pointer", 0) == 0]
    first = next((i for i, e in enumerate(touches) if e["phase"] == "down"), None)
    if first is None:
        return []
    touches = touches[first:]
    origin = touches[0]["t_ns"]
    return [(round((e["t_ns"] - origin) / NS_PER_MS), PHASES[e["phase"]], round(e["x"] * width / screen_w), round(e["y"] * height / screen_h))
            for e in touches]


def start_route(report, events):
    downs = [e["t_ns"] for e in events if e["type"] == "touch" and e.get("pointer", 0) == 0 and e["phase"] == "down"]
    screens = [(e["t_ns"], e["route"] if e["type"] == "route" else e.get("marks", {}).get("screen")) for e in events if e["type"] in ("route", "frame")]
    screens = [(at, route) for at, route in screens if route]
    if downs and screens:
        before = [route for at, route in screens if at <= downs[0]]
        return before[-1] if before else screens[0][1]
    return report.get("route") or "unknown"


def lines(steps):
    return [f"{at} {phase} {x} {y}" for at, phase, x, y in steps]


RESTORED_PARTS = ("room", "scroll", "viewer", "studio")
STATUS_BAR_SHARE = 0.06
THUMB_WIDTH = 48
MISMATCH_LIMIT = 0.15


def start_keyframe(events):
    """The latest keyframe at or before the first down, None for a report that has none."""
    downs = [e["t_ns"] for e in events if e["type"] == "touch" and e.get("pointer", 0) == 0 and e["phase"] == "down"]
    keyframes = [e for e in events if e["type"] == "keyframe" and (not downs or e["t_ns"] <= downs[0])]
    return max(keyframes, key=lambda e: e["t_ns"])["state"] if keyframes else None


def restore_args(state):
    """The demo name and the `restore` intent extra of a keyframe."""
    parts = ";".join(f"{key}={state[key]}" for key in RESTORED_PARTS if key in state)
    return state.get("demo", ""), parts


def thumb(path):
    import subprocess

    height = THUMB_WIDTH * 2
    crop = f"100%x{round(100 * (1 - STATUS_BAR_SHARE))}%+0+{{top}}"
    probe = subprocess.run(["magick", "identify", "-format", "%h", str(path)], capture_output=True, check=True, text=True)
    top = round(int(probe.stdout) * STATUS_BAR_SHARE)
    raw = subprocess.run(
        ["magick", str(path), "-crop", crop.format(top=top), "+repage", "-resize", f"{THUMB_WIDTH}x{height}!", "-colorspace", "Gray", "-depth", "8", "gray:-"],
        capture_output=True, check=True,
    ).stdout
    return raw


def difference(a, b):
    """Mean absolute difference of two equally long 8-bit gray buffers, 0 to 1."""
    if len(a) != len(b) or not a:
        return 1.0
    return sum(abs(x - y) for x, y in zip(a, b)) / (255 * len(a))


def compare(phone, first_frame, limit=MISMATCH_LIMIT):
    diff = difference(thumb(phone), thumb(first_frame))
    return diff, diff <= limit


def main():
    mode = sys.argv[1]
    if mode == "compare":
        diff, same = compare(sys.argv[2], sys.argv[3])
        print(f"{diff:.3f}")
        if not same:
            sys.exit(f"phone screen {sys.argv[2]} differs from the report's first frame {sys.argv[3]} (difference {diff:.3f}, limit {MISMATCH_LIMIT})")
        return
    folder, width, height = Path(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
    report = json.loads((folder / "report.json").read_text())
    events = [json.loads(line) for line in (folder / "events.jsonl").read_text().splitlines() if line.strip()]
    steps = plan(report, events, width, height)
    if not steps:
        sys.exit(f"report {report['id']} has no touch to replay")
    if mode == "plan":
        print("\n".join(lines(steps)))
    elif mode == "info":
        print(steps[-1][0], start_route(report, events))
    elif mode == "restore":
        state = start_keyframe(events)
        if state is None:
            sys.exit(f"report {report['id']} has no state keyframe (sent by a build before the keyframe); replay needs a newer report")
        demo, parts = restore_args(state)
        print(demo or "-", parts or "-")
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
