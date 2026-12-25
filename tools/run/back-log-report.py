#!/usr/bin/env python3
"""Numbers of tools/run/android back-log files: back-log-report.py <log>... [--events].

Per gesture: events, interval median and max between progress events, largest progress step,
progress at the last event before the finger lifted is not known here, so the return is the tail
after the largest progress; between gestures, the gap from cancelled or completed to the next
started (negative when the start arrived first).
"""

import statistics
import sys


def parse(path):
    events = []
    for line in open(path):
        words = line.split()
        if not words or not words[0].startswith("back_gesture_"):
            continue
        fields = dict(w.split("=", 1) for w in words[1:])
        events.append((words[0].removeprefix("back_gesture_"), float(fields.get("progress", 0)), int(fields["t_ms"])))
    return events


def gestures(events):
    current = []
    for event in events:
        current.append(event)
        if event[0] in ("cancelled", "completed"):
            yield current
            current = []
    if current:
        yield current


def report(path, show_events):
    events = parse(path)
    print(path)
    if show_events and events:
        t0 = events[0][2]
        for phase, progress, at in events:
            print(f"  {at - t0:6d} {phase:10s} {progress:.4f}")
    previous_end = None
    for n, gesture in enumerate(gestures(events), 1):
        start = gesture[0][2]
        progress = [(p, t) for phase, p, t in gesture if phase == "progressed"]
        gaps = [b[1] - a[1] for a, b in zip(progress, progress[1:])]
        steps = [abs(b[0] - a[0]) for a, b in zip(progress, progress[1:])]
        peak = max((p for p, _ in progress), default=0)
        end = gesture[-1]
        since = f" start {start - previous_end:+d} ms after the previous end" if previous_end is not None else ""
        print(
            f"  #{n} {gesture[0][0]}..{end[0]}: {len(progress)} progress, interval median {statistics.median(gaps) if gaps else 0:.0f} "
            f"max {max(gaps, default=0)} ms, largest step {max(steps, default=0):.4f}, peak {peak:.4f}, "
            f"last progress {progress[-1][0] if progress else 0:.4f}, {end[2] - start} ms{since}"
        )
        previous_end = end[2]


if __name__ == "__main__":
    args = [a for a in sys.argv[1:] if a != "--events"]
    if not args:
        sys.exit(__doc__)
    for path in args:
        report(path, "--events" in sys.argv)
