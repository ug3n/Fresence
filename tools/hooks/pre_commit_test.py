#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.11"
# ///
"""Tests of the blocking scans of tools/hooks/pre-commit: uv run tools/hooks/pre_commit_test.py"""
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

PRE_COMMIT = Path(__file__).resolve().parent / "pre-commit"


class LeakScan(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        env = mock.patch.dict(os.environ, {"GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_SYSTEM": "/dev/null"})
        env.start()
        self.addCleanup(env.stop)
        self.root = Path(tmp.name) / "repo"
        self.root.mkdir()
        self.git("init", "-q", "-b", "master")

    def git(self, *args):
        subprocess.run(["git", "-C", str(self.root), *args], check=True, capture_output=True, text=True)

    def staged(self, path, text):
        target = self.root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text)
        self.git("add", path)
        env = {k: v for k, v in os.environ.items() if k != "CLAUDECODE"}
        return subprocess.run([str(PRE_COMMIT)], cwd=self.root, env=env, capture_output=True, text=True)

    def test_a_staged_token_blocks_and_stays_out_of_the_output(self):
        token = "ghp_" + "aB3dE5gH7jK9mN1pQ3sT5vX7zA9cE1gI3kL5"
        result = self.staged("dev/tool.py", f'TOKEN = "{token}"\n')
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertIn("dev/tool.py", result.stderr)
        self.assertNotIn(token, result.stderr)

    def test_a_home_path_blocks_only_in_published_paths(self):
        line = "see /home/" + "carol/notes\n"
        self.assertEqual(0, self.staged("notes/a.md", line).returncode)
        self.assertEqual(1, self.staged("docs/a.md", line).returncode)

    def test_a_local_field_dropped_without_reserving_its_number_blocks(self):
        path = "protocol/protobuf/proto/fresence/local/v1/config.proto"
        head = 'syntax = "proto3";\npackage fresence.local.v1;\n'
        self.assertEqual(0, self.staged(path, head + "message Config {\n  bool a = 1;\n  float volume = 2;\n}\n").returncode)
        self.git("-c", "user.name=t", "-c", "user.email=t@example.com", "commit", "-q", "-m", "config")

        dropped = self.staged(path, head + "message Config {\n  bool a = 1;\n}\n")
        self.assertEqual(1, dropped.returncode, dropped.stderr)
        self.assertIn('field "2"', dropped.stderr)

        reserved = self.staged(path, head + "message Config {\n  bool a = 1;\n  reserved 2;\n}\n")
        self.assertEqual(0, reserved.returncode, reserved.stderr)


if __name__ == "__main__":
    unittest.main()
