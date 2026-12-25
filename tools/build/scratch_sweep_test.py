#!/usr/bin/env python3
"""What scratch_sweep.py removes from a fake /tmp, and that the harness names its scratch so that it can."""
import contextlib
import io
import os
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

import scratch_sweep

DEV = Path(__file__).resolve().parents[1]
HOUR = 3600


def age(path, hours):
    then = time.time() - hours * HOUR
    for item in [*path.rglob("*"), path]:
        os.utime(item, (then, then), follow_symlinks=False)


class SweepTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, True)

    def entry(self, name, hours=48):
        path = self.tmp / name
        path.mkdir()
        (path / "file").write_text("x")
        age(path, hours)
        return path

    def sweep(self, *args):
        out = io.StringIO()
        with mock.patch.dict(os.environ, {"FRESENCE_SCRATCH_ROOT": str(self.tmp)}), contextlib.redirect_stdout(out):
            scratch_sweep.main(list(args))
        return out.getvalue()

    def holder(self, script, **kwargs):
        child = subprocess.Popen([sys.executable, "-c", script], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, **kwargs)
        self.addCleanup(child.stdout.close)
        self.addCleanup(child.wait)
        self.addCleanup(child.stdin.close)
        self.assertEqual(child.stdout.readline(), "ready\n")

    def test_the_leftovers_of_a_killed_run_are_removed(self):
        left = self.entry("fresence-scratch-test.gone")
        copy = self.tmp / "fresence-scratch-verify.copy"
        copy.write_text("#!/usr/bin/env bash\n")
        os.utime(copy, (0, 0))
        out = self.sweep()
        self.assertFalse(left.exists() or copy.exists())
        self.assertIn(f"removed {left}", out)

    def test_what_the_harness_did_not_name_is_never_touched(self):
        others = [self.entry(name) for name in ("tmp.AbCdEfGhIj", "tmpabcd1234", "claude-1000", "fresence-gradle", "fresence-export.x")]
        self.sweep()
        self.assertTrue(all(path.exists() for path in others))

    def test_a_run_still_writing_deep_inside_keeps_its_dir(self):
        path = self.entry("fresence-scratch-test.live")
        (path / "file").write_text("new")
        self.sweep()
        self.assertTrue(path.exists())

    def test_an_old_dir_a_process_still_holds_is_kept(self):
        opened, cwd, named = (self.entry(f"fresence-scratch-test.{name}") for name in ("open", "cwd", "env"))
        wait = "print('ready', flush=True); sys.stdin.read()"
        self.holder(f"import sys; held = open({str(opened / 'file')!r}); {wait}")
        self.holder(f"import sys; {wait}", cwd=cwd)
        self.holder(f"import sys; {wait}", env={**os.environ, "TMPDIR": str(named)})
        self.sweep()
        self.assertEqual([path.exists() for path in (opened, cwd, named)], [True, True, True])

    def test_a_dry_run_names_them_and_removes_nothing(self):
        left = self.entry("fresence-scratch-test.gone")
        self.assertIn(f"would remove {left}", self.sweep("--dry-run"))
        self.assertTrue(left.exists())


class HarnessNamesTest(unittest.TestCase):
    def test_dev_verify_makes_its_temp_files_under_the_swept_name_and_sweeps(self):
        script = (DEV / "test" / "verify").read_text()
        self.assertNotIn("$(mktemp)", script)
        self.assertIn(f"mktemp --tmpdir {scratch_sweep.PREFIX}verify.", script)
        self.assertIn('python3 -I "$ROOT/tools/build/scratch_sweep.py"', script)

    def test_a_pytest_run_leaves_nothing_of_its_tests_in_tmp(self):
        with tempfile.TemporaryDirectory() as box:
            project, tmp = Path(box, "project"), Path(box, "tmp")
            project.mkdir()
            tmp.mkdir()
            shutil.copy(DEV / "conftest.py", project)
            (project / "leak_test.py").write_text(
                "import subprocess, tempfile\ndef test_leaks():\n    tempfile.mkdtemp()\n    subprocess.run('mktemp >/dev/null; mktemp -d >/dev/null', shell=True, check=True)\n")
            run = subprocess.run([sys.executable, "-m", "pytest", "-q", "-p", "no:cacheprovider", "leak_test.py"], cwd=project,
                                 env={**os.environ, "TMPDIR": str(tmp)}, capture_output=True, text=True)
            self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
            self.assertEqual(list(tmp.iterdir()), [])


if __name__ == "__main__":
    unittest.main()
