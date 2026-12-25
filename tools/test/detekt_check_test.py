# /// script
# requires-python = ">=3.11"
# ///
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import detekt_check  # noqa: E402
import ktlint_check  # noqa: E402

REPO = Path(__file__).resolve().parents[2]
HOOK = REPO / "tools/hooks/pre-commit"
SOURCE = "client/ui/card/src/commonMain/kotlin/app/fresence/card/Sum.kt"


def function(statements):
    return "package app.fresence.card\n\nfun sum(x: Int): Int {\n    var y = x\n" + "    y += 1\n" * statements + "    return y\n}\n"


class CheckedTest(unittest.TestCase):
    def test_only_kotlin_of_the_main_source_sets_is_checked(self):
        self.assertTrue(detekt_check.checked(SOURCE))
        self.assertTrue(detekt_check.checked("client/engine/core/src/main/kotlin/A.kt"))
        for rel in ("client/ui/card/src/jvmTest/kotlin/A.kt", "client/apps/android/baselineprofile/src/main/kotlin/A.kt", "client/build-logic/src/main/kotlin/A.kt", "client/ui/card/build.gradle.kts", "dev/A.kt"):
            self.assertFalse(detekt_check.checked(rel), rel)


class PinsTest(unittest.TestCase):
    def test_versions_and_source_sets_match_the_gradle_detekt(self):
        catalog = (REPO / "client/gradle/libs.versions.toml").read_text()
        self.assertEqual(re.search(r'^detekt = "([^"]+)"', catalog, re.M)[1], detekt_check.DETEKT_VERSION)
        self.assertEqual(re.search(r'^compose-rules-detekt = "([^"]+)"', catalog, re.M)[1], detekt_check.COMPOSE_RULES_VERSION)
        plugin = (REPO / "client/build-logic/src/main/kotlin/BasePlugin.kt").read_text()
        sets = re.search(r"mainSourceSets = listOf\(([^)]*)\)", plugin)[1]
        self.assertEqual(tuple(re.findall(r'"(\w+)"', sets)), detekt_check.SOURCE_SETS)


class PreCommitTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        try:
            detekt_check.ensure()
            ktlint_check.ensure()
        except (OSError, ValueError) as error:
            raise unittest.SkipTest(f"detekt or ktlint is not available: {error}")

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.env = {**os.environ, "CLAUDECODE": "", "FRESENCE_DETEKT_DIR": str(detekt_check.tool_dir()),
                    "FRESENCE_KTLINT_DIR": str(ktlint_check.tool_dir())}
        for name in ("GIT_DIR", "GIT_INDEX_FILE", "GIT_WORK_TREE"):
            self.env.pop(name, None)
        self.git("init", "-q")
        for rel in ("client/detekt.yml", "client/.editorconfig", "tools/test/detekt_check.py", "tools/test/ktlint_check.py",
                    "tools/test/verify_scope.py", "tools/test/test_shard.py"):
            (self.root / rel).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(REPO / rel, self.root / rel)
        (self.root / "dev").mkdir()
        (self.root / "tools/test/quirks").write_text("#!/bin/sh\n")
        (self.root / "tools/test/quirks").chmod(0o755)
        self.git("config", "commit.gpgsign", "false")
        self.git("add", "client", "dev", "tools")

    def git(self, *args):
        subprocess.run(["git", *args], cwd=self.root, env=self.env, check=True, capture_output=True)

    def commit_check(self, source):
        path = self.root / SOURCE
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source)
        self.git("add", SOURCE)
        return subprocess.run([str(HOOK)], cwd=self.root, env=self.env, capture_output=True, text=True)

    def test_a_method_over_the_detekt_length_is_reported_before_the_commit(self):
        done = self.commit_check(function(70))
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn(f"{SOURCE}:3:5", done.stderr)
        self.assertIn("[LongMethod]", done.stderr)

    def test_a_clean_source_passes(self):
        done = self.commit_check(function(3))
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertNotIn("detekt", done.stderr)


if __name__ == "__main__":
    unittest.main()
