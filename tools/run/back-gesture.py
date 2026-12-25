#!/usr/bin/env python3
"""Touch plan of one back gesture case for dev/tools/beds/Inject.java: back-gesture.py <case> <width> <height>.

Lines are "<at ms> <down|move|up> <x> <y>". A case is a list of swipes; each swipe is (ms, share of
the width from the edge) points, with moves every FRAME_MS between them. The next swipe of a case
goes down GAP_MS after the previous up, inside the system's return of the page.
"""

import sys

FRAME_MS = 8
EDGE_PX = 3
GAP_MS = 60

SLOW = [(0, 0), (900, 0.55), (1100, 0.55)]
FLING = [(0, 0), (90, 0.3)]
CANCEL_EARLY = [(0, 0), (300, 0.04), (400, 0.04)]
CANCEL_LATE = [(0, 0), (500, 0.55), (650, 0.55), (750, 0.08)]

CASES = {
    "commit": [SLOW],
    "fling": [FLING],
    "cancel-early": [CANCEL_EARLY],
    "cancel-late": [CANCEL_LATE],
    "cancel-5": [CANCEL_LATE] * 5,
    "right-edge": [SLOW],
}


def plan(case, width, height):
    y = height // 2
    mirror = case == "right-edge"

    def x_of(share):
        x = EDGE_PX + share * (width - 2 * EDGE_PX)
        return width - x if mirror else x

    lines, start = [], 0
    for points in CASES[case]:
        lines.append(f"{start} down {x_of(points[0][1]):.1f} {y}")
        for (t0, s0), (t1, s1) in zip(points, points[1:]):
            steps = max(1, (t1 - t0) // FRAME_MS)
            for i in range(1, steps + 1):
                at = start + t0 + (t1 - t0) * i // steps
                lines.append(f"{at} move {x_of(s0 + (s1 - s0) * i / steps):.1f} {y}")
        end = start + points[-1][0]
        lines.append(f"{end} up {x_of(points[-1][1]):.1f} {y}")
        start = end + GAP_MS
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    if len(sys.argv) != 4 or sys.argv[1] not in CASES:
        sys.exit(f"usage: back-gesture.py {{{'|'.join(CASES)}}} <width> <height>")
    sys.stdout.write(plan(sys.argv[1], int(sys.argv[2]), int(sys.argv[3])))
