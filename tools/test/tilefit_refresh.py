"""The nightly refresh of the TileTextFit goldens: python3 -I dev/tools/tilefit_refresh.py WORKTREE ROOT

Runs FRESENCE_RECORD_TILEFIT=1 FRESENCE_OFFLOAD_OFF=1 tools/build/gradle :screens:jvmTest --tests '*TileTextFit*' in WORKTREE, where a golden whose key
moved but whose facts did not is rewritten with the new key. A changed golden whose facts differ, or a new one, is a moved value: exit 1,
the names on stdout, nothing committed. Only keys moved: the files are copied into ROOT and committed there, by path, in one chore commit.
Exit 0 with nothing to commit, 2 when the gradle run failed or ROOT holds edits of the goldens.
"""
import gzip
import os
from pathlib import Path
import subprocess
import sys

GOLDENS = "client/ui/screens/src/jvmTest/golden/tilefit"
GRADLE = ["tools/build/gradle", "--no-reuse", ":screens:jvmTest", "--tests", "*TileTextFit*"]
MESSAGE = "chore(ui): restamp the TileTextFit golden keys\n\nThe keyed sources moved, the measured facts did not.\n"
KEYS_ONLY, MOVED, SAME = "keys", "moved", "same"


def facts(data):
    return gzip.decompress(data).decode().split("\n", 1)[1]


def classify(old, new):
    """old and new are gzip bytes of a golden, old None for a file HEAD does not have."""
    if old is None:
        return MOVED
    if gzip.decompress(old) == gzip.decompress(new):
        return SAME
    return KEYS_ONLY if facts(old) == facts(new) else MOVED


def git(root, *args, check=True):
    return subprocess.run(["git", "-C", str(root), *args], capture_output=True, check=check).stdout


def changed(wt):
    lines = git(wt, "status", "--porcelain", "-z", "--untracked-files=all", "--", GOLDENS).decode().split("\0")
    return sorted(line[3:] for line in lines if line)


def decide(wt):
    """(keys-only paths, moved paths) of the goldens the run changed in WT against its HEAD."""
    keys, moved = [], []
    for path in changed(wt):
        shown = subprocess.run(["git", "-C", str(wt), "show", f"HEAD:{path}"], capture_output=True)
        old = shown.stdout if shown.returncode == 0 else None
        verdict = classify(old, (Path(wt) / path).read_bytes())
        if verdict == KEYS_ONLY:
            keys.append(path)
        elif verdict == MOVED:
            moved.append(path)
    return keys, moved


def commit(wt, root, paths):
    dirty = git(root, "status", "--porcelain", "--", *paths).strip()
    if dirty:
        print(f"tilefit_refresh_root_dirty paths={len(paths)}", file=sys.stderr)
        return 2
    for path in paths:
        (Path(root) / path).write_bytes((Path(wt) / path).read_bytes())
    git(root, "add", "--", *paths)
    env = {**os.environ, "COMMIT_PATHS": " ".join(paths)}
    done = subprocess.run(["git", "-C", str(root), "commit", "-m", MESSAGE, "--", *paths], env=env)
    return 0 if done.returncode == 0 else 2


def main(wt, root):
    env = {**os.environ, "FRESENCE_RECORD_TILEFIT": "1", "FRESENCE_OFFLOAD_OFF": "1"}
    if subprocess.run(GRADLE, cwd=wt, env=env).returncode:
        print("tilefit_refresh_gradle_failed", file=sys.stderr)
        return 2
    keys, moved = decide(wt)
    if moved:
        print("tilefit_value_moved " + " ".join(moved))
        return 1
    if not keys:
        print("tilefit_keys_current")
        return 0
    print(f"tilefit_keys_restamped files={len(keys)}")
    return commit(wt, root, keys)


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:3]))
