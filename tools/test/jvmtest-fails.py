#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.11"
# ///
"""Failures from the jvmTest XML reports of a module.

uv run dev/tools/jvmtest-fails.py [--full] [MODULE]: MODULE is a gradle name and defaults to screens. Without --full prints the TileTextFitTest
problems grouped by type/form, size and message with counts per axis (fontScale/card width), and other failures
by their first lines. With --full prints every failure message as is.
"""
import collections
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
AXIS = re.compile(r"\((\w+), Axes\(fontScale=([\d.]+), cardWidth=([\d.]+)")
PROBLEM = re.compile(r"\s*(\S+) (\S+) (\S+) .*?\": (.*)")
LINE_WIDTH = 260


def report_dir(module: str) -> Path:
    local = ROOT / "unsynced/app/build" / module / "test-results/jvmTest"
    pulled = (ROOT / "unsynced/offload-out").glob(f"*/{module}/test-results/jvmTest")
    return max([local, *pulled], key=lambda d: max((x.stat().st_mtime for x in d.glob("*.xml")), default=0))


def failures(module: str):
    for report in sorted(report_dir(module).glob("*.xml")):
        for case in ET.parse(report).getroot().iter("testcase"):
            for failure in case.findall("failure"):
                yield case.get("name"), (failure.get("message") or "").split("\n")


def full(module: str):
    for name, lines in failures(module):
        print("==", name, lines[0][:LINE_WIDTH])
        for line in lines[1:]:
            print("  ", line[:LINE_WIDTH])


def summary(module: str):
    counts = collections.Counter()
    for name, lines in failures(module):
        axis = AXIS.search(lines[0])
        if not axis:
            print("OTHER", name, lines[0][:LINE_WIDTH])
            for line in lines[1:8]:
                print("  ", line[:LINE_WIDTH])
            continue
        where = f"{axis.group(1)}/{axis.group(2)}/{axis.group(3)}"
        for line in lines[1:]:
            problem = PROBLEM.match(line)
            if not problem:
                continue
            parts = problem.group(1).split("/")
            tile = f"{parts[0]}/{parts[-1]}"
            message = re.sub(r'"[^"]*"', '"…"', problem.group(4))
            message = re.sub(r"[\d.]+(sp|dp)", r"N\1", message)
            counts[(tile, problem.group(2), message, where)] += 1
    grouped = collections.defaultdict(list)
    for (tile, size, message, where), count in counts.items():
        grouped[(tile, size, message)].append(f"{where}:{count}")
    for key in sorted(grouped):
        print(*key, "|", " ".join(sorted(grouped[key])))


def main():
    args = [a for a in sys.argv[1:] if a != "--full"]
    module = args[0] if args else "screens"
    (full if "--full" in sys.argv else summary)(module)


if __name__ == "__main__":
    main()
