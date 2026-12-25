"""The old path of tools/merge/train.py, a real file because branches from before the move run it.

In a checkout it execs tools/merge/train.py. An old dev/verify instead extracts master's dev/tools/*.py into <queue>/tools-<sha>/
and starts train.py there, detached and with its output dropped: the shim then extracts the tools/ of that commit into
<queue>/tools-<sha>.tree, the directory the current dev/verify uses, and execs its merge/train.py.
"""
import io
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
from pathlib import Path


def extracted_tree(here, sha, root):
    tree = here.parent / f"{here.name}.tree"
    if not tree.is_dir():
        archive = subprocess.run(["git", "-C", root, "archive", sha, "--", ":(glob)tools/**/*.py"], check=True, capture_output=True).stdout
        partial = Path(tempfile.mkdtemp(prefix=f"{tree.name}.", dir=here.parent))
        with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
            tar.extractall(partial, filter="data")
        try:
            (partial / "tools").rename(tree)
        except OSError:
            if not tree.is_dir():
                raise
        shutil.rmtree(partial, ignore_errors=True)
    return tree


def target(argv):
    here = Path(__file__).resolve().parent
    extracted = re.fullmatch(r"tools-([0-9a-f]{40,64})", here.name)
    if not extracted:
        return here.parents[1] / "tools" / "merge" / "train.py"
    root = argv[argv.index("--root") + 1] if "--root" in argv[:-1] else os.getcwd()
    return extracted_tree(here, extracted[1], root) / "merge" / "train.py"


if __name__ == "__main__":
    isolated = ["-I"] if sys.flags.isolated else []
    os.execv(sys.executable, [sys.executable, *isolated, str(target(sys.argv[1:])), *sys.argv[1:]])
