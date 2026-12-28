#!/usr/bin/env python3
import os
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import tree_gc  # noqa: E402


def git(cwd, *args):
    subprocess.run(["git", "-C", str(cwd), "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false",
                    "-c", "core.hooksPath=/dev/null", *args], check=True, capture_output=True)


class FinishedWorkLeavesNoTreesOrTempTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.main = Path(tmp.name).resolve() / "main"
        self.temp = Path(tmp.name).resolve() / "temp"
        self.temp.mkdir()
        self.main.mkdir()
        git(self.main, "init", "-q", "-b", "master")
        (self.main / ".gitignore").write_text("build/\nunsynced/\n.claude/\n")
        (self.main / "client").mkdir()
        (self.main / "client" / "build.gradle.kts").write_text("")
        git(self.main, "add", "-A")
        git(self.main, "commit", "-qm", "base")
        self.later = time.time() + 2 * tree_gc.IDLE_SECONDS

    def lane(self, name, commit=False):
        tree = self.main / ".claude" / "worktrees" / name
        git(self.main, "worktree", "add", "-q", "-b", name, str(tree))
        if commit:
            (tree / name).write_text(name)
            git(tree, "add", "-A")
            git(tree, "commit", "-qm", name)
        (tree / "client" / "build").mkdir()
        (tree / "client" / "build" / "out").write_text("x")
        return tree

    def reclaim(self, now=None):
        tree_gc.reclaim(self.main, temp=self.temp, now=now or self.later)

    def test_a_landed_clean_lane_is_removed(self):
        tree = self.lane("done")
        self.reclaim()
        self.assertFalse(tree.exists())

    def test_a_lane_landed_as_the_same_patch_is_removed(self):
        tree = self.lane("picked", commit=True)
        (self.main / "other").write_text("o")
        git(self.main, "add", "-A")
        git(self.main, "commit", "-qm", "other")
        git(self.main, "cherry-pick", "picked")
        self.reclaim()
        self.assertFalse(tree.exists())

    def test_unfinished_work_stays_and_loses_only_its_outputs(self):
        ahead = self.lane("ahead", commit=True)
        dirty = self.lane("dirty")
        (dirty / "note").write_text("n")
        self.reclaim()
        self.assertTrue((ahead / "ahead").exists())
        self.assertTrue((dirty / "note").exists())
        self.assertFalse((ahead / "client" / "build").exists())
        self.assertFalse((dirty / "client" / "build").exists())

    def test_a_fresh_lane_is_left_alone(self):
        tree = self.lane("fresh")
        self.reclaim(now=time.time())
        self.assertTrue((tree / "client" / "build" / "out").exists())

    def test_a_lane_a_process_works_in_is_left_alone(self):
        tree = self.lane("busy")
        sleeper = subprocess.Popen(["sleep", "30"], cwd=tree)
        self.addCleanup(sleeper.wait)
        self.addCleanup(sleeper.kill)
        self.reclaim()
        self.assertTrue((tree / "client" / "build" / "out").exists())

    def test_old_temp_entries_go_and_new_ones_stay(self):
        old, new = self.temp / "fresence-client1", self.temp / "fresence-client2"
        old.mkdir()
        new.mkdir()
        os.utime(old, (0, 0))
        self.reclaim(now=time.time())
        self.assertFalse(old.exists())
        self.assertTrue(new.exists())


if __name__ == "__main__":
    unittest.main()
