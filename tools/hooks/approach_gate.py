#!/usr/bin/env python3
"""Called by tools/hooks/commit-msg for a fix commit: python3 -I approach_gate.py MSG_FILE.

Stops a fix that is the third in 14 days on the same code under client/. Earlier fixes are the union of two counts: by path (two
staged files shared with an earlier fix, one when only one is staged) and by lines (git blame -C -C -w of the pre-image lines
of each staged hunk, a pure addition takes the 3 lines around it; a blamed commit that is not a fix but touches over 10 files,
a format or a split, is blamed again at its parent, up to 3 hops). Lines follow code through a file split that paths lose.
`Approach-Ok: review:unsynced/docs/approach/<name>.md` releases a technical approach: a review file under 14 days old, in this
tree or the main checkout, with a `Paths:` line of prefixes covering every staged code file, `Verdict: ok` and at least one
`Precedent:` line naming the product, library or RFC the approach follows. `Approach-Ok: pick:<id>` releases it too, naming a pick answer with outcome `chosen` from the last 14 days: pick writes
`chosen` only for an answer sent from its page, `pick.py --save` and the bugpick clip write `notes`. The pick spec
(unsynced/pick/<id>/spec.json of the tree the answer was saved in, else ~/.local/state/pick/<id>.json, which pick prunes
within an hour) must carry "paths": [prefixes]; a release counts only when every staged code file starts with
one of them. The spec also carries "evidence": [files] (paths from the repo root) of the log, frames or failing test output that show the root
cause; every one must exist, else the answer releases nothing. A release counts from the answer on: fixes after it are counted again, so the next stop needs a new answer, unless
they carry the same Approach-Ok: the approved approach's own fixes do not count against it."""
import datetime
import functools
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path

WINDOW_DAYS = 14
THRESHOLD = 2
SHARED_FILES = 2
MAX_HOPS = 3
BIG_COMMIT_FILES = 10
GATE_ROOTS = ("client/",)
FIX = re.compile(r"^fix(\([^)]*\))?!?:")
NOISE = re.compile(r"Test\.kt$|/src/[A-Za-z]*([Tt]est|[Ss]napshot|[Aa]udit)[A-Za-z]*/|\.(md|xml|json|png|webp|manifest|txt)$|/composeResources/")
PICK_ID = re.compile(r"^[0-9]{8}T[0-9]{6}-[0-9]+$")
APPROACH_OK = re.compile(r"^Approach-Ok: *((?:pick|review):[^\s]+)\s*$", re.MULTILINE)
REVIEW_PATH = re.compile(r"^unsynced/docs/approach/[A-Za-z0-9._-]+\.md$")
HUNK = re.compile(r"^@@ -(\d+)(?:,(\d+))? ", re.MULTILINE)
BLAME_HEADER = re.compile(r"^([0-9a-f]{40}) (\d+) \d+")


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True, check=True).stdout


def code_files(paths, roots=GATE_ROOTS):
    return {p for p in paths if p.startswith(roots) and not NOISE.search(p)}


def fixes_by_path(staged, roots=GATE_ROOTS):
    need = min(SHARED_FILES, len(staged))
    out = git("log", f"--since={WINDOW_DAYS} days ago", "--no-merges", "--format=%x01%H%x02%ct%x02%s", "--name-only", "--no-renames", "HEAD", "--", *sorted(staged))
    found = {}
    for chunk in out.split("\x01")[1:]:
        head, *files = chunk.strip("\n").split("\n")
        sha, ts, subject = head.split("\x02")
        shared = staged & code_files(files, roots)
        if FIX.match(subject) and len(shared) >= need:
            found[sha] = (sha, int(ts), subject, shared)
    return found


def pre_image_ranges(file):
    head = subprocess.run(["git", "show", f"HEAD:{file}"], capture_output=True, text=True)
    if head.returncode:
        return []
    total = head.stdout.count("\n")
    ranges = []
    for hunk in HUNK.finditer(git("diff", "--cached", "-U0", "--no-renames", "--", file)):
        start, count = int(hunk[1]), int(hunk[2] or 1)
        lo, hi = (start - 1, start + 1) if count == 0 else (start, start + count - 1)
        lo, hi = max(lo, 1), min(hi, total)
        if lo <= hi:
            ranges.append((lo, hi))
    return ranges


def blame(rev, file, lo, hi, copies=("-C", "-C")):
    done = subprocess.run(["git", "blame", *copies, "-w", "--porcelain", "-L", f"{lo},{hi}", rev, "--", file], capture_output=True, text=True)
    if done.returncode:
        return []
    info, lines, current = {}, [], None
    for line in done.stdout.split("\n"):
        header = BLAME_HEADER.match(line)
        if header:
            current = header[1]
            info.setdefault(current, {"file": file})
            lines.append((current, int(header[2])))
        elif current and line.startswith("filename "):
            info[current]["file"] = line[len("filename "):]
        elif current and line.startswith("previous "):
            info[current]["previous"] = line.split(" ", 2)[2]
        elif current and line.startswith("committer-time "):
            info[current]["time"] = int(line.split(" ", 1)[1])
        elif current and line.startswith("summary "):
            info[current]["subject"] = line.split(" ", 1)[1]
    return [(sha, orig, info[sha]) for sha, orig in lines]


@functools.cache
def touched_files(sha):
    return len(git("show", "--name-only", "--format=", "--no-renames", sha).split("\n")) - 1


def consecutive(numbers):
    runs = []
    for n in sorted(set(numbers)):
        if runs and n == runs[-1][1] + 1:
            runs[-1][1] = n
        else:
            runs.append([n, n])
    return runs


def fixes_by_lines(staged, ranges_of=pre_image_ranges, copies=("-C", "-C"), runs_of=consecutive):
    cutoff = time.time() - WINDOW_DAYS * 86400
    found = {}
    for file in sorted(staged):
        pending = [("HEAD", file, lo, hi) for lo, hi in ranges_of(file)]
        for _ in range(MAX_HOPS + 1):
            hidden = {}
            for rev, path, lo, hi in pending:
                for sha, orig, info in blame(rev, path, lo, hi, copies):
                    if info.get("time", 0) < cutoff:
                        continue
                    if FIX.match(info.get("subject", "")):
                        found.setdefault(sha, (sha, info["time"], info["subject"], set()))[3].add(file)
                    elif touched_files(sha) > BIG_COMMIT_FILES:
                        hidden.setdefault((sha, info.get("previous", info["file"])), []).append(orig)
            pending = [(f"{sha}^", path, lo, hi) for (sha, path), lines in hidden.items() for lo, hi in runs_of(lines)]
    return found


def merge_fixes(by_path, by_lines):
    found = dict(by_path)
    for sha, entry in by_lines.items():
        found[sha] = (*entry[:3], found[sha][3] | entry[3]) if sha in found else entry
    return sorted(found.values(), key=lambda e: -e[1])


def earlier_fixes(staged):
    return merge_fixes(fixes_by_path(staged), fixes_by_lines(staged))


def pick_state():
    return Path(os.environ.get("PICK_STATE_DIR") or Path.home() / ".local/state/pick")


def tree_file(pick_id, name):
    saved = pick_state() / "saved" / pick_id
    return Path(saved.read_text().strip()) / "unsynced/pick" / pick_id / name if saved.is_file() else None


def answer_time(pick_id):
    for path in filter(None, [pick_state() / f"{pick_id}.answer.json", tree_file(pick_id, "answer.json")]):
        try:
            answer = json.loads(path.read_text())
            if answer.get("outcome") != "chosen":
                continue
            return datetime.datetime.fromisoformat(answer["time"]).timestamp()
        except (OSError, ValueError, KeyError, TypeError):
            continue
    return None


def spec_list(pick_id, key):
    for path in filter(None, [tree_file(pick_id, "spec.json"), pick_state() / f"{pick_id}.json"]):
        try:
            values = json.loads(path.read_text()).get(key)
        except (OSError, ValueError, AttributeError):
            continue
        if isinstance(values, list):
            return [p for p in values if isinstance(p, str) and p]
    return []


def review_file(rel):
    top = Path(git("rev-parse", "--show-toplevel").strip())
    common = Path(git("rev-parse", "--path-format=absolute", "--git-common-dir").strip()).parent
    return next((root / rel for root in (top, common) if (root / rel).is_file()), None)


def review_release(rel, staged):
    if not REVIEW_PATH.match(rel):
        return None, f"review:{rel} is not a file unsynced/docs/approach/<name>.md"
    path = review_file(rel)
    if path is None:
        return None, f"review:{rel} does not exist in this tree or the main checkout"
    written = path.stat().st_mtime
    if time.time() - written > WINDOW_DAYS * 86400:
        return None, f"review:{rel} was written more than {WINDOW_DAYS} days ago"
    lines = path.read_text().splitlines()
    if not any(line.strip() == "Verdict: ok" for line in lines):
        return None, f"review:{rel} has no line Verdict: ok"
    if not any(line.startswith("Precedent:") and line[len("Precedent:"):].strip() for line in lines):
        return None, f"review:{rel} names no Precedent: line (the product, library or RFC the approach follows)"
    paths = [p for line in lines if line.startswith("Paths:") for p in line[len("Paths:"):].replace(",", " ").split()]
    if not paths:
        return None, f"review:{rel} has no Paths: line with the prefixes it covers"
    outside = sorted(f for f in staged if not f.startswith(tuple(paths)))
    if outside:
        return None, f"review:{rel} covers {', '.join(paths)} but staged are {', '.join(outside)}"
    return written, ""


def pick_paths(pick_id):
    return spec_list(pick_id, "paths")


def missing_evidence(pick_id):
    named = spec_list(pick_id, "evidence")
    return [p for p in named if not Path(p).is_file()] if named else None


def release(body, staged):
    ids = APPROACH_OK.findall(body)
    if not ids:
        return None, "no Approach-Ok: review:<file> or pick:<id> trailer"
    kind, pick_id = ids[-1].split(":", 1)
    if kind == "review":
        return review_release(pick_id, staged)
    if not PICK_ID.match(pick_id):
        return None, f"Approach-Ok: pick:{pick_id} is not a pick id"
    answered = answer_time(pick_id)
    if answered is None:
        return None, f"pick:{pick_id} is not a page answer with outcome chosen under ~/.local/state/pick"
    if time.time() - answered > WINDOW_DAYS * 86400:
        return None, f"pick:{pick_id} was answered more than {WINDOW_DAYS} days ago"
    paths = pick_paths(pick_id)
    if not paths:
        return None, f'pick:{pick_id} names no code it covers: add "paths": ["client/ui/card/", ...] (prefixes of the files the answer is about) to ~/.local/state/pick/{pick_id}.json'
    outside = sorted(f for f in staged if not f.startswith(tuple(paths)))
    if outside:
        return None, f"pick:{pick_id} covers {', '.join(paths)} but staged are {', '.join(outside)}"
    absent = missing_evidence(pick_id)
    if absent is None:
        return None, f'pick:{pick_id} shows no root cause: add "evidence": ["unsynced/...log", ...] (existing files of the log, frames or failing test output) to ~/.local/state/pick/{pick_id}.json'
    if absent:
        return None, f"pick:{pick_id} names evidence that does not exist: {', '.join(absent)}"
    return answered, ""


def main():
    body = "\n".join(line for line in Path(sys.argv[1]).read_text().splitlines() if not line.startswith("#"))
    if not FIX.match(body.lstrip().split("\n", 1)[0]):
        return 0
    staged = code_files(git("diff", "--cached", "--name-only", "--no-renames", "--diff-filter=d").split("\n"))
    if not staged:
        return 0
    earlier = earlier_fixes(staged)
    answered, why = release(body, staged)
    if answered is not None:
        approach = APPROACH_OK.findall(body)[-1]
        earlier = [e for e in earlier if e[1] > answered and approach not in APPROACH_OK.findall(git("log", "-1", "--format=%B", e[0]))]
    if len(earlier) < THRESHOLD:
        return 0
    shared = sorted(set().union(*(e[3] for e in earlier)))
    print(f"commit-msg: fix number {len(earlier) + 1} in {WINDOW_DAYS} days on the same code, commit stopped.", file=sys.stderr)
    print("  Files: " + ", ".join(shared), file=sys.stderr)
    print(f"  {len(earlier)} earlier fixes touched them:", file=sys.stderr)
    for sha, _, subject, _ in earlier:
        print(f"    {sha[:9]} {subject}", file=sys.stderr)
    print("  Next step: an approach review, not another patch: which state is the source of truth, which platform primitive covers it,", file=sys.stderr)
    print("  the cause shown by frames or a log, the product, library or RFC that already solves it.", file=sys.stderr)
    print("  A technical approach: a fresh reviewer writes unsynced/docs/approach/<name>.md with Paths:, Precedent: and Verdict: ok,", file=sys.stderr)
    print("  then commit again with the trailer: Approach-Ok: review:unsynced/docs/approach/<name>.md", file=sys.stderr)
    print("  A product or look choice: ask the author through the pick skill, then: Approach-Ok: pick:<id>", file=sys.stderr)
    if answered is None and any(line.startswith("Approach-Ok:") for line in body.splitlines()):
        print(f"  The trailer given is refused: {why}.", file=sys.stderr)
    elif answered is not None:
        print(f"  The pick answer given released the fixes before it; {len(earlier)} came after it.", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
