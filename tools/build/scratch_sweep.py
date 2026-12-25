"""Removes the scratch the harness left in /tmp, which is RAM here: python3 -I tools/build/scratch_sweep.py [--dry-run] [--hours N].

Only top-level entries of this user named fresence-scratch-*, with nothing inside modified for N hours and no process holding
them (open file, working directory, mapping, argument or environment). tools/test/verify (fresence-scratch-verify.*) and the pytest runs
of the harness (fresence-scratch-test.*, tools/conftest.py) name their scratch so and remove it themselves; what is left here
is from a run that was killed.
"""
import argparse
import os
import shutil
import sys
import time
from pathlib import Path

PREFIX = "fresence-scratch-"
STALE_HOURS = 6


def tree(path):
    yield path
    if path.is_dir() and not path.is_symlink():
        for folder, dirs, files in os.walk(path):
            for name in dirs + files:
                yield Path(folder) / name


def newest_and_size(path):
    newest, size = 0, 0
    for item in tree(path):
        try:
            status = item.lstat()
        except OSError:
            continue
        newest = max(newest, status.st_mtime)
        size += status.st_blocks * 512
    return newest, size


def process_references(proc):
    """Every path a process of this user holds, and its command line and environment as text."""
    held, texts = [], []
    for entry in Path(proc).iterdir():
        if not entry.name.isdigit() or entry.name == str(os.getpid()):
            continue
        links = [entry / "cwd", entry / "root", entry / "exe"]
        for folder in ("fd", "map_files"):
            try:
                links += list((entry / folder).iterdir())
            except OSError:
                pass
        for link in links:
            try:
                held.append(os.readlink(link))
            except OSError:
                pass
        for name in ("cmdline", "environ"):
            try:
                texts.append((entry / name).read_bytes().decode(errors="replace"))
            except OSError:
                pass
    return "\0".join(held), "\0".join(texts)


def in_use(path, references):
    return any(str(path) in text for text in references)


def stale(root, now, hours, proc="/proc"):
    old = []
    for path in sorted(Path(root).glob(PREFIX + "*")):
        try:
            if path.lstat().st_uid != os.getuid():
                continue
        except OSError:
            continue
        newest, size = newest_and_size(path)
        if now - newest >= hours * 3600:
            old.append((path, size, now - newest))
    if not old:
        return []
    references = process_references(proc)
    return [entry for entry in old if not in_use(entry[0], references)]


def remove(path):
    if path.is_dir() and not path.is_symlink():
        shutil.rmtree(path, ignore_errors=True)
    else:
        path.unlink(missing_ok=True)


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--hours", type=float, default=STALE_HOURS)
    args = parser.parse_args(argv)
    entries = stale(os.environ.get("FRESENCE_SCRATCH_ROOT") or "/tmp", time.time(), args.hours)
    for path, size, age in entries:
        if not args.dry_run:
            remove(path)
        print(f"scratch-sweep: {'would remove' if args.dry_run else 'removed'} {path} ({size // 1024 // 1024} MB, idle {age / 3600:.0f} h)")
    if args.dry_run and not entries:
        print("scratch-sweep: nothing stale")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
