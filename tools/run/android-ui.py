# /// script
# requires-python = ">=3.11"
# dependencies = ["uiautomator2==3.7.0"]
# ///
"""Prints text|content-desc|bounds of the active window on $ANDROID_SERIAL once two dumps in a row agree.

--dot-of-rows reads the rows of an earlier dump from stdin, without a device, and prints the box of the recording dot of
a running clip recording, nothing while it is paused. A running clock changes every second, so the dump that shows it is
the one read of the dot: a read while recording would let the recorder run on.

--clip-total prints the length in seconds of a paused clip recording, nothing while it records.

--clipboard prints the device clipboard.

--open-tile prints `x1 y1 x2 y2` of the open media tile in a room, nothing when no tile is open.

--toggles prints `<card name>|<bounds>` of each card's Details control instead.
A card is the nearest enabled clickable node around the control; the control is the card's lowest
inner control, centered and narrower than the card (a poll, tiles or a pill in the card do not matter). The card name
is its first text longer than one letter outside its inner controls (the avatar initial is one letter). The card that
holds an open media tile (its stage bar's Full screen and Close on one row) is also printed as `@open`, which needs no
header on screen.

--tile <description> prints `x y` of the centre of the node with that description when its box is square and the node or
its parent is clickable, then the rows of the same dump. Compose puts the description of a tile on a child of its
clickable node; the grandparent does not count, since the card around the tile is clickable too. A node's box is the part of it no other node covers or the screen edge cuts, and a shaped
media tile (circle, cookie, clover) is square and takes a tap only inside its shape, so the centre of a cut box can miss
the tile and land on its card, whose click collapses the card.

uiautomator2 keeps its server (app_process with u2.jar from /data/local/tmp) running between calls, so a
dump takes ~70 ms instead of ~2 s for `uiautomator dump`. A plain `uiautomator dump` kills that server and
the next call starts it again. The server drops the connection now and then while the app restarts.
"""
import os
import re
import sys
import time
import xml.etree.ElementTree as ET
from http.client import HTTPException
from pathlib import Path

SETTLE_ATTEMPTS = 20
SETTLE_PAUSE_SECONDS = 0.1
SETTLE_SECONDS = 6
DUMP_ATTEMPTS = 5
DUMP_RETRY_SECONDS = 0.3
DETAILS = "Details"
FULL_SCREEN = "Full screen"
CLOSE = "Close"
OPEN_CARD = "@open"
SQUARE_SHARE = 0.03
CENTER_SHARE = 0.05
NARROW_SHARE = 0.9
RUNNING_CLOCK = re.compile(r"\d+:\d\d")
CLOCK_ROW = re.compile(r"^\d+:\d\d(?=( / \d+:\d\d)?\|)")
PAUSED_CLOCK = re.compile(r"\d+:\d\d / (?P<minutes>\d+):(?P<seconds>\d\d)")
BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
def dump(device):
    for attempt in range(DUMP_ATTEMPTS):
        try:
            return device.dump_hierarchy(root_in_active=True)
        except (HTTPException, OSError, ValueError) as error:
            if attempt == DUMP_ATTEMPTS - 1:
                sys.exit(f"error: uiautomator2 dump failed: {error!r}")
            print(f"ui_dump_retry attempt={attempt + 1} error={type(error).__name__}", file=sys.stderr)
            time.sleep(DUMP_RETRY_SECONDS)


def rows(root):
    return [
        f"{node.get('text', '')}|{node.get('content-desc', '')}|{node.get('bounds', '')}"
        for node in root.iter("node")
        if node.get("text") or node.get("content-desc")
    ]


def box(node):
    match = BOUNDS.fullmatch(node.get("bounds", ""))
    return tuple(int(value) for value in match.groups()) if match else (0, 0, 0, 0)


def steady_rows(root):
    return [CLOCK_ROW.sub("#:##", row) for row in rows(root)]


def dot_of_rows(lines):
    """`x1,y1,x2,y2` of the recording dot, which RecordingClock draws left of the running clock within two text
    heights. A paused clip shows `0:05 / 0:58` instead, so it has no dot."""
    for line in lines:
        text, _, bounds = line.split("|")
        if RUNNING_CLOCK.fullmatch(text):
            left, top, _, bottom = box(ET.Element("node", {"bounds": bounds}))
            return f"{max(left - 2 * (bottom - top), 0)},{top},{left},{bottom}"
    return ""


def recording_dot(root):
    return dot_of_rows(rows(root))


def clip_total(root):
    """Seconds of the paused clip, the second half of its `0:41 / 0:50` clock; empty while it records."""
    for node in root.iter("node"):
        if match := PAUSED_CLOCK.fullmatch(node.get("text", "")):
            return str(int(match["minutes"]) * 60 + int(match["seconds"]))
    return ""


def is_control(node):
    return node.get("clickable") == "true" or node.get("content-desc") == DETAILS


def inner_controls(node):
    for child in node:
        if is_control(child):
            yield child
        else:
            yield from inner_controls(child)


def first_name(node):
    for child in node:
        if is_control(child):
            continue
        if len(text := child.get("text", "").strip()) > 1:
            return text
        if name := first_name(child):
            return name
    return None


def toggle_of(card):
    controls = list(inner_controls(card))
    if not controls:
        return None
    lowest = max(controls, key=lambda control: box(control)[3])
    left, _, right, _ = box(card)
    x1, y1, x2, _ = box(lowest)
    alone = all(sum(box(control)[1::2]) <= 2 * y1 for control in controls if control is not lowest)
    centered = abs((x1 + x2) - (left + right)) <= CENTER_SHARE * (right - left)
    narrow = x2 - x1 < NARROW_SHARE * (right - left)
    return lowest if alone and centered and narrow else None


def toggles(root):
    found = []
    for card in root.iter("node"):
        if card.get("clickable") != "true" or card.get("enabled") == "false":
            continue
        if (toggle := toggle_of(card)) is None:
            continue
        if name := first_name(card):
            found.append(f"{name}|{toggle.get('bounds')}")
        if stage_bar(list(card.iter("node"))):
            found.append(f"{OPEN_CARD}|{toggle.get('bounds')}")
    return found


def stage_bar(nodes):
    for full in (node for node in nodes if node.get("content-desc") == FULL_SCREEN):
        _, top, _, bottom = box(full)
        for close in (node for node in nodes if node.get("content-desc") == CLOSE):
            _, close_top, _, close_bottom = box(close)
            if abs((close_top + close_bottom) - (top + bottom)) <= bottom - top:
                return full, close
    return None


def open_tile(root):
    """`x1 y1 x2 y2` of the open media tile: the square above its stage bar, as wide as the card grid. The tile itself
    has no node; the bar's Full screen and Close buttons share its row and Close sits at its right end, and the grid is
    centered on the screen."""
    nodes = list(root.iter("node"))
    width = box(nodes[0])[2] if nodes else 0
    if (bar := stage_bar(nodes)) is None:
        return ""
    full, close = bar
    _, close_top, right, _ = box(close)
    side = right - (width - right)
    top = min(box(full)[1], close_top)
    return f"{width - right} {top - side} {right} {top}"


def tile_center(root, description):
    for parent, node in ((parent, node) for parent in root.iter("node") for node in parent):
        if node.get("content-desc") != description or "true" not in (node.get("clickable"), parent.get("clickable")):
            continue
        left, top, right, bottom = box(node)
        width, height = right - left, bottom - top
        if width > 0 and abs(width - height) <= SQUARE_SHARE * max(width, height):
            return f"{(left + right) // 2} {(top + bottom) // 2}"
    return ""


def settled(device):
    """Two dumps in a row with the same rows, a ticking clock left out. A slow dump is the normal case on a phone
    (seconds, with retries): the second dump is always taken, a third only while SETTLE_SECONDS have not passed."""
    started = time.monotonic()
    last = ET.fromstring(dump(device))
    for attempt in range(SETTLE_ATTEMPTS):
        if attempt and time.monotonic() - started >= SETTLE_SECONDS:
            break
        time.sleep(SETTLE_PAUSE_SECONDS)
        current = ET.fromstring(dump(device))
        if steady_rows(current) == steady_rows(last):
            return current
        last = current
    return last


def main():
    if "--dot-of-rows" in sys.argv[1:]:
        print(dot_of_rows(line for line in sys.stdin.read().splitlines() if line))
        return
    import uiautomator2

    if "--clipboard" in sys.argv[1:]:
        print(uiautomator2.connect(os.environ["ANDROID_SERIAL"]).clipboard or "")
        return
    root = settled(uiautomator2.connect(os.environ["ANDROID_SERIAL"]))
    if "--clip-total" in sys.argv[1:]:
        print(clip_total(root))
    elif "--open-tile" in sys.argv[1:]:
        print(open_tile(root))
    elif "--tile" in sys.argv[1:]:
        print(tile_center(root, sys.argv[sys.argv.index("--tile") + 1]))
        print("\n".join(rows(root)))
    else:
        print("\n".join(toggles(root) if "--toggles" in sys.argv[1:] else rows(root)))


if __name__ == "__main__":
    main()
