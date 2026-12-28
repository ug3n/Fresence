#!/usr/bin/env python3
"""python3 -I tree_gc.py --root <checkout> [--dry-run]   reclaims what finished work leaves on disk; the landing queue runs it on every train.

A lane worktree under .claude/worktrees or unsynced/wt that no process names and that git has not touched for IDLE_SECONDS loses
its Gradle outputs; if it is also clean and every commit of its head is on master (as is or as the same patch) it is removed, its
ignored files with it. Test temp entries older than IDLE_SECONDS go too. Each file left behind costs btrfs metadata.
"""
import argparse
import os
import shutil
import subprocess
import time
from pathlib import Path

IDLE_SECONDS = 24 * 3600
LANE_DIRS = (".claude/worktrees", "unsynced/wt")
GRADLE_CACHES = {".gradle", ".kotlin"}


def git(cwd, *args):
    return subprocess.run(["git", "--no-optional-locks", "-C", str(cwd), *args], capture_output=True, text=True, stdin=subprocess.DEVNULL)


def shared(main, tree):
    """The trees of the landing queue and the verify pool stay warm."""
    return tree.parent == main / "unsynced" / "wt" and (tree.name in ("master", "train") or tree.name.startswith("verify-pool-"))


def worktrees(main):
    """[(path, locked)] of every worktree git knows."""
    found = []
    for block in git(main, "worktree", "list", "--porcelain").stdout.split("\n\n"):
        lines = block.splitlines()
        if lines and lines[0].startswith("worktree "):
            found.append((Path(lines[0].split(" ", 1)[1]), any(line.split(" ", 1)[0] == "locked" for line in lines)))
    return found


def process_paths():
    """The working directory and command line of every process, one string each."""
    seen = []
    for proc in Path("/proc").iterdir():
        if not proc.name.isdigit() or int(proc.name) == os.getpid():
            continue
        try:
            seen.append(os.readlink(proc / "cwd") + "/")
            seen.append((proc / "cmdline").read_bytes().replace(b"\0", b"/ ").decode(errors="replace") + "/")
        except OSError:
            continue
    return seen


def touched(tree):
    pointer = (tree / ".git").read_text().removeprefix("gitdir:").strip()
    admin = Path(pointer)
    marks = [tree, tree / "unsynced", tree / "unsynced" / "gradle.log", admin / "HEAD", admin / "index", admin / "logs" / "HEAD"]
    return max(mark.stat().st_mtime for mark in marks if mark.exists())


def landed(main, tree):
    done = git(main, "cherry", "master", git(tree, "rev-parse", "HEAD").stdout.strip())
    return done.returncode == 0 and not any(line.startswith("+") for line in done.stdout.splitlines())


def clean(tree):
    done = git(tree, "status", "--porcelain")
    return done.returncode == 0 and not done.stdout.strip()


def outputs(tree):
    for parent, names, files in os.walk(tree / "client"):
        module = "build.gradle.kts" in files or "settings.gradle.kts" in files
        gone = [name for name in names if name in GRADLE_CACHES or (name == "build" and module)]
        yield from (Path(parent) / name for name in gone)
        names[:] = [name for name in names if name not in gone and name not in ("src", "unsynced", ".git")]


def reclaim_trees(main, now, busy, dry_run=False):
    """[(action, path)] of the lane worktrees, the deepest first so a nested one is judged before the tree around it."""
    listed = worktrees(main)
    roots = [main / lane for lane in LANE_DIRS]
    done = []
    for tree, locked in sorted(listed, key=lambda entry: -len(entry[0].parts)):
        if locked or shared(main, tree) or not any(root in tree.parents for root in roots) or not (tree / ".git").is_file():
            continue
        if any(f"{tree}/" in text for text in busy) or now - touched(tree) < IDLE_SECONDS:
            continue
        nested = any(tree in other.parents and other.exists() for other, _ in listed)
        if not nested and landed(main, tree) and clean(tree):
            done.append(("remove", tree))
            if not dry_run:
                git(main, "worktree", "remove", str(tree))
            continue
        for path in list(outputs(tree)):
            done.append(("strip", path))
            if not dry_run:
                shutil.rmtree(path, ignore_errors=True)
    if not dry_run:
        git(main, "worktree", "prune")
    return done


def reclaim_temp(temp, now, dry_run=False):
    done = []
    if not temp.is_dir():
        return done
    with os.scandir(temp) as entries:
        for entry in entries:
            try:
                if now - entry.stat(follow_symlinks=False).st_mtime < IDLE_SECONDS:
                    continue
                done.append(("temp", Path(entry.path)))
                if dry_run:
                    continue
                if entry.is_dir(follow_symlinks=False):
                    shutil.rmtree(entry.path, ignore_errors=True)
                else:
                    os.unlink(entry.path)
            except OSError:
                continue
    return done


def reclaim(main, dry_run=False, temp=None, now=None):
    now = time.time() if now is None else now
    temp = temp or Path(os.environ.get("FRESENCE_TEMP_DIR", "/var/tmp/fg"))
    return reclaim_trees(Path(main), now, process_paths(), dry_run) + reclaim_temp(temp, now, dry_run)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", required=True, help="the main checkout")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()
    done = reclaim(Path(args.root).resolve(), args.dry_run)
    for action, path in done:
        if action != "temp":
            print(action, path)
    counts = {action: sum(1 for a, _ in done if a == action) for action in ("remove", "strip", "temp")}
    print(("would " if args.dry_run else "") + ", ".join(f"{action} {n}" for action, n in counts.items()))


if __name__ == "__main__":
    main()
