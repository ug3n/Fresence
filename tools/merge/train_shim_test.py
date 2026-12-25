import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

SHIM = Path(__file__).resolve().parents[2] / "dev" / "tools" / "train.py"
ECHO = "import sys\nimport beside\nprint(beside.NAME, sys.flags.isolated, *sys.argv[1:])\n"


class TrainShim(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.tmp = Path(holder.name).resolve()
        self.repo = self.tmp / "repo"
        self.write(self.repo / "tools/merge/train.py", "import sys\nfrom pathlib import Path\n"
                   "sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'test'))\n" + ECHO)
        self.write(self.repo / "tools/test/beside.py", "NAME = 'new'\n")

    def write(self, path, text):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)

    def run_shim(self, shim, *args):
        done = subprocess.run([sys.executable, "-I", str(shim), *args], capture_output=True, text=True, check=False, cwd=self.tmp)
        self.assertEqual(done.returncode, 0, done.stderr)
        return done.stdout.split()

    def git(self, *args):
        done = subprocess.run(["git", "-C", str(self.repo), *args], capture_output=True, text=True, check=True)
        return done.stdout.strip()

    def test_in_a_checkout_execs_the_moved_train(self):
        shim = self.repo / "dev/tools/train.py"
        shim.parent.mkdir(parents=True)
        shutil.copy(SHIM, shim)
        self.assertEqual(self.run_shim(shim, "enqueue", "--root", str(self.repo)), ["new", "1", "enqueue", "--root", str(self.repo)])

    def test_extracted_by_an_old_verify_runs_the_train_of_the_commit_in_its_name(self):
        config = self.tmp / "gitconfig"
        config.write_text("[user]\n\tname = shim test\n\temail = shim-test@example.invalid\n")
        with mock.patch.dict(os.environ, {"GIT_CONFIG_GLOBAL": str(config), "GIT_CONFIG_NOSYSTEM": "1"}):
            self.git("init", "-q", "-b", "master")
            self.git("add", "tools")
            self.git("commit", "-q", "-m", "moved")
            sha = self.git("rev-parse", "HEAD")
            self.write(self.repo / "tools/test/beside.py", "NAME = 'uncommitted'\n")
            queue = self.tmp / "queue"
            shim = queue / f"tools-{sha}" / "train.py"
            shim.parent.mkdir(parents=True)
            shutil.copy(SHIM, shim)
            for _ in range(2):
                self.assertEqual(self.run_shim(shim, "submitted", "--root", str(self.repo)),
                                 ["new", "1", "submitted", "--root", str(self.repo)])
        self.assertEqual(sorted(p.name for p in queue.iterdir()), [f"tools-{sha}", f"tools-{sha}.tree"])


if __name__ == "__main__":
    unittest.main()
