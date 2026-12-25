# /// script
# requires-python = ">=3.11"
# ///
import gzip
import io
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
import tilefit_refresh as refresh  # noqa: E402

BODY = "T\tbattery\t0,0,10,10\t0,0,10,10\ta\nX\t-\t42\t0,0,5,5\t0,0,5,5\t12.0\t0\t0\t-\n"
MOVED_BODY = BODY.replace("12.0", "13.0")
FILE = f"{refresh.GOLDENS}/TileTextFitBatteryen.tsv.gz"
OTHER = f"{refresh.GOLDENS}/TileTextFitClocken.tsv.gz"


def golden(key, body):
    return gzip.compress(f"key\t{key}\n{body}".encode(), mtime=0)


def sh(root, *args):
    return subprocess.run(args, cwd=root, capture_output=True, text=True, check=True).stdout.strip()


def git_repo(root):
    root.mkdir(parents=True)
    sh(root, "git", "init", "-q", "-b", "master")
    for key, value in (("user.name", "t"), ("user.email", "t@t"), ("commit.gpgsign", "false"), ("core.hooksPath", "/dev/null")):
        sh(root, "git", "config", key, value)
    return root


class ClassifyTest(unittest.TestCase):
    def test_a_moved_key_over_the_same_facts_is_keys_only(self):
        self.assertEqual(refresh.KEYS_ONLY, refresh.classify(golden("a", BODY), golden("b", BODY)))

    def test_a_moved_fact_is_a_moved_value_even_when_the_key_moved_too(self):
        self.assertEqual(refresh.MOVED, refresh.classify(golden("a", BODY), golden("b", MOVED_BODY)))
        self.assertEqual(refresh.MOVED, refresh.classify(golden("a", BODY), golden("a", MOVED_BODY)))

    def test_a_golden_head_does_not_have_is_a_moved_value(self):
        self.assertEqual(refresh.MOVED, refresh.classify(None, golden("b", BODY)))

    def test_the_same_content_in_other_gzip_bytes_is_unchanged(self):
        self.assertEqual(refresh.SAME, refresh.classify(golden("a", BODY), gzip.compress(gzip.decompress(golden("a", BODY)), mtime=5)))


class RefreshTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = git_repo(Path(tmp.name) / "root")
        for path in (FILE, OTHER):
            (self.root / path).parent.mkdir(parents=True, exist_ok=True)
            (self.root / path).write_bytes(golden("old", BODY))
        sh(self.root, "git", "add", "-A")
        sh(self.root, "git", "commit", "-q", "-m", "seed")
        self.wt = Path(tmp.name) / "wt"
        sh(self.root, "git", "worktree", "add", "-q", "--detach", str(self.wt))

    def run_refresh(self, written, gradle_exit=0):
        for path, data in written.items():
            (self.wt / path).write_bytes(data)
        with mock.patch.object(refresh, "GRADLE", ["sh", "-c", f"exit {gradle_exit}"]), redirect_stdout(io.StringIO()) as out:
            return refresh.main(str(self.wt), str(self.root)), out.getvalue()

    def commits(self):
        return int(sh(self.root, "git", "rev-list", "--count", "HEAD"))

    def test_keys_only_changes_are_committed_as_one_chore_commit_of_those_files(self):
        code, out = self.run_refresh({FILE: golden("new", BODY), OTHER: golden("new", BODY)})
        self.assertEqual(0, code, out)
        self.assertEqual(2, self.commits())
        self.assertEqual("chore(ui): restamp the TileTextFit golden keys", sh(self.root, "git", "log", "-1", "--format=%s"))
        self.assertEqual({FILE, OTHER}, set(sh(self.root, "git", "show", "--name-only", "--format=", "HEAD").split()))
        self.assertEqual("", sh(self.root, "git", "status", "--porcelain"))

    def test_a_moved_value_is_red_and_commits_nothing_even_beside_a_keys_only_file(self):
        code, out = self.run_refresh({FILE: golden("new", MOVED_BODY), OTHER: golden("new", BODY)})
        self.assertEqual(1, code)
        self.assertIn(f"tilefit_value_moved {FILE}", out)
        self.assertNotIn(OTHER, out)
        self.assertEqual(1, self.commits())
        self.assertEqual(golden("old", BODY), (self.root / OTHER).read_bytes())

    def test_a_new_golden_is_red_and_commits_nothing(self):
        added = f"{refresh.GOLDENS}/TileTextFitNewen.tsv.gz"
        code, out = self.run_refresh({added: golden("new", BODY)})
        self.assertEqual(1, code)
        self.assertIn(added, out)
        self.assertEqual(1, self.commits())

    def test_nothing_changed_commits_nothing(self):
        code, out = self.run_refresh({})
        self.assertEqual((0, "tilefit_keys_current\n"), (code, out))
        self.assertEqual(1, self.commits())

    def test_a_failed_gradle_run_is_not_a_verdict_and_commits_nothing(self):
        code, _ = self.run_refresh({FILE: golden("new", BODY)}, gradle_exit=1)
        self.assertEqual(2, code)
        self.assertEqual(1, self.commits())

    def test_edits_of_the_goldens_in_the_root_are_left_alone(self):
        (self.root / FILE).write_bytes(golden("mine", BODY))
        code, _ = self.run_refresh({FILE: golden("new", BODY)})
        self.assertEqual(2, code)
        self.assertEqual(1, self.commits())
        self.assertEqual(golden("mine", BODY), (self.root / FILE).read_bytes())


if __name__ == "__main__":
    unittest.main()
