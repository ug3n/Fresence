#!/usr/bin/env python3
"""PreToolUse(Edit|Write|MultiEdit) hook from .claude/settings.json: the first edit of a file that two or more fix commits
touched in the last 14 days gets a warning as context, before the patch is written. It counts like approach_gate.py (by path,
then by blame of the whole file when the path count is below 2) and never blocks. State per session: one line per checked file
and HEAD under $XDG_RUNTIME_DIR, so a file is warned once and re-checked only after HEAD moves."""
import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import approach_gate as gate

WARN_AT = gate.THRESHOLD


def whole_file(file):
    head = subprocess.run(["git", "show", f"HEAD:{file}"], capture_output=True, text=True)
    return [(1, head.stdout.count("\n"))] if not head.returncode and head.stdout else []


def span(lines):
    return [(min(lines), max(lines))]


def hot_fixes(file):
    by_path = gate.fixes_by_path({file}, gate.GATE_ROOTS)
    if len(by_path) >= WARN_AT:
        return gate.merge_fixes(by_path, {})
    return gate.merge_fixes(by_path, gate.fixes_by_lines({file}, whole_file, copies=(), runs_of=span))


def state_file(session):
    base = Path(os.environ.get("XDG_RUNTIME_DIR") or tempfile.gettempdir())
    return base / f"hot-code-warn-{session}"


def warning(file, fixes):
    lines = [f"hot code: {file} was touched by {len(fixes)} fix commits in the last {gate.WINDOW_DAYS} days:"]
    lines += [f"  {sha[:9]} {subject}" for sha, _, subject, _ in fixes]
    lines.append(
        "Do the approach review before writing a patch: which state is the source of truth, which platform primitive covers it, "
        "the cause shown by frames or a log. The third fix on this code is stopped at commit until the author answers a pick."
    )
    return "\n".join(lines)


def main():
    event = json.load(sys.stdin)
    target = (event.get("tool_input") or {}).get("file_path")
    if not target or not Path(target).parent.is_dir():
        return 0
    toplevel = subprocess.run(["git", "-C", str(Path(target).parent), "rev-parse", "--show-toplevel"], capture_output=True, text=True)
    if toplevel.returncode:
        return 0
    root = toplevel.stdout.strip()
    file = os.path.relpath(os.path.realpath(target), os.path.realpath(root))
    if not gate.code_files({file}, gate.GATE_ROOTS):
        return 0
    os.chdir(root)
    head = gate.git("rev-parse", "HEAD").strip()
    state = state_file(event.get("session_id") or "none")
    seen = state.read_text().splitlines() if state.exists() else []
    if any(line.split("\t")[0] == file and (line.endswith("\twarned") or line.split("\t")[1] == head) for line in seen if line.count("\t") == 2):
        return 0
    fixes = hot_fixes(file)
    hot = len(fixes) >= WARN_AT
    with state.open("a") as out:
        out.write(f"{file}\t{head}\t{'warned' if hot else 'clear'}\n")
    if hot:
        print(json.dumps({"hookSpecificOutput": {"hookEventName": "PreToolUse", "additionalContext": warning(file, fixes)}}))
    return 0


if __name__ == "__main__":
    sys.exit(main())
