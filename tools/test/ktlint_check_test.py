# /// script
# requires-python = ">=3.11"
# ///
import contextlib
import io
import os
import re
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
import ktlint_check  # noqa: E402

REPO = Path(__file__).resolve().parents[2]
UI = "client/ui/screens/src/commonMain/kotlin/app/fresence/ui"


class LintableTest(unittest.TestCase):
    def test_sources_of_a_module_are_linted(self):
        for rel in (f"{UI}/Shell.kt", "client/engine/core/src/main/kotlin/A.kt", "client/ui/render/src/render/kotlin/B.kt", "client/ui/screens/src/jvmTest/kotlin/C.kt"):
            self.assertTrue(ktlint_check.lintable(rel), rel)

    def test_module_build_scripts_are_linted_but_not_the_root_ones(self):
        self.assertTrue(ktlint_check.lintable("client/ui/card/build.gradle.kts"))
        self.assertFalse(ktlint_check.lintable("client/build.gradle.kts"))
        self.assertFalse(ktlint_check.lintable("client/settings.gradle.kts"))

    def test_generated_protocol_types_are_not_linted(self):
        self.assertFalse(ktlint_check.lintable("client/engine/model/src/commonMain/kotlin/app/fresence/protocol/Types.kt"))
        self.assertFalse(ktlint_check.lintable("client/engine/model/src/commonMain/kotlin/app/fresence/protocol/TileRules.kt"))
        self.assertTrue(ktlint_check.lintable("client/engine/model/src/commonMain/kotlin/app/fresence/model/Types.kt"))

    def test_generated_directories_baselineprofile_and_other_files_are_not_linted(self):
        self.assertFalse(ktlint_check.lintable("client/ui/screens/build/generated/ksp/Foo.kt"))
        self.assertFalse(ktlint_check.lintable("client/apps/android/baselineprofile/src/main/kotlin/A.kt"))
        self.assertFalse(ktlint_check.lintable("server/main.go"))
        self.assertFalse(ktlint_check.lintable("client/ui/screens/src/commonMain/composeResources/values/strings.xml"))
        self.assertFalse(ktlint_check.lintable("dev/tools/beds/Clip.java"))


class ExpandTest(unittest.TestCase):
    def test_a_directory_is_walked_and_a_missing_path_is_dropped(self):
        with tempfile.TemporaryDirectory() as root:
            for rel in ("client/ui/screens/src/commonMain/A.kt", "client/ui/screens/src/commonMain/sub/B.kt", "client/ui/screens/src/commonMain/notes.md", "client/ui/screens/build/C.kt"):
                path = Path(root) / rel
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("")
            found = ktlint_check.expand(root, ["client/ui/screens/src", "client/ui/screens/src/commonMain/A.kt", "client/ui/screens/src/commonMain/Gone.kt"])
            self.assertEqual(found, ["client/ui/screens/src/commonMain/A.kt", "client/ui/screens/src/commonMain/sub/B.kt"])


class ReportTest(unittest.TestCase):
    def test_a_task_with_a_violation_fails_and_an_untouched_requested_one_passes(self):
        found = [("client/ui/screens/src/commonMain/A.kt", 3, 1, "Unused import", "standard:no-unused-imports")]
        lines = ktlint_check.report("/wt", found, [":screens:ktlintCheck", ":core:ktlintCheck"], relative=False)
        self.assertEqual(lines, ["> Task :screens:ktlintCheck FAILED", "/wt/client/ui/screens/src/commonMain/A.kt:3:1 Unused import (standard:no-unused-imports)",
                                 "> Task :core:ktlintCheck"])

    def test_a_module_with_a_violation_that_was_not_requested_still_fails(self):
        found = [("client/ui/card/src/commonMain/A.kt", 1, 2, "m", "r")]
        self.assertEqual(ktlint_check.report("/wt", found, [], relative=True), ["> Task :card:ktlintCheck FAILED", "client/ui/card/src/commonMain/A.kt:1:2 m (r)"])


class PinsTest(unittest.TestCase):
    def test_versions_match_the_gradle_ktlint(self):
        catalog = (REPO / "client/gradle/libs.versions.toml").read_text()
        self.assertEqual(re.search(r'^ktlint-engine = "([^"]+)"', catalog, re.M)[1], ktlint_check.KTLINT_VERSION)
        self.assertEqual(re.search(r'^compose-rules = "([^"]+)"', catalog, re.M)[1], ktlint_check.COMPOSE_RULES_VERSION)

    def test_a_file_that_does_not_match_its_sha_is_refused_and_not_kept(self):
        with tempfile.TemporaryDirectory() as mirror, tempfile.TemporaryDirectory() as target:
            for name in ktlint_check.ARTIFACTS:
                (Path(mirror) / name).write_text("not the artifact")
            with mock.patch.dict(os.environ, {"FRESENCE_KTLINT_MIRROR": mirror}):
                with self.assertRaises(ValueError):
                    ktlint_check.ensure(target)
            self.assertEqual(os.listdir(target), [])

    def test_merged_jar_holds_both_and_the_first_wins_a_duplicate(self):
        with tempfile.TemporaryDirectory() as tmp:
            first, second, merged = Path(tmp) / "a.jar", Path(tmp) / "b.jar", Path(tmp) / "m.jar"
            for path, entries in ((first, {"x/A.class": b"a", "dup": b"first"}), (second, {"x/B.class": b"b", "dup": b"second"})):
                with zipfile.ZipFile(path, "w") as jar:
                    for name, data in entries.items():
                        jar.writestr(name, data)
            ktlint_check.merge_jars(first, second, merged)
            with zipfile.ZipFile(merged) as jar:
                self.assertEqual(sorted(jar.namelist()), ["dup", "x/A.class", "x/B.class"])
                self.assertEqual(jar.read("dup"), b"first")


class CliTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        try:
            ktlint_check.ensure()
        except (OSError, ValueError) as error:
            raise unittest.SkipTest(f"ktlint is not available: {error}")

    def lint(self, name, source, fix=False):
        with tempfile.TemporaryDirectory() as root:
            rel = f"client/ui/screens/src/commonMain/kotlin/{name}"
            (Path(root) / "client").mkdir()
            (Path(root) / "client/.editorconfig").write_text((REPO / "client/.editorconfig").read_text())
            path = Path(root) / rel
            path.parent.mkdir(parents=True)
            path.write_text(source)
            found = ktlint_check.lint(root, [rel], fix=fix)
            self.fixed = path.read_text()
            return found

    def test_fix_drops_an_unused_import_and_keeps_the_delegate_operator_import(self):
        source = ("package a\n\nimport androidx.compose.runtime.getValue\nimport androidx.compose.runtime.mutableStateOf\n"
                  "import kotlin.math.abs\n\nval state = mutableStateOf(\"a\")\nval value by state\n")
        self.assertEqual(self.lint("Fix.kt", source, fix=True), [])
        self.assertNotIn("kotlin.math.abs", self.fixed)
        self.assertIn("import androidx.compose.runtime.getValue\n", self.fixed)

    def test_a_clean_file_has_no_violation(self):
        source = "package a\n\nimport androidx.compose.ui.Modifier\n\nfun f(modifier: Modifier = Modifier): Modifier = modifier\n"
        self.assertEqual(self.lint("Clean.kt", source), [])

    def test_standard_and_compose_rules_both_report(self):
        source = ("package a\n\nimport kotlin.math.abs\n\n"
                  "@Composable\nfun Box(modifier: Modifier) {\n    Text(\"a\")\n}\n")
        rules = {rule for *_, rule in self.lint("Bad.kt", source)}
        self.assertIn("standard:no-unused-imports", rules)
        self.assertIn("compose:modifier-without-default-check", rules)

    def test_the_editorconfig_of_the_root_sets_the_line_length(self):
        rules = [rule for *_, rule in self.lint("Long.kt", "package a\n\nval x = \"" + "y" * 170 + "\"\n")]
        self.assertEqual(rules, ["standard:max-line-length"])

    def test_the_exit_status_of_the_command_line_is_1_with_a_violation(self):
        with tempfile.TemporaryDirectory() as root:
            (Path(root) / "client/ui/screens/src").mkdir(parents=True)
            (Path(root) / "client/ui/screens/src/A.kt").write_text("package a\nval x = 1;\n")
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(ktlint_check.main(["--root", root, "--task", ":screens:ktlintCheck", "client/ui/screens/src/A.kt"]), 1)
                (Path(root) / "client/ui/screens/src/A.kt").write_text("package a\n\nval x = 1\n")
                self.assertEqual(ktlint_check.main(["--root", root, "client/ui/screens/src/A.kt"]), 0)


if __name__ == "__main__":
    unittest.main()
