# /// script
# requires-python = ">=3.11"
# ///
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest import mock
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import impact_map  # noqa: E402
from verify_scope import MODULE_DIRS, owner  # noqa: E402

KT = "client/ui/screens/src/commonMain/kotlin/app/fresence/ui"
TESTS = "client/ui/screens/src/jvmTest/kotlin/app/fresence/ui"
RES = "client/ui/screens/src/commonMain/composeResources/"
RULES = "client/engine/model/src/commonMain/kotlin/app/fresence/protocol/TileRules.kt"
JAVAC = shutil.which("javac") or next(iter(sorted(Path("/usr/lib/jvm").glob("*/bin/javac"))), None)
PKG = "package app.fresence.ui\n"
REPO = Path(__file__).resolve().parents[2]
FILES = {
    f"{KT}/A.kt": PKG + "fun a() = 1\n",
    f"{KT}/B.kt": PKG + "fun b() = 2\n",
    f"{KT}/C.kt": PKG + "fun c() = 3\n",
    f"{KT}/Consts.kt": PKG + "const val LIMIT = 3\nprivate const val HIDDEN = 4\n",
    f"{KT}/User.kt": PKG + "fun user() = LIMIT\n",
    f"{TESTS}/ATest.kt": PKG + "class ATest\n",
    f"{TESTS}/BTest.kt": PKG + "class BTest\n",
    f"{TESTS}/UserTest.kt": PKG + "class UserTest\n",
    f"{TESTS}/ResTest.kt": PKG + "class ResTest\n",
    f"{TESTS}/TranslationsTest.kt": PKG + "class TranslationsTest\n",
    f"{TESTS}/TileRulesTest.kt": PKG + "class TileRulesTest\n",
    f"{TESTS}/SlowMatrixTest.kt": PKG + "class SlowMatrixTest\n",
    f"{TESTS}/KeyboardRulesTest.kt": PKG + "class KeyboardRulesTest\n",
    f"{TESTS}/TreeReaderTest.kt": PKG + 'class TreeReaderTest { val ui = File("../ui-kit/src") }\n',
    f"{TESTS}/ProtoReaderTest.kt": PKG + 'class ProtoReaderTest { val wire = File("protocol/protobuf/proto/fresence") }\n',
    f"{TESTS}/CasesReaderTest.kt": PKG + 'class CasesReaderTest { val cases = File("../../protocol/tests/cases") }\n',
    "client/ui/screens/test-weights.tsv": "ATest\t30\n",
    "client/ui/screens/test-weights.methods.tsv": "app.fresence.ui.ATest#one\t30\n",
    "client/flaky-quarantine.txt": "# none\n",
    "client/engine/core/native/Cargo.toml": "[workspace]\n",
    RULES: "package app.fresence.protocol\n",
    f"{RES}values/strings.xml": "<resources/>\n",
    "client/ui/screens/slow-tests.txt": "# slow\nSlowMatrixTest\nATest.someMethod\n",
    "protocol/tests/cases/tile.json": "{}\n",
    "client/ui/screens/build.gradle.kts": "plugins {}\n",
    "tools/test/verify": "#!/bin/sh\n",
}
LOADS = {
    "ATest": ([f"{KT}/A.kt", f"{TESTS}/ATest.kt"], 30),
    "BTest": ([f"{KT}/B.kt", f"{TESTS}/BTest.kt"], 30),
    "UserTest": ([f"{KT}/User.kt", f"{TESTS}/UserTest.kt"], 10),
    "ResTest": ([RES, f"{TESTS}/ResTest.kt"], 10),
    "TranslationsTest": ([f"{TESTS}/TranslationsTest.kt"], 5),
    "TileRulesTest": ([RULES, f"{TESTS}/TileRulesTest.kt"], 5),
    "SlowMatrixTest": ([f"{KT}/A.kt", f"{TESTS}/SlowMatrixTest.kt"], 10),
}


def run(root, *args):
    return subprocess.run(["git", "-C", str(root), *args], check=True, capture_output=True, text=True).stdout.strip()


def write(root, path, text):
    target = Path(root) / path
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(text)


def commit(root, message="c"):
    run(root, "add", "-A")
    run(root, "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "commit", "-q", "-m", message)
    return run(root, "rev-parse", "HEAD")


class Repo:
    def __init__(self, test):
        self.root = Path(tempfile.mkdtemp())
        test.addCleanup(shutil.rmtree, self.root)
        run(self.root, "init", "-q", "-b", "master")
        for path, text in FILES.items():
            write(self.root, path, text)
        self.sha = commit(self.root)
        self.map_dir = Path(tempfile.mkdtemp())
        test.addCleanup(shutil.rmtree, self.map_dir)
        self.classes = {f"app.fresence.ui.{name}": {"seconds": seconds, "files": files} for name, (files, seconds) in LOADS.items()}
        self.map = self.write_map(self.sha, self.classes)

    def write_map(self, sha, classes=None, recorded=1000):
        path = self.map_dir / f"{impact_map.MAP_PREFIX}{sha}.json"
        path.write_text(json.dumps({"commit": sha, "recorded": recorded, "classes": classes or self.classes}))
        os.utime(path, (recorded, recorded))
        return path

    def select(self, **kwargs):
        kwargs.setdefault("budget", 240)
        kwargs.setdefault("class_seconds_cap", 1e9)
        return impact_map.select(str(self.map_dir), str(self.root), now=1000 + 7200, **kwargs)

    def short(self, plan):
        return {n.rsplit(".", 1)[1] for n in plan.classes}

    def edit(self, path, extra="// edit\n"):
        write(self.root, path, (self.root / path).read_text() + extra)


class SelectTest(unittest.TestCase):
    def setUp(self):
        self.repo = Repo(self)

    def test_a_changed_file_selects_the_tests_that_loaded_it_and_the_source_scanners(self):
        self.repo.edit(f"{KT}/B.kt")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertEqual(self.repo.short(plan), {"BTest", "TranslationsTest"})
        self.assertEqual(plan.patterns, ["app.fresence.ui.BTest", "app.fresence.ui.TranslationsTest"])

    def test_a_class_that_failed_while_recording_is_always_selected(self):
        classes = dict(self.repo.classes)
        classes["app.fresence.ui.UserTest"] = {**classes["app.fresence.ui.UserTest"], "failed": True}
        self.repo.write_map(self.repo.sha, classes)
        self.repo.edit(f"{KT}/B.kt")
        self.assertEqual(self.repo.short(self.repo.select()), {"UserTest", "BTest", "TranslationsTest"})

    def test_the_message_names_count_share_map_commit_and_age(self):
        self.repo.edit(f"{KT}/B.kt")
        self.assertEqual(self.repo.select().message(),
                         f"tools/test/verify: impact selected 2 of 7 :screens:jvmTest classes (35% of time, 35 s of 240 s), map {self.repo.sha[:7]} 2h")

    def test_no_map_runs_everything(self):
        self.repo.map.unlink()
        plan = self.repo.select()
        self.assertIn("no map", plan.reason)
        self.assertIn("runs all", plan.message())

    def test_a_map_commit_that_is_not_an_ancestor_of_head_runs_everything(self):
        run(self.repo.root, "switch", "-q", "-c", "side")
        self.repo.edit(f"{KT}/C.kt")
        side = commit(self.repo.root)
        run(self.repo.root, "switch", "-q", "master")
        self.repo.map.unlink()
        self.repo.write_map(side)
        self.assertIn("no map commit is an ancestor", self.repo.select().reason)

    def test_the_newest_map_that_is_an_ancestor_of_head_is_used_and_named(self):
        run(self.repo.root, "switch", "-q", "-c", "side")
        self.repo.edit(f"{KT}/C.kt")
        side = commit(self.repo.root)
        run(self.repo.root, "switch", "-q", "master")
        self.repo.edit(f"{KT}/B.kt")
        later = commit(self.repo.root)
        self.repo.write_map(side, recorded=5000)
        plan = self.repo.select()
        self.assertEqual(self.repo.short(plan), {"TranslationsTest"})
        self.assertIn(f"map {self.repo.sha[:7]}", plan.message())
        self.repo.write_map(later, recorded=3000)
        plan = self.repo.select()
        self.assertEqual(self.repo.short(plan), {"TranslationsTest"})
        self.assertIn(f"map {later[:7]}", plan.message())

    def test_a_map_recorded_after_a_branch_was_made_leaves_that_branch_its_older_map(self):
        base = self.repo.sha
        run(self.repo.root, "switch", "-q", "-c", "branch")
        self.repo.edit(f"{KT}/B.kt")
        commit(self.repo.root)
        run(self.repo.root, "switch", "-q", "master")
        self.repo.edit(f"{KT}/C.kt")
        self.repo.write_map(commit(self.repo.root), recorded=2000)
        run(self.repo.root, "switch", "-q", "branch")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertIn(f"map {base[:7]}", plan.message())

    def test_forty_commits_of_master_since_the_map_and_one_own_file_select_only_the_own_file(self):
        for number in range(40):
            self.repo.edit(f"{KT}/A.kt", f"// master {number}\n")
            commit(self.repo.root)
        self.repo.edit(f"{KT}/B.kt")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertEqual(self.repo.short(plan), {"BTest", "TranslationsTest"})

    def test_a_branch_of_three_commits_and_an_edit_select_the_commits_and_the_edit_but_not_master(self):
        run(self.repo.root, "switch", "-q", "-c", "branch")
        for path in (f"{KT}/A.kt", f"{KT}/User.kt", f"{TESTS}/UserTest.kt"):
            self.repo.edit(path)
            commit(self.repo.root)
        run(self.repo.root, "switch", "-q", "master")
        self.repo.edit(f"{KT}/B.kt")
        commit(self.repo.root)
        run(self.repo.root, "switch", "-q", "branch")
        self.repo.edit(f"{KT}/C.kt")
        write(self.repo.root, f"{TESTS}/NewTest.kt", PKG + "class NewTest\n")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertEqual(self.repo.short(plan), {"ATest", "SlowMatrixTest", "UserTest", "TranslationsTest"})
        self.assertEqual(plan.new_tests, 1)

    def test_a_file_created_since_the_map_and_edited_with_inline_code_does_not_run_everything(self):
        write(self.repo.root, f"{KT}/Fresh.kt", PKG + "fun fresh() = 1\n")
        commit(self.repo.root)
        write(self.repo.root, f"{KT}/Fresh.kt", PKG + "inline fun fresh() = 1\n")
        self.assertIsNone(self.repo.select().reason)

    def test_without_a_master_branch_the_map_commit_is_the_base(self):
        self.repo.edit(f"{KT}/A.kt")
        commit(self.repo.root)
        run(self.repo.root, "branch", "-m", "trunk")
        self.assertEqual(self.repo.short(self.repo.select()), {"ATest", "SlowMatrixTest", "TranslationsTest"})

    def test_an_edit_of_a_media_twitchy_or_fakes_source_selects_the_tests_that_loaded_it(self):
        sources = {"ViewerTest": "client/ui/media/src/commonMain/kotlin/app/fresence/media/ViewerPhase.kt",
                   "TwitchTest": "client/ui/design/src/twitchy/kotlin/app/fresence/ui/Twitchy.kt",
                   "SandboxTest": "client/ui/media/src/fakes/kotlin/app/fresence/media/MediaSandbox.kt",
                   "LaterTest": "client/engine/demo/src/someSet/kotlin/app/fresence/later/Later.kt"}
        classes = dict(self.repo.classes)
        for test, path in sources.items():
            write(self.repo.root, path, f"package {path.split('/kotlin/')[1].rsplit('/', 1)[0].replace('/', '.')}\nfun x() = 1\n")
            classes[f"app.fresence.ui.{test}"] = {"seconds": 5, "files": [path]}
        self.repo.write_map(commit(self.repo.root), classes, recorded=2000)
        for test, path in sources.items():
            with self.subTest(path):
                self.repo.edit(path)
                plan = self.repo.select()
                self.assertIsNone(plan.reason)
                self.assertEqual({test, "TranslationsTest"}, self.repo.short(plan))
                run(self.repo.root, "checkout", "--", path)

    def test_an_untouched_tree_selects_only_the_scanners(self):
        self.assertEqual(self.repo.short(self.repo.select()), {"TranslationsTest"})

    def test_a_composeResources_change_selects_the_tests_that_loaded_that_modules_Res(self):
        self.repo.edit(f"{RES}values/strings.xml")
        self.assertEqual(self.repo.short(self.repo.select()), {"ResTest", "TranslationsTest"})

    def test_a_composeResources_change_of_a_module_no_test_loaded_selects_only_the_scanners(self):
        write(self.repo.root, "client/ui/card/src/commonMain/composeResources/values/strings.xml", "<resources/>\n")
        self.assertEqual(self.repo.short(self.repo.select()), {"TranslationsTest"})

    def test_a_build_file_that_reaches_every_module_makes_every_class_a_candidate_within_the_budget_and_says_so(self):
        for path in ("client/gradle.properties", "gradle/wrapper/x.properties", "client/build-logic/src/main/kotlin/X.kt"):
            with self.subTest(path):
                write(self.repo.root, path, "x\n")
                plan = self.repo.select(budget=40)
                self.assertIsNone(plan.reason)
                self.assertIn(f"every class a candidate: build file {path}", plan.message())
                self.assertLessEqual(plan.seconds, 40)
                (self.repo.root / path).unlink()

    def test_the_build_file_of_a_module_selects_the_classes_that_loaded_a_file_of_that_module(self):
        write(self.repo.root, "client/engine/model/build.gradle.kts", "x\n")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertIsNone(plan.widened)
        self.assertEqual(self.repo.short(plan), {"TileRulesTest", "TranslationsTest"})

    def test_the_build_file_of_a_module_the_ui_tests_do_not_load_selects_no_class(self):
        write(self.repo.root, "client/testing/architecture/build.gradle.kts", "x\n")
        self.assertEqual(self.repo.short(self.repo.select()), {"TranslationsTest"})

    def test_a_detekt_baseline_is_read_by_the_arch_test_ratchets_only(self):
        write(self.repo.root, "client/ui/card/detekt-baseline.xml", "<x/>\n")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertIsNone(plan.widened)
        self.assertEqual(self.repo.short(plan), {"TranslationsTest"})

    def test_a_nightly_list_change_selects_the_classes_it_names(self):
        write(self.repo.root, "client/ui/screens/nightly-tests.txt", "# nightly\nBTest.slowCase\n")
        self.repo.write_map(commit(self.repo.root), recorded=2000)
        write(self.repo.root, "client/ui/screens/nightly-tests.txt", "# nightly\nATest.slowCase\n")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertIsNone(plan.widened)
        self.assertEqual(self.repo.short(plan), {"ATest", "BTest"})

    def test_the_nightly_list_of_core_reaches_no_ui_class(self):
        write(self.repo.root, "client/engine/core/nightly-tests.txt", "ATest.slowCase\n")
        plan = self.repo.select()
        self.assertIsNone(plan.widened)
        self.assertEqual(self.repo.short(plan), {"TranslationsTest"})

    def test_a_golden_file_selects_the_classes_that_loaded_the_source_naming_its_directory(self):
        golden = f"{TESTS}/FitGolden.kt"
        write(self.repo.root, golden, PKG + 'val dir = "src/jvmTest/golden/fit"\n')
        write(self.repo.root, "client/ui/screens/src/jvmTest/golden/fit/Battery.tsv.gz", "x\n")
        classes = dict(self.repo.classes)
        classes["app.fresence.ui.FitTest"] = {"seconds": 5, "files": [golden]}
        self.repo.write_map(commit(self.repo.root), classes, recorded=2000)
        write(self.repo.root, "client/ui/screens/src/jvmTest/golden/fit/Battery.tsv.gz", "y\n")
        plan = self.repo.select()
        self.assertIsNone(plan.widened)
        self.assertEqual(self.repo.short(plan), {"FitTest"})

    def test_a_test_resource_no_source_names_still_makes_every_class_a_candidate(self):
        write(self.repo.root, "client/ui/screens/src/jvmTest/golden/orphan/Data.tsv.gz", "x\n")
        self.assertIn("every class a candidate: client/ui/screens/src/jvmTest/golden/orphan/Data.tsv.gz is not a source or a resource", self.repo.select().message())

    def test_a_build_file_of_an_app_that_ui_tests_do_not_load_is_ignored(self):
        write(self.repo.root, "client/apps/android/build.gradle.kts", "x\n")
        self.assertIsNone(self.repo.select().reason)

    def test_a_jvmTest_resource_selects_within_the_budget(self):
        write(self.repo.root, "client/ui/screens/src/jvmTest/resources/fixture.json", "{}\n")
        plan = self.repo.select(budget=40)
        self.assertIsNone(plan.reason)
        self.assertIn("every class a candidate: test resource", plan.message())
        self.assertLessEqual(plan.seconds, 40)
        self.assertEqual(self.repo.short(plan), {"TranslationsTest", "ATest", "TileRulesTest"})

    def test_an_existing_file_no_test_loaded_adds_nothing(self):
        self.repo.edit(f"{KT}/C.kt")
        self.assertEqual(self.repo.short(self.repo.select()), {"TranslationsTest"})

    def test_an_existing_file_no_test_loaded_with_code_its_users_compile_in_selects_the_classes_that_name_it(self):
        write(self.repo.root, f"{KT}/CallerOfC.kt", PKG + "fun callerOfC() = c() + Id.length\n")
        classes = dict(self.repo.classes)
        classes["app.fresence.ui.CallerOfCTest"] = {"files": [f"{KT}/CallerOfC.kt"], "seconds": 5}
        self.repo.classes = classes
        self.repo.write_map(commit(self.repo.root), recorded=2000)
        for text in ("inline fun c() = 3\n", "@Suppress(\"x\")\ninternal inline fun <T> List<T>.c() = 3\n", "typealias Id = String\n"):
            with self.subTest(text):
                write(self.repo.root, f"{KT}/C.kt", PKG + text)
                plan = self.repo.select()
                self.assertIsNone(plan.reason)
                self.assertNotIn("every class a candidate", plan.message())
                self.assertEqual(self.repo.short(plan), {"CallerOfCTest", "TranslationsTest"})

    def test_an_existing_file_no_test_loaded_whose_inline_and_const_code_is_private_selects_nothing_for_it(self):
        write(self.repo.root, f"{KT}/CallerOfC.kt", PKG + "fun callerOfC() = c()\n")
        classes = dict(self.repo.classes)
        classes["app.fresence.ui.CallerOfCTest"] = {"files": [f"{KT}/CallerOfC.kt"], "seconds": 5}
        self.repo.classes = classes
        self.repo.write_map(commit(self.repo.root), recorded=2000)
        write(self.repo.root, f"{KT}/C.kt", PKG + "private inline fun c() = 3\nprivate const val LIMIT = 5\nprivate typealias Id = String\n")
        plan = self.repo.select()
        self.assertNotIn("every class a candidate", plan.message())
        self.assertEqual(self.repo.short(plan), {"TranslationsTest"})

    def test_an_existing_file_no_test_loaded_with_an_inline_declaration_without_a_name_makes_every_class_a_candidate(self):
        write(self.repo.root, f"{KT}/C.kt", PKG + "inline fun\n")
        self.assertIn(f"every class a candidate: {KT}/C.kt is loaded by no test and declares inline or typealias code whose name did not parse",
                      self.repo.select(budget=40).message())

    def test_a_theme_file_selects_its_users_within_the_budget(self):
        theme = "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/theme/Theme.kt"
        write(self.repo.root, theme, "package app.fresence.ui.theme\nfun theme() = 1\n")
        commit(self.repo.root)
        classes = {n: {**e, "files": [*e["files"], theme]} for n, e in self.repo.classes.items()}
        self.repo.write_map(self.repo.sha, classes)
        self.repo.edit(theme)
        plan = self.repo.select(budget=50)
        self.assertIsNone(plan.reason)
        self.assertLessEqual(plan.seconds, 50)
        self.assertEqual(plan.left, 3)

    def test_the_editorconfig_selects_nothing(self):
        write(self.repo.root, "client/.editorconfig", "[*.kt]\nmax_line_length = 140\n")
        self.assertEqual(self.repo.short(self.repo.select()), {"TranslationsTest"})

    def strings_repo(self):
        write(self.repo.root, f"{RES}values/strings.xml",
              '<resources>\n    <string name="hello">Hello</string>\n    <string name="bye">Bye</string>\n</resources>\n')
        write(self.repo.root, f"{RES}values-ru/strings.xml",
              '<resources>\n    <string name="hello">Privet</string>\n    <string name="bye">Poka</string>\n</resources>\n')
        write(self.repo.root, f"{KT}/A.kt", PKG + "fun a() = Res.string.hello\n")
        write(self.repo.root, f"{KT}/B.kt", PKG + "fun b() = Res.string.bye\n")
        write(self.repo.root, f"{TESTS}/RuTest.kt", PKG + 'class RuTest { val tag = Locale.forLanguageTag("ru-RU") }\n')
        classes = {**self.repo.classes, "app.fresence.ui.RuTest": {"seconds": 5, "files": [RES, f"{KT}/B.kt", f"{TESTS}/RuTest.kt"]}}
        self.repo.write_map(commit(self.repo.root), classes, recorded=2000)

    def test_a_default_string_change_selects_the_tests_that_loaded_a_file_naming_its_key(self):
        self.strings_repo()
        write(self.repo.root, f"{RES}values/strings.xml",
              '<resources>\n    <string name="hello">Hello</string>\n    <string name="bye">Bye now</string>\n</resources>\n')
        self.assertEqual(self.repo.short(self.repo.select()), {"BTest", "RuTest", "TranslationsTest"})

    def test_reading_all_strings_of_a_module_makes_a_file_a_user_of_every_key(self):
        self.strings_repo()
        write(self.repo.root, f"{KT}/A.kt", PKG + "fun a() = Res.allStringResources\n")
        self.repo.write_map(commit(self.repo.root), recorded=3000)
        write(self.repo.root, f"{RES}values/strings.xml", '<resources>\n    <string name="bye">Bye</string>\n</resources>\n')
        self.assertIn("ATest", self.repo.short(self.repo.select()))

    def test_a_locale_string_change_selects_only_the_tests_rendering_that_locale(self):
        self.strings_repo()
        write(self.repo.root, f"{RES}values-ru/strings.xml",
              '<resources>\n    <string name="hello">Privet</string>\n    <string name="bye">Do svidaniya</string>\n</resources>\n')
        self.assertEqual(self.repo.short(self.repo.select()), {"RuTest", "TranslationsTest"})

    def test_a_locale_string_change_no_test_renders_selects_only_the_scanners(self):
        self.strings_repo()
        write(self.repo.root, f"{RES}values-ru/strings.xml",
              '<resources>\n    <string name="hello">Zdravstvuy</string>\n    <string name="bye">Poka</string>\n</resources>\n')
        self.assertEqual(self.repo.short(self.repo.select()), {"TranslationsTest"})

    def test_a_deleted_file_no_test_loaded_selects_nothing_extra(self):
        (self.repo.root / f"{KT}/C.kt").unlink()
        self.assertEqual(self.repo.short(self.repo.select()), {"TranslationsTest"})

    def test_a_file_newer_than_the_map_selects_the_classes_that_loaded_another_file_of_its_directory(self):
        other = "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/other/Far.kt"
        write(self.repo.root, other, "package app.fresence.ui.other\nfun far() = 1\n")
        write(self.repo.root, f"{KT}/Fresh.kt", PKG + "fun fresh() = 5\n")
        commit(self.repo.root)
        self.repo.edit(f"{KT}/Fresh.kt")
        self.assertEqual(self.repo.short(self.repo.select()), {"ATest", "BTest", "UserTest", "SlowMatrixTest", "TranslationsTest"})
        self.repo.edit(other)
        self.assertEqual(self.repo.short(self.repo.select()), {"ATest", "BTest", "UserTest", "SlowMatrixTest", "TranslationsTest"})

    def test_a_new_test_file_selects_its_own_classes_not_its_directory(self):
        write(self.repo.root, f"{TESTS}/HelperTest.kt", PKG + "class HelperTest\n")
        self.assertEqual(self.repo.short(self.repo.select()), {"TranslationsTest"})

    def test_a_new_test_class_is_selected_by_its_own_name(self):
        write(self.repo.root, f"{TESTS}/FreshTest.kt", PKG + "internal class FreshTest {\n    class Inner\n}\nclass Other\n")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertIn("app.fresence.ui.FreshTest", plan.patterns)
        self.assertIn("app.fresence.ui.FreshTest$*", plan.patterns)
        self.assertIn("app.fresence.ui.Other", plan.patterns)
        self.assertNotIn("app.fresence.ui.Inner", plan.patterns)
        self.assertIn("selected 3 of 7", plan.message())

    def test_a_changed_test_class_is_selected(self):
        self.repo.edit(f"{TESTS}/UserTest.kt")
        self.assertEqual(self.repo.short(self.repo.select()), {"UserTest", "TranslationsTest"})

    def test_a_renamed_test_class_in_a_changed_file_is_selected_under_its_new_name(self):
        write(self.repo.root, f"{TESTS}/UserTest.kt", PKG + "class UserRenamedTest\n")
        self.assertIn("app.fresence.ui.UserRenamedTest", self.repo.select().patterns)

    def test_a_deleted_test_file_drops_its_class_from_the_selection(self):
        (self.repo.root / f"{TESTS}/BTest.kt").unlink()
        plan = self.repo.select()
        self.assertEqual(self.repo.short(plan), {"TranslationsTest"})

    def test_the_users_of_a_changed_const_are_selected_though_they_never_loaded_its_file(self):
        self.repo.edit(f"{KT}/Consts.kt")
        self.assertEqual(self.repo.short(self.repo.select()), {"UserTest", "TranslationsTest"})

    def test_removing_a_const_selects_its_users(self):
        write(self.repo.root, f"{KT}/Consts.kt", PKG + "private const val HIDDEN = 4\n")
        self.assertEqual(self.repo.short(self.repo.select()), {"UserTest", "TranslationsTest"})

    def test_a_file_whose_only_consts_are_private_and_that_no_test_loaded_selects_nothing_for_it(self):
        write(self.repo.root, f"{KT}/Consts.kt", PKG + "private const val HIDDEN = 4\n")
        self.repo.write_map(commit(self.repo.root), recorded=2000)
        self.repo.edit(f"{KT}/Consts.kt")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertNotIn("every class a candidate", plan.message())
        self.assertEqual(self.repo.short(plan), {"TranslationsTest"})

    def test_a_const_computed_from_a_changed_const_selects_its_users_too(self):
        write(self.repo.root, f"{KT}/Derived.kt", PKG + "const val DERIVED = LIMIT * 2\nconst val CHAINED =\n    DERIVED +\n    1\n")
        write(self.repo.root, f"{KT}/DerivedUser.kt", PKG + "fun derivedUser() = DERIVED\n")
        write(self.repo.root, f"{KT}/ChainedUser.kt", PKG + "fun chainedUser() = CHAINED\n")
        classes = dict(self.repo.classes)
        classes["app.fresence.ui.DerivedUserTest"] = {"files": [f"{KT}/DerivedUser.kt"], "seconds": 5}
        classes["app.fresence.ui.ChainedUserTest"] = {"files": [f"{KT}/ChainedUser.kt"], "seconds": 5}
        self.repo.classes = classes
        self.repo.write_map(commit(self.repo.root), recorded=2000)
        self.repo.edit(f"{KT}/Consts.kt")
        self.assertEqual(self.repo.short(self.repo.select()), {"UserTest", "DerivedUserTest", "ChainedUserTest", "TranslationsTest"})

    def test_a_const_that_only_looks_like_a_changed_one_is_not_derived(self):
        write(self.repo.root, f"{KT}/Other.kt", PKG + "const val OTHER = LIMITLESS\n")
        write(self.repo.root, f"{KT}/OtherUser.kt", PKG + "fun otherUser() = OTHER\n")
        self.repo.classes["app.fresence.ui.OtherUserTest"] = {"files": [f"{KT}/OtherUser.kt"], "seconds": 5}
        self.repo.write_map(commit(self.repo.root), recorded=2000)
        self.repo.edit(f"{KT}/Consts.kt")
        self.assertEqual(self.repo.short(self.repo.select()), {"UserTest", "TranslationsTest"})

    def test_a_proto_change_selects_only_the_classes_whose_source_reads_the_proto_directory(self):
        write(self.repo.root, "protocol/protobuf/proto/fresence/content/v1/content.proto", "syntax = \"proto3\";\n")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertEqual(self.repo.short(plan), {"TranslationsTest"})
        reader = f"{TESTS}/WireTest.kt"
        write(self.repo.root, reader, PKG + 'val proto = File("../../protocol/protobuf/proto")\n')
        classes = dict(self.repo.classes)
        classes["app.fresence.ui.WireTest"] = {"seconds": 5, "files": [reader]}
        self.repo.write_map(commit(self.repo.root), classes, recorded=2000)
        write(self.repo.root, "protocol/protobuf/proto/fresence/content/v1/content.proto", "syntax = \"proto3\"; // x\n")
        self.assertEqual(self.repo.short(self.repo.select()), {"WireTest"})

    def test_a_jvmTest_edit_of_a_module_whose_tests_are_not_on_the_ui_classpath_is_ignored(self):
        for path in ("client/ui/design/src/jvmTest/kotlin/app/fresence/uikit/LayoutChecksTest.kt",
                     "client/engine/model/src/jvmTest/kotlin/app/fresence/protocol/RepliesVectorsTest.kt"):
            with self.subTest(path):
                write(self.repo.root, path, "package x\nclass T\n")
                self.repo.write_map(commit(self.repo.root), recorded=2000 + len(path))
                self.repo.edit(path)
                plan = self.repo.select()
                self.assertIsNone(plan.reason)
                self.assertEqual(self.repo.short(plan), {"TranslationsTest"})

    def test_a_protocol_cases_change_selects_the_tests_that_loaded_TileRules(self):
        self.repo.edit("protocol/tests/cases/tile.json", "\n")
        self.assertEqual(self.repo.short(self.repo.select()), {"TileRulesTest"})

    def test_a_change_outside_app_selects_nothing(self):
        self.repo.edit("tools/test/verify")
        self.assertEqual(self.repo.short(self.repo.select()), {"TranslationsTest"})

    def test_a_selection_over_sixty_percent_of_the_map_time_filters(self):
        self.repo.edit(f"{KT}/A.kt")
        self.repo.edit(f"{KT}/B.kt")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertEqual(plan.patterns, ["app.fresence.ui.ATest", "app.fresence.ui.BTest", "app.fresence.ui.SlowMatrixTest",
                                         "app.fresence.ui.TranslationsTest"])

    def stamp_log(self, stamps, name, *classes):
        stamps.mkdir(exist_ok=True)
        (stamps / name).write_text("".join(f"{c} > broken FAILED\n    java.lang.AssertionError\n" for c in classes) + "> Task :screens:jvmTest FAILED\n")

    def hub(self):
        hub = f"{KT}/Hub.kt"
        write(self.repo.root, hub, PKG + "fun hub() = 1\n")
        commit(self.repo.root)
        classes = {n: {**e, "files": [*e["files"], hub]} for n, e in self.repo.classes.items()}
        classes["app.fresence.ui.ResTest"]["files"] += ["x", "y"]
        seconds = {"ATest": 1000, "BTest": 1000, "SlowMatrixTest": 400, "ResTest": 270, "UserTest": 100, "TileRulesTest": 80, "TranslationsTest": 50}
        for name, entry in classes.items():
            entry["seconds"] = seconds[name.rsplit(".", 1)[1]]
        self.repo.write_map(self.repo.sha, classes)
        self.repo.edit(hub)
        return hub

    def test_a_hub_file_takes_classes_up_to_the_budget_with_the_touched_tests_and_the_guards_and_counts_the_rest(self):
        self.hub()
        self.repo.edit(f"{TESTS}/UserTest.kt")
        plan = self.repo.select()
        self.assertIsNone(plan.reason)
        self.assertEqual(self.repo.short(plan), {"UserTest", "TranslationsTest", "TileRulesTest"})
        self.assertEqual((plan.seconds, plan.left, plan.left_seconds), (230, 4, 2670))
        self.assertIn("(8% of time, 230 s of 240 s), 4 classes and 2670 s left to the master loop", plan.message())

    def test_users_that_do_not_fit_the_budget_leave_the_guards_not_the_whole_task(self):
        write(self.repo.root, f"{RES}drawable/icon.png", "png\n")
        plan = self.repo.select(budget=5)
        self.assertIsNone(plan.reason)
        self.assertEqual(self.repo.short(plan), {"TranslationsTest"})
        self.assertEqual((plan.left, plan.left_seconds), (1, 10))

    def test_the_touched_tests_and_the_guards_stay_over_the_budget(self):
        self.hub()
        self.repo.edit(f"{TESTS}/BTest.kt")
        self.assertEqual(self.repo.short(self.repo.select()), {"BTest", "TranslationsTest"})

    def test_under_the_budget_every_selected_class_runs_and_nothing_is_left(self):
        self.repo.edit(f"{KT}/A.kt")
        plan = self.repo.select()
        self.assertEqual(self.repo.short(plan), {"ATest", "SlowMatrixTest", "TranslationsTest"})
        self.assertEqual(plan.left, 0)
        self.assertNotIn("left to the master loop", plan.message())

    def test_the_defaults_are_a_minute_of_budget_and_a_minute_per_class(self):
        self.repo.classes["app.fresence.ui.ATest"]["seconds"] = 90
        self.repo.write_map(self.repo.sha, self.repo.classes)
        self.repo.edit(f"{KT}/A.kt")
        plan = impact_map.select(str(self.repo.map_dir), str(self.repo.root), now=1000 + 7200)
        self.assertEqual((impact_map.LANDING_SECONDS, impact_map.PRESUBMIT_CLASS_SECONDS), (60, 60))
        self.assertEqual((plan.budget, plan.postsubmit), (60, ["ATest"]))
        self.assertEqual(self.repo.short(plan), {"SlowMatrixTest", "TranslationsTest"})
        self.assertEqual(plan.postsubmit_line(), "ATest")

    def test_a_heavy_class_whose_test_file_is_touched_runs(self):
        self.repo.classes["app.fresence.ui.BTest"]["seconds"] = 90
        self.repo.write_map(self.repo.sha, self.repo.classes)
        self.repo.edit(f"{TESTS}/BTest.kt")
        plan = self.repo.select(budget=60, class_seconds_cap=60)
        self.assertIn("BTest", self.repo.short(plan))
        self.assertEqual(plan.postsubmit, [])

    def test_a_heavy_class_the_change_reaches_is_named_for_the_landing_queue(self):
        self.repo.classes["app.fresence.ui.ATest"]["seconds"] = 90
        self.repo.write_map(self.repo.sha, self.repo.classes)
        self.repo.edit(f"{KT}/A.kt")
        plan = self.repo.select(budget=60, class_seconds_cap=60)
        self.assertNotIn("ATest", self.repo.short(plan))
        self.assertEqual(plan.postsubmit, ["ATest"])
        self.assertGreaterEqual(plan.left, 1)

    def test_a_class_over_a_minute_by_its_recorded_median_is_postsubmit_whatever_the_map_says(self):
        self.repo.edit(f"{KT}/A.kt")
        costs = self.repo.root.parent / (self.repo.root.name + "-costs.tsv")
        self.addCleanup(costs.unlink, True)
        costs.write_text("time\tstamp\tkind\ttask\tname\tseconds\n" + "".join(
            f"1970-01-02T00:00:00+00:00\ts\tclass\t:screens:jvmTest\tATest[jvm]\t{seconds}\n" for seconds in (80, 95, 70)))
        plan = self.repo.select(costs=str(costs), class_seconds_cap=60)
        self.assertEqual(plan.postsubmit, ["ATest"])

    def test_a_class_with_recorded_failures_goes_first(self):
        self.hub()
        stamps = self.repo.root.parent / (self.repo.root.name + "-stamps")
        self.addCleanup(shutil.rmtree, stamps, True)
        self.stamp_log(stamps, "19700101T000000Z-1.log", "BTest")
        self.stamp_log(stamps, "19700101T010000Z-2.log", "BTest", "ResTest")
        self.stamp_log(stamps, "19691101T000000Z-3.log", "UserTest", "SlowMatrixTest")
        plan = self.repo.select(budget=1400, stamps=str(stamps))
        self.assertEqual(self.repo.short(plan), {"TranslationsTest", "ResTest", "BTest", "TileRulesTest"})
        plan = self.repo.select(budget=1400)
        self.assertEqual(self.repo.short(plan), {"TranslationsTest", "ATest", "TileRulesTest", "UserTest"})

    def test_a_second_selection_does_not_parse_the_stamp_logs_again(self):
        stamps = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, stamps, True)
        self.stamp_log(stamps, "19700101T000000Z-1.log", "BTest", "ResTest")
        (stamps / "19700101T010000Z-2.log").write_text("> Task :screens:jvmTest\nBUILD SUCCESSFUL\n")
        first = impact_map.failure_counts(str(stamps), 86400)
        self.assertEqual(dict(first), {"BTest": 1, "ResTest": 1})
        with mock.patch.object(impact_map.build_digest, "failures", side_effect=AssertionError("parsed again")):
            self.assertEqual(dict(impact_map.failure_counts(str(stamps), 86400)), dict(first))
        self.stamp_log(stamps, "19700101T020000Z-3.log", "BTest")
        self.assertEqual(impact_map.failure_counts(str(stamps), 86400)["BTest"], 2)
        (stamps / "19700101T000000Z-1.log").unlink()
        self.assertEqual(dict(impact_map.failure_counts(str(stamps), 86400)), {"BTest": 1})

    def test_recorded_costs_replace_the_map_seconds(self):
        self.hub()
        costs = self.repo.root.parent / (self.repo.root.name + "-costs.tsv")
        self.addCleanup(costs.unlink, True)
        costs.write_text("time\tstamp\tkind\ttask\tname\tseconds\n" + "".join(
            f"1970-01-02T00:00:00+00:00\ts\tclass\t:screens:jvmTest\t{name}[jvm]\t{seconds}\n"
            for name, seconds in (("BTest", 1), ("BTest", 2), ("BTest", 90), ("ATest", 1), ("UserTest", 1))))
        plan = self.repo.select(budget=200, costs=str(costs))
        self.assertEqual(self.repo.short(plan), {"TranslationsTest", "TileRulesTest", "UserTest", "ATest", "BTest"})

    def test_the_median_of_recorded_seconds_ignores_failed_rows_and_keeps_rows_without_an_outcome(self):
        costs = self.repo.root.parent / (self.repo.root.name + "-costs.tsv")
        self.addCleanup(costs.unlink, True)
        rows = (("1", ""), ("2", "\tpass"), ("3", "\tpass"), ("0.1", "\tfail"), ("0.1", "\tfail"), ("0.1", "\tfail"))
        costs.write_text("time\tstamp\tkind\ttask\tname\tseconds\toutcome\n" + "".join(
            f"1970-01-02T00:00:00+00:00\ts\tclass\t:screens:jvmTest\tBTest[jvm]\t{seconds}{outcome}\n" for seconds, outcome in rows))
        seconds = impact_map.class_seconds({"app.BTest": {"seconds": 50}}, str(costs), 86400 * 2)
        self.assertEqual(seconds, {"app.BTest": 2.0})

    def test_rows_written_before_the_asleep_outcome_are_skipped_by_the_wall_of_their_run_and_the_ceiling(self):
        costs = self.repo.root.parent / (self.repo.root.name + "-costs.tsv")
        self.addCleanup(costs.unlink, True)
        at = "1970-01-02T00:00:00+00:00"
        costs.write_text("time\tstamp\tkind\ttask\tname\tseconds\toutcome\n"
                         f"{at}\tslept\tclass\t:screens:jvmTest\tBTest[jvm]\t23394.7\tpass\n{at}\tslept\trun\t-\tscoped set\t691\tpass\n"
                         f"{at}\tok\tclass\t:screens:jvmTest\tBTest[jvm]\t4\tpass\n{at}\tok\trun\t-\tscoped set\t60\tpass\n"
                         f"{at}\tbare\tclass\t:screens:jvmTest\tBTest[jvm]\t30000\tpass\n")
        seconds = impact_map.class_seconds({"app.BTest": {"seconds": 50}}, str(costs), 86400 * 2)
        self.assertEqual(seconds, {"app.BTest": 4.0})

    def test_slow_classes_the_scoped_run_skips_leave_the_selection(self):
        self.repo.edit(f"{KT}/A.kt")
        self.assertIn("SlowMatrixTest", self.repo.short(self.repo.select()))
        plan = self.repo.select(slow_skip=True)
        self.assertEqual(self.repo.short(plan), {"ATest", "TranslationsTest"})
        self.assertEqual(self.repo.short(self.repo.select(slow_skip=True, keep=["SlowMatrixTest"])),
                         {"ATest", "SlowMatrixTest", "TranslationsTest"})


DESK = "client/apps/desktop/src"
SNAP = f"{DESK}/snapshot/kotlin/app/fresence/desktop/snapshot"
SNAPSHOT_FILES = {
    f"{SNAP}/CardSnapshotTest.kt": "package app.fresence.desktop.snapshot\nclass CardSnapshotTest\n",
    f"{SNAP}/RoomSnapshotTest.kt": "package app.fresence.desktop.snapshot\nclass RoomSnapshotTest\n",
    f"{SNAP}/SharedPageSnapshotTest.kt": "package app.fresence.desktop.snapshot\nclass SharedPageSnapshotTest\n",
    f"{SNAP}/Snapshot.kt": "package app.fresence.desktop.snapshot\nfun snap() = 1\n",
    f"{DESK}/main/kotlin/app/fresence/desktop/Flyout.kt": "package app.fresence.desktop\nfun flyout() = 1\n",
    f"{DESK}/test/kotlin/app/fresence/desktop/FlyoutTest.kt": "package app.fresence.desktop\nclass FlyoutTest\n",
    "client/engine/core/src/main/kotlin/app/fresence/core/Room.kt": "package app.fresence.core\nfun room() = 1\n",
    "client/ui/screens/src/androidMain/kotlin/app/fresence/ui/Pager.kt": "package app.fresence.ui\nfun pager() = 1\n",
    "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/theme/Theme.kt": "package app.fresence.ui.theme\nfun theme() = 1\n",
    "client/apps/desktop/snapshots.manifest": "a.png abc\n",
}
SNAPSHOT_LOADS = {
    "CardSnapshotTest": ([f"{KT}/A.kt", f"{SNAP}/CardSnapshotTest.kt", f"{SNAP}/Snapshot.kt"], 40),
    "RoomSnapshotTest": ([f"{KT}/B.kt", f"{KT}/A.kt", f"{SNAP}/RoomSnapshotTest.kt", f"{SNAP}/Snapshot.kt",
                          f"{DESK}/main/kotlin/app/fresence/desktop/Flyout.kt"], 40),
    "SharedPageSnapshotTest": ([f"{KT}/C.kt", f"{SNAP}/SharedPageSnapshotTest.kt", f"{SNAP}/Snapshot.kt"], 20),
}


class SnapshotSelectTest(unittest.TestCase):
    def setUp(self):
        self.repo = Repo(self)
        for path, text in SNAPSHOT_FILES.items():
            write(self.repo.root, path, text)
        self.sha = commit(self.repo.root)
        classes = {f"app.fresence.desktop.snapshot.{name}": {"seconds": seconds, "files": files}
                   for name, (files, seconds) in SNAPSHOT_LOADS.items()}
        path = self.repo.map_dir / f"desktopApp-roborazzi-{self.sha}.json"
        path.write_text(json.dumps({"commit": self.sha, "recorded": 1000, "classes": classes}))
        os.utime(path, (1000, 1000))

    def select(self):
        return impact_map.select(str(self.repo.map_dir), str(self.repo.root), now=1000 + 7200, suite="desktopApp")

    def remap(self):
        old = self.repo.map_dir / f"desktopApp-roborazzi-{self.sha}.json"
        data = json.loads(old.read_text())
        self.sha = commit(self.repo.root)
        old.unlink()
        path = self.repo.map_dir / f"desktopApp-roborazzi-{self.sha}.json"
        path.write_text(json.dumps({**data, "commit": self.sha}))
        os.utime(path, (1000, 1000))

    def selected(self, plan):
        return None if plan.reason else self.repo.short(plan)

    def test_a_ui_file_selects_the_snapshot_classes_that_loaded_it(self):
        self.repo.edit(f"{KT}/B.kt")
        plan = self.select()
        self.assertEqual(self.selected(plan), {"RoomSnapshotTest"})
        self.assertEqual(plan.patterns, ["app.fresence.desktop.snapshot.RoomSnapshotTest"])

    def test_the_change_since_a_base_commit_selects_the_classes_of_its_commits(self):
        self.repo.edit(f"{KT}/B.kt")
        commit(self.repo.root)
        plan = impact_map.select(str(self.repo.map_dir), str(self.repo.root), now=1000 + 7200, suite="desktopApp", base=self.sha)
        self.assertEqual(plan.patterns, ["app.fresence.desktop.snapshot.RoomSnapshotTest"])
        head = run(self.repo.root, "rev-parse", "HEAD")
        plan = impact_map.select(str(self.repo.map_dir), str(self.repo.root), now=1000 + 7200, suite="desktopApp", base=head)
        self.assertTrue(plan.skip)

    def test_classes_over_the_presubmit_budget_are_left_to_the_landing_queue(self):
        self.repo.edit(f"{KT}/A.kt")
        plan = self.select()
        self.assertTrue(plan.skip)
        self.assertEqual(plan.postsubmit, ["CardSnapshotTest", "RoomSnapshotTest"])
        self.assertIn("80 s over the budget of 60 s, left to the landing queue", plan.message())
        whole = impact_map.select(str(self.repo.map_dir), str(self.repo.root), now=1000 + 7200, suite="desktopApp", budget=float("inf"))
        self.assertEqual(whole.patterns, ["app.fresence.desktop.snapshot.CardSnapshotTest", "app.fresence.desktop.snapshot.RoomSnapshotTest"])

    def test_the_message_names_the_roborazzi_task_and_the_map_commit(self):
        self.repo.edit(f"{KT}/B.kt")
        self.assertEqual(self.select().message(),
                         f"tools/test/verify: impact selected 1 of 3 :desktopApp:verifyRoborazziJvm classes (40% of time), map {self.sha[:7]} 2h")

    def test_a_ui_test_only_change_reaches_no_snapshot_class_and_leaves_the_task_out(self):
        self.repo.edit(f"{TESTS}/ATest.kt")
        plan = self.select()
        self.assertIsNone(plan.reason)
        self.assertTrue(plan.skip)
        self.assertIn("selected 0 of 3 :desktopApp:verifyRoborazziJvm classes, the task is left out", plan.message())

    def test_a_snapshot_test_file_selects_its_class(self):
        self.repo.edit(f"{SNAP}/CardSnapshotTest.kt")
        self.assertEqual(self.selected(self.select()), {"CardSnapshotTest"})

    def test_a_snapshot_test_file_every_class_loaded_selects_only_its_own_class(self):
        path = self.repo.map_dir / f"desktopApp-roborazzi-{self.sha}.json"
        data = json.loads(path.read_text())
        for entry in data["classes"].values():
            entry["files"] += [f"{SNAP}/{other}.kt" for other in SNAPSHOT_LOADS if f"{SNAP}/{other}.kt" not in entry["files"]]
        path.write_text(json.dumps(data))
        os.utime(path, (1000, 1000))
        self.repo.edit(f"{SNAP}/CardSnapshotTest.kt")
        self.assertEqual(self.selected(self.select()), {"CardSnapshotTest"})

    def test_a_new_snapshot_test_class_is_selected_by_its_own_name(self):
        write(self.repo.root, f"{SNAP}/NewSnapshotTest.kt", "package app.fresence.desktop.snapshot\nclass NewSnapshotTest\n")
        plan = self.select()
        self.assertIn("app.fresence.desktop.snapshot.NewSnapshotTest", plan.patterns)
        self.assertEqual(plan.new_tests, 1)

    def test_a_desktop_main_file_selects_its_users(self):
        self.repo.edit(f"{DESK}/main/kotlin/app/fresence/desktop/Flyout.kt")
        self.assertEqual(self.selected(self.select()), {"RoomSnapshotTest"})

    def test_a_ui_file_no_snapshot_class_loaded_leaves_the_task_out(self):
        self.repo.edit(f"{KT}/User.kt")
        self.assertTrue(self.select().skip)

    def test_the_theme_runs_the_whole_suite(self):
        self.repo.edit("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/theme/Theme.kt")
        self.assertIn("theme", self.select().reason)

    def test_a_drawable_or_an_unreadable_strings_file_runs_the_whole_suite(self):
        for path in (f"{RES}drawable/icon.xml", f"{RES}values/strings.xml"):
            with self.subTest(path):
                write(self.repo.root, path, "<resources>\n")
                self.assertIn("resource", self.select().reason)
                run(self.repo.root, "checkout", "--", f"{RES}values/strings.xml")

    def test_a_locale_string_change_selects_only_the_snapshot_classes_rendering_that_locale(self):
        write(self.repo.root, f"{SNAP}/RoomSnapshotTest.kt",
              'package app.fresence.desktop.snapshot\nclass RoomSnapshotTest { fun ru() = shot(locale = "ru") }\n')
        write(self.repo.root, f"{KT}/A.kt", PKG + "fun a() = Res.string.hello\n")
        write(self.repo.root, f"{KT}/B.kt", PKG + "fun b() = Res.string.hello\n")
        write(self.repo.root, "client/ui/card/src/commonMain/composeResources/values-ru/strings.xml",
              '<resources>\n    <string name="hello">Privet</string>\n</resources>\n')
        self.remap()
        write(self.repo.root, "client/ui/card/src/commonMain/composeResources/values-ru/strings.xml",
              '<resources>\n    <string name="hello">Zdravstvuy</string>\n</resources>\n')
        self.assertEqual(self.selected(self.select()), {"RoomSnapshotTest"})

    def test_a_build_file_runs_the_whole_suite(self):
        self.repo.edit("client/ui/screens/build.gradle.kts")
        self.assertIn("build file", self.select().reason)

    def test_the_golden_manifest_selects_the_classes_whose_entries_changed(self):
        manifest = "client/apps/desktop/snapshots.manifest"
        entries = [f"{c * 64}  {name}/{shot}.png\n" for c, name, shot in
                   (("a", "CardSnapshotTest", "one"), ("b", "RoomSnapshotTest", "two"), ("c", "SharedPageSnapshotTest", "three"))]
        write(self.repo.root, manifest, "".join(entries))
        self.remap()
        write(self.repo.root, manifest, entries[0] + f"{'d' * 64}  RoomSnapshotTest/two.png\n" + entries[2])
        self.assertEqual(self.selected(self.select()), {"RoomSnapshotTest"})

    def test_a_manifest_entry_of_a_split_image_directory_selects_the_classes_that_render_into_it(self):
        manifest = "client/apps/desktop/snapshots.manifest"
        split = f"{SNAP}/ConnSnapshots.kt"
        write(self.repo.root, split, 'package app.fresence.desktop.snapshot\nabstract class ConnBase { val rule = SnapshotRule("ConnSnapshotTest") }\n'
              "class ConnIconSnapshotTest : ConnBase()\nclass ConnPanelSnapshotTest : ConnBase()\n")
        write(self.repo.root, manifest, f"{'a' * 64}  ConnSnapshotTest/one.png\n")
        self.remap()
        path = self.repo.map_dir / f"desktopApp-roborazzi-{self.sha}.json"
        data = json.loads(path.read_text())
        for name in ("ConnIconSnapshotTest", "ConnPanelSnapshotTest"):
            data["classes"][f"app.fresence.desktop.snapshot.{name}"] = {"seconds": 10, "files": [split, f"{SNAP}/Snapshot.kt"]}
        path.write_text(json.dumps(data))
        write(self.repo.root, manifest, f"{'b' * 64}  ConnSnapshotTest/one.png\n")
        self.assertEqual(self.selected(self.select()), {"ConnIconSnapshotTest", "ConnPanelSnapshotTest"})

    def test_a_change_to_sources_the_snapshot_classpath_lacks_leaves_the_task_out(self):
        self.repo.edit(f"{DESK}/test/kotlin/app/fresence/desktop/FlyoutTest.kt")
        self.repo.edit("client/ui/screens/src/androidMain/kotlin/app/fresence/ui/Pager.kt")
        self.assertTrue(self.select().skip)

    def test_a_change_over_the_cutoff_runs_the_whole_suite(self):
        self.repo.edit(f"{KT}/A.kt")
        plan = impact_map.select(str(self.repo.map_dir), str(self.repo.root), now=1000 + 7200, suite="desktopApp", budget=float("inf"))
        self.assertIn("over 60%", plan.reason)

    def test_the_ui_and_the_snapshot_maps_do_not_read_each_other(self):
        self.repo.edit(f"{KT}/B.kt")
        self.assertEqual(self.repo.short(self.repo.select()), {"BTest", "TranslationsTest"})
        (self.repo.map_dir / f"desktopApp-roborazzi-{self.sha}.json").unlink()
        self.assertIn("no map", self.select().reason)


class RecordTest(unittest.TestCase):
    @unittest.skipUnless(JAVAC, "javac is needed to build class files")
    def test_the_map_lists_the_repo_files_of_every_loaded_class_and_the_resource_dir_of_a_loaded_Res(self):
        base = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, base)
        repo = base / "repo"
        sources = {
            "client/testing/watchdog/src/main/java/app/fresence/ui/Helper.java": "package app.fresence.ui;\npublic class Helper {}\n",
            "client/ui/screens/src/jvmTest/java/app/fresence/ui/FooTest.java": "package app.fresence.ui;\npublic class FooTest { Helper h; }\n",
            "client/ui/screens/src/commonMain/java/app/fresence/ui/resources/Res.java": "package app.fresence.ui.resources;\npublic class Res {}\n",
        }
        run(repo.parent, "init", "-q", str(repo))
        for path, text in sources.items():
            write(repo, path, text)
        run(repo, "add", "-A")
        classes = base / "classes"
        subprocess.run([JAVAC, "-d", str(classes), *[str(repo / p) for p in sources]], check=True)
        logs, results = base / "logs", base / "xml"
        logs.mkdir()
        results.mkdir()
        write(logs, "load-1.log", "".join(
            f"[0.1s][info][class,load] {name} source: file:{classes}/\n"
            for name in ("java.lang.String", "app.fresence.ui.Helper", "app.fresence.ui.FooTest", "app.fresence.ui.resources.Res")))
        write(results, "TEST-app.fresence.ui.FooTest.xml",
              '<testsuite><testcase classname="app.fresence.ui.FooTest" name="a" time="1.5"/>'
              '<testcase classname="app.fresence.ui.FooTest" name="b" time="0.5"/></testsuite>')
        out = base / "nested"
        impact_map.record(str(logs), str(results), "abc1234", str(repo), str(out), now=42)
        data = json.loads((out / "ui-jvmTest-abc1234.json").read_text())
        self.assertEqual(data["commit"], "abc1234")
        self.assertEqual(data["recorded"], 42)
        self.assertEqual(data["classes"]["app.fresence.ui.FooTest"]["seconds"], 2.0)
        self.assertEqual(data["classes"]["app.fresence.ui.FooTest"]["files"], [
            "client/testing/watchdog/src/main/java/app/fresence/ui/Helper.java",
            "client/ui/screens/src/commonMain/composeResources/",
            "client/ui/screens/src/commonMain/java/app/fresence/ui/resources/Res.java",
            "client/ui/screens/src/jvmTest/java/app/fresence/ui/FooTest.java",
        ])
        self.assertEqual(os.listdir(out), ["ui-jvmTest-abc1234.json"])

    def recorded_files(self, loaded, extra_sources=None, extra_dirs=()):
        """Records one FooTest that loaded the classes of loaded (name -> java source) and returns its map files."""
        base = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, base)
        repo = base / "repo"
        sources = {"client/ui/screens/src/jvmTest/java/app/fresence/ui/FooTest.java": "package app.fresence.ui;\npublic class FooTest {}\n"}
        for name, text in loaded.items():
            package = name.split(".")[2]
            sources[MODULE_DIRS[impact_map.RESOURCE_PACKAGE_MODULES.get(package, package)] + "/src/commonMain/java/" + name.replace(".", "/") + ".java"] = text
        run(repo.parent, "init", "-q", str(repo))
        for path, text in sources.items():
            write(repo, path, text)
        for directory in extra_dirs:
            write(repo, directory + "x.txt", "x")
        run(repo, "add", "-A")
        classes = base / "classes"
        subprocess.run([JAVAC, "-d", str(classes), *[str(repo / p) for p in sources]], check=True)
        logs, results = base / "logs", base / "xml"
        logs.mkdir()
        results.mkdir()
        names = ["app.fresence.ui.FooTest", *loaded]
        write(logs, "load-1.log", "".join(f"[0.1s][info][class,load] {n} source: file:{classes}/\n" for n in names))
        write(results, "TEST-app.fresence.ui.FooTest.xml", '<testsuite><testcase classname="app.fresence.ui.FooTest" name="a" time="1"/></testsuite>')
        impact_map.record(str(logs), str(results), "abc1234", str(repo), str(base / "maps"), now=42)
        return json.loads((base / "maps/ui-jvmTest-abc1234.json").read_text())["classes"]["app.fresence.ui.FooTest"]["files"]

    @unittest.skipUnless(JAVAC, "javac is needed to build class files")
    def test_a_loaded_string_or_font_accessor_makes_the_test_a_user_of_that_modules_composeResources(self):
        files = self.recorded_files(
            {"app.fresence.ui.resources.String0_commonMainKt": "package app.fresence.ui.resources;\npublic class String0_commonMainKt {}\n",
             "app.fresence.uikit.resources.Font0": "package app.fresence.uikit.resources;\npublic class Font0 {}\n"},
            extra_dirs=("client/ui/design/src/commonMain/composeResources/values/",))
        self.assertIn("client/ui/screens/src/commonMain/composeResources/", files)
        self.assertIn("client/ui/design/src/commonMain/composeResources/", files)

    @unittest.skipUnless(JAVAC, "javac is needed to build class files")
    def test_a_loaded_class_that_cannot_be_read_fails_the_record_with_nothing_written(self):
        base = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, base)
        (base / "client").mkdir()
        run(base, "init", "-q")
        write(base / "logs", "load-1.log", f"[0.1s][info][class,load] app.fresence.ui.FooTest source: file:{base}/classes/\n")
        write(base / "xml", "TEST-x.xml", '<testsuite><testcase classname="app.fresence.ui.FooTest" name="t" time="1"/></testsuite>')
        with self.assertRaises(SystemExit) as raised:
            impact_map.record(str(base / "logs"), str(base / "xml"), "abc", str(base), str(base / "maps"))
        self.assertIn("cannot read the class app.fresence.ui.FooTest", str(raised.exception))
        self.assertFalse((base / "maps").exists())

    @unittest.skipUnless(JAVAC, "javac is needed to build class files")
    def test_a_digest_of_the_logs_records_the_same_map_as_the_logs_and_a_restarted_run_adds_a_superset(self):
        base = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, base)
        repo = base / "repo"
        sources = {
            "client/testing/watchdog/src/main/java/app/fresence/ui/Helper.java": "package app.fresence.ui;\npublic class Helper {}\n",
            "client/ui/screens/src/jvmTest/java/app/fresence/ui/FooTest.java": "package app.fresence.ui;\npublic class FooTest { Helper h; }\n",
        }
        run(repo.parent, "init", "-q", str(repo))
        for path, text in sources.items():
            write(repo, path, text)
        run(repo, "add", "-A")
        classes = base / "classes"
        subprocess.run([JAVAC, "-d", str(classes), *[str(repo / p) for p in sources]], check=True)
        line = "[0.1s][info][class,load] {} source: file:%s/\n" % classes
        for name in ("raw", "digested"):
            write(base / name, "load-1.log", line.format("app.fresence.ui.FooTest"))
            write(base / name, "load-2.log", line.format("app.fresence.ui.FooTest") + line.format("app.fresence.ui.Helper") + "[0.2s][info][class,loa")
            write(base / name, "xml/TEST-x.xml", '<testsuite><testcase classname="app.fresence.ui.FooTest" name="a" time="1"/></testsuite>')
        self.assertEqual(impact_map.digest(str(base / "digested")), 2)
        self.assertEqual(sorted(p.name for p in (base / "digested").glob("load-*")), ["load-1.json", "load-2.json"])
        for name in ("raw", "digested"):
            impact_map.record(str(base / name), str(base / name / "xml"), "abc", str(repo), str(base / "maps" / name), now=42)
        read = lambda name: json.loads((base / "maps" / name / "ui-jvmTest-abc.json").read_text())
        self.assertEqual(read("digested"), read("raw"))
        self.assertEqual(read("raw")["classes"]["app.fresence.ui.FooTest"]["files"], [
            "client/testing/watchdog/src/main/java/app/fresence/ui/Helper.java",
            "client/ui/screens/src/jvmTest/java/app/fresence/ui/FooTest.java",
        ])

    @unittest.skipUnless(JAVAC, "javac is needed to build class files")
    def test_a_recording_cut_after_two_classes_and_resumed_records_the_map_of_an_uncut_run(self):
        base = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, base)
        repo = base / "repo"
        names = ("AaTest", "BbTest", "CcTest")
        sources = {f"client/ui/screens/src/jvmTest/java/app/fresence/ui/{n}.java": f"package app.fresence.ui;\npublic class {n} {{}}\n" for n in names}
        run(repo.parent, "init", "-q", str(repo))
        for path, text in sources.items():
            write(repo, path, text)
        run(repo, "add", "-A")
        classes = base / "classes"
        subprocess.run([JAVAC, "-d", str(classes), *[str(repo / p) for p in sources]], check=True)
        case = '<testcase classname="app.fresence.ui.{}" name="a" time="{}"/>'
        times = {"AaTest": 1.0, "BbTest": 2.0, "CcTest": 4.0}
        for run_name in ("uncut", "cut"):
            for i, name in enumerate(names):
                write(base / run_name, f"load-{i}.log", f"[0.1s][info][class,load] app.fresence.ui.{name} source: file:{classes}/\n")
        write(base / "uncut", "xml/TEST-all.xml", "<testsuite>" + "".join(case.format(n, t) for n, t in times.items()) +
              '<testcase classname="app.fresence.ui.BbTest" name="b" time="0"><failure/></testcase></testsuite>')
        write(base / "cut", "done.tsv", "app.fresence.ui.AaTest\t1.0\t0\napp.fresence.ui.BbTest\t2.0\t1\n")
        write(base / "cut", "xml/TEST-rest.xml", "<testsuite>" + case.format("CcTest", 4.0) + "</testsuite>")
        for run_name in ("uncut", "cut"):
            impact_map.record(str(base / run_name), str(base / run_name / "xml"), "abc", str(repo), str(base / "maps" / run_name), now=42)
        read = lambda name: json.loads((base / "maps" / name / "ui-jvmTest-abc.json").read_text())
        self.assertEqual(read("cut"), read("uncut"))
        self.assertEqual(sorted(read("cut")["classes"]), [f"app.fresence.ui.{n}" for n in names])
        self.assertTrue(read("cut")["classes"]["app.fresence.ui.BbTest"]["failed"])

    def cut_recording(self, names=("AaTest", "BbTest", "CcTest"), finished=("AaTest", "BbTest")):
        """A repo with one test class per name, and a kept dir holding what a recording cut after the finished classes left."""
        base = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, base)
        repo = base / "repo"
        run(repo.parent, "init", "-q", str(repo))
        sources = {f"client/ui/screens/src/jvmTest/java/app/fresence/ui/{n}.java": f"package app.fresence.ui;\npublic class {n} {{}}\n" for n in names}
        for path, text in sources.items():
            write(repo, path, text)
        write(repo, "notes/a.md", "a\n")
        first = commit(repo)
        classes = base / "classes"
        if JAVAC:
            subprocess.run([JAVAC, "-d", str(classes), *[str(repo / p) for p in sources]], check=True)
        line = "[0.1s][info][class,load] app.fresence.ui.{} source: file:%s/\n" % classes
        kept = base / "kept"
        write(kept, impact_map.RESUME_COMMIT, first + "\n")
        write(kept, "done.tsv", "".join(f"app.fresence.ui.{n}\t{i + 1}.0\t0\n" for i, n in enumerate(finished)))
        for i, name in enumerate(finished):
            write(kept, f"load-{i}.log", line.format(name))
        return base, repo, kept, first, line

    @unittest.skipUnless(JAVAC, "javac is needed to build class files")
    def test_a_recording_cut_by_the_run_limit_and_resumed_at_a_docs_only_descendant_writes_the_map_of_an_uncut_one(self):
        base, repo, kept, first, line = self.cut_recording()
        write(repo, "notes/a.md", "b\n")
        head = commit(repo)
        self.assertIn("resuming", impact_map.resume_logs(str(kept), head, str(repo)))
        self.assertEqual(sorted(impact_map.read_done(str(kept))), ["app.fresence.ui.AaTest", "app.fresence.ui.BbTest"])
        write(kept, "load-2.log", line.format("CcTest"))
        write(kept, "results/TEST-rest.xml", '<testsuite><testcase classname="app.fresence.ui.CcTest" name="a" time="3.0"/></testsuite>')
        impact_map.record(str(kept), str(kept / "results"), head, str(repo), str(base / "maps" / "resumed"), now=42, clear_logs=True)
        uncut = base / "uncut"
        for i, name in enumerate(("AaTest", "BbTest", "CcTest")):
            write(uncut, f"load-{i}.log", line.format(name))
        write(uncut, "xml/TEST-all.xml", "<testsuite>" + "".join(
            f'<testcase classname="app.fresence.ui.{n}" name="a" time="{t}"/>' for n, t in (("AaTest", 1.0), ("BbTest", 2.0), ("CcTest", 3.0))) + "</testsuite>")
        impact_map.record(str(uncut), str(uncut / "xml"), head, str(repo), str(base / "maps" / "uncut"), now=42)
        read = lambda name: json.loads((base / "maps" / name / f"ui-jvmTest-{head}.json").read_text())
        self.assertEqual(read("resumed"), read("uncut"))
        self.assertFalse(kept.exists())

    def test_kept_progress_is_discarded_when_a_test_or_source_file_moved_since_the_cut(self):
        for moved in ("client/ui/screens/src/commonMain/kotlin/A.kt", "client/ui/screens/src/jvmTest/java/app/fresence/ui/CcTest.java", "server/main.go", "tools/run/server/x.sh", "build.gradle.kts"):
            with self.subTest(moved=moved):
                base, repo, kept, first, line = self.cut_recording()
                write(repo, moved, "changed\n")
                head = commit(repo)
                self.assertIn("from scratch", impact_map.resume_logs(str(kept), head, str(repo)))
                self.assertEqual(os.listdir(kept), [impact_map.RESUME_COMMIT])
                self.assertEqual((kept / impact_map.RESUME_COMMIT).read_text().strip(), head)

    def test_kept_progress_survives_a_change_of_dev_tools_and_docs_and_dies_with_a_commit_the_repo_lacks(self):
        base, repo, kept, first, line = self.cut_recording()
        write(repo, "tools/build/gradle", "x\n")
        write(repo, "docs/x.md", "x\n")
        write(repo, "client/ui/screens/README.md", "x\n")
        head = commit(repo)
        self.assertIn("resuming", impact_map.resume_logs(str(kept), head, str(repo)))
        self.assertTrue((kept / "done.tsv").exists())
        write(kept, impact_map.RESUME_COMMIT, "f" * 40 + "\n")
        self.assertIn("from scratch", impact_map.resume_logs(str(kept), head, str(repo)))
        self.assertFalse((kept / "done.tsv").exists())

    def test_a_kept_dir_without_finished_classes_starts_from_scratch_and_a_resume_at_the_same_commit_keeps_it(self):
        base, repo, kept, first, line = self.cut_recording(finished=())
        self.assertIn("from scratch", impact_map.resume_logs(str(kept), first, str(repo)))
        base, repo, kept, first, line = self.cut_recording()
        self.assertIn("2 classes finished", impact_map.resume_logs(str(kept), first, str(repo)))

    def test_a_torn_done_line_of_a_killed_run_is_dropped_and_no_done_file_is_empty(self):
        base = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, base)
        write(base, "done.tsv", "a.FooTest\t9.0\t1\nbroken line\na.BarTest\tx\t0\n")
        self.assertEqual(impact_map.read_done(str(base)), {"a.FooTest": (9.0, True)})
        self.assertEqual(impact_map.read_done(str(base / "none")), {})

    @unittest.skipUnless(JAVAC, "javac is needed to build class files")
    def test_digesting_a_log_whose_class_cannot_be_read_stops_and_leaves_the_log(self):
        base = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, base)
        write(base / "logs", "load-1.log", f"[0.1s][info][class,load] app.fresence.ui.FooTest source: file:{base}/classes/\n")
        with self.assertRaises(SystemExit):
            impact_map.digest(str(base / "logs"))
        self.assertEqual(os.listdir(base / "logs"), ["load-1.log"])

    def test_only_the_eight_newest_maps_stay(self):
        base = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, base)
        (base / "client").mkdir()
        run(base, "init", "-q")
        write(base / "logs", "load-1.log", "[0.1s][info][class,load] app.fresence.ui.FooTest source: __JVM_LookupDefineClass__\n")
        write(base / "xml", "TEST-x.xml", '<testsuite><testcase classname="app.fresence.ui.FooTest" name="t" time="1"/></testsuite>')
        for i in range(10):
            impact_map.record(str(base / "logs"), str(base / "xml"), f"c{i}", str(base), str(base / "maps"), now=100 + i)
        self.assertEqual(sorted(os.listdir(base / "maps")), [f"ui-jvmTest-c{i}.json" for i in range(2, 10)])

    def test_failing_classes_are_marked_in_the_map_and_one_without_a_load_log_does_not_block_it(self):
        base = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, base)
        (base / "client").mkdir()
        run(base, "init", "-q")
        write(base / "logs", "load-1.log", "[0.1s][info][class,load] app.fresence.ui.Fails source: __JVM_LookupDefineClass__\n"
                                           "[0.1s][info][class,load] app.fresence.ui.Passes source: __JVM_LookupDefineClass__\n")
        write(base / "xml", "TEST-x.xml", '<testsuite><testcase classname="app.fresence.ui.Passes" name="t" time="1"/>'
                                          '<testcase classname="app.fresence.ui.Fails" name="t" time="2"><failure message="x"/></testcase>'
                                          '<testcase classname="app.fresence.ui.Crashed" name="t" time="0"><error message="y"/></testcase></testsuite>')
        impact_map.record(str(base / "logs"), str(base / "xml"), "abc", str(base), str(base / "maps"), now=42)
        classes = json.loads((base / "maps/ui-jvmTest-abc.json").read_text())["classes"]
        self.assertEqual({n: e.get("failed", False) for n, e in classes.items()}, {"app.fresence.ui.Passes": False, "app.fresence.ui.Fails": True, "app.fresence.ui.Crashed": True})
        self.assertEqual(classes["app.fresence.ui.Crashed"]["files"], [])

    def test_a_test_class_without_a_load_log_writes_no_map(self):
        base = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, base)
        (base / "client").mkdir()
        (base / "logs").mkdir()
        (base / "xml").mkdir()
        write(base / "xml", "TEST-x.xml", '<testsuite><testcase classname="a.B" name="t" time="1"/></testsuite>')
        run(base, "init", "-q")
        with self.assertRaises(SystemExit):
            impact_map.record(str(base / "logs"), str(base / "xml"), "abc", str(base), str(base / "maps"))
        self.assertFalse((base / "maps").exists())


UI = ":screens:jvmTest"


class StoreCase(unittest.TestCase):
    def setUp(self):
        self.repo = Repo(self)
        self.store = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.store)
        self.xml = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.xml)

    def key(self, name):
        data, _ = impact_map.load_map(str(self.repo.map_dir), str(self.repo.root))
        return impact_map.KeyContext(str(self.repo.root), data, 7200).keys([f"app.fresence.ui.{name}"]).get(f"app.fresence.ui.{name}")

    def junit(self, name, cases):
        body = "".join(f'<testcase classname="app.fresence.ui.{name}" name="{case}" time="0.5">{inner}</testcase>' for case, inner in cases)
        path = self.xml / "screens" / "test-results" / "jvmTest" / f"TEST-app.fresence.ui.{name}-{len(list(self.xml.rglob('*.xml')))}.xml"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f"<testsuite>{body}</testsuite>")

    def ran(self, *args, status=0, tree=None):
        return impact_map.store_results(str(self.repo.map_dir), str(self.repo.root), str(self.store), [str(self.xml)], 0,
                                        tree or impact_map.tree_hash(str(self.repo.root)), status, "r1", "local", list(args),
                                        now=7200, environ={})

    def answer(self, *args):
        return impact_map.answer(str(self.repo.map_dir), str(self.repo.root), str(self.store), list(args), now=7200, environ={})

    def stored(self):
        return {p.parent.name.rsplit(".", 1)[1] for p in self.store.rglob("*.json")}


class StoreTest(StoreCase):
    def test_a_second_run_of_a_green_class_on_the_same_inputs_comes_from_the_store_without_its_task(self):
        self.junit("ATest", [("one", "")])
        self.ran(UI, "--tests", "app.fresence.ui.ATest")
        out, reds, note = self.answer(UI, "--tests", "*ATest")
        self.assertEqual(([], []), (out, reds))
        self.assertIn("1 green", note)

    def test_a_second_run_with_the_filter_dev_gradle_is_called_with_on_an_unchanged_tree_starts_no_gradle_task(self):
        self.junit("ATest", [("one", "")])
        self.ran(UI, "--tests", "*ATest*")
        for pattern in ("*ATest*", "*ATest", "ATest*", "app.fresence.ui.ATest"):
            with self.subTest(pattern):
                out, reds, note = self.answer(UI, "--tests", pattern)
                self.assertEqual(([], []), (out, reds))
                self.assertIn("1 green", note)

    def test_a_new_test_file_of_another_class_does_not_stop_a_stored_class_from_answering(self):
        self.junit("ATest", [("one", "")])
        self.ran(UI, "--tests", "*ATest*")
        write(self.repo.root, f"{TESTS}/NewTest.kt", PKG + "class NewTest\n")
        out, _, note = self.answer(UI, "--tests", "*ATest*")
        self.assertEqual([], out)
        self.assertIn("1 green", note)

    def test_a_new_test_file_the_filter_reaches_is_not_answered_from_the_store(self):
        self.junit("ATest", [("one", "")])
        self.ran(UI, "--tests", "*ATest*")
        write(self.repo.root, f"{TESTS}/AnotherATest.kt", PKG + "class AnotherATest\n")
        args = [UI, "--tests", "*ATest*"]
        out, _, _ = self.answer(*args)
        self.assertEqual(args, out[:3])

    def test_a_map_naming_files_a_rename_took_away_does_not_answer_after_an_edit(self):
        classes = dict(self.repo.classes)
        atest = classes["app.fresence.ui.ATest"]
        classes["app.fresence.ui.ATest"] = {**atest, "files": [f"app/{p}" for p in atest["files"]]}
        self.repo.write_map(self.repo.sha, classes)
        self.junit("ATest", [("one", "")])
        self.ran(UI, "--tests", "*ATest*")
        self.repo.edit(f"{KT}/A.kt")
        args = [UI, "--tests", "*ATest*"]
        self.assertEqual((args, [], None), self.answer(*args))

    def test_a_comment_only_edit_of_a_file_the_class_does_not_load_is_still_a_hit(self):
        self.junit("ATest", [("one", "")])
        self.ran(UI, "--tests", "*ATest*")
        self.repo.edit(f"{KT}/C.kt", "// only a comment\n")
        out, _, note = self.answer(UI, "--tests", "*ATest*")
        self.assertEqual([], out)
        self.assertIn("1 green", note)

    def test_an_edit_of_a_file_the_class_loads_is_a_miss_and_the_class_runs(self):
        self.junit("ATest", [("one", "")])
        self.ran(UI, "--tests", "*ATest*")
        self.repo.edit(f"{KT}/A.kt")
        args = [UI, "--tests", "*ATest*"]
        self.assertEqual((args, [], None), self.answer(*args))

    def test_a_filter_naming_a_stored_and_a_missing_class_runs_only_the_missing_one(self):
        self.junit("ATest", [("one", "")])
        self.ran(UI, "--tests", "*ATest*")
        self.repo.edit(f"{KT}/B.kt")
        out, _, _ = self.answer(UI, "--tests", "*ATest*", "--tests", "*BTest*")
        self.assertEqual([UI, "--tests", "*BTest*"], out)

    def test_a_stored_red_stays_a_failure_with_its_case(self):
        self.junit("ATest", [("one", '<failure message="boom"/>')])
        self.ran(UI, "--tests", "app.fresence.ui.ATest", status=1)
        _, reds, _ = self.answer(UI, "--tests", "app.fresence.ui.ATest")
        self.assertEqual([("ATest[jvm] > one FAILED", "boom")], reds)

    def test_a_stored_red_of_a_class_the_run_already_leaves_out_is_not_answered(self):
        self.junit("ATest", [("one", '<failure message="boom"/>')])
        self.ran(UI, status=1)
        args = (UI, "-Dfresence.skipTests=ATest")
        self.assertEqual((list(args), [], None), self.answer(*args))

    def test_a_class_beside_a_stored_one_still_runs_and_the_stored_one_is_skipped(self):
        self.junit("ATest", [("one", "")])
        self.ran(UI)
        out, _, _ = self.answer(UI)
        self.assertEqual([UI, "-Dfresence.skipTests=ATest"], out)

    def test_an_edit_of_a_loaded_file_changes_the_key_and_an_unrelated_test_file_does_not(self):
        before = self.key("ATest")
        self.repo.edit(f"{TESTS}/BTest.kt")
        commit(self.repo.root)
        self.assertEqual(before, self.key("ATest"))
        self.repo.edit(f"{KT}/A.kt")
        self.assertNotEqual(before, self.key("ATest"))

    def test_a_const_the_compiler_copied_in_changes_the_key_of_its_user(self):
        before = self.key("UserTest")
        write(self.repo.root, f"{KT}/Consts.kt", PKG + "const val LIMIT = 4\n")
        self.assertNotEqual(before, self.key("UserTest"))

    def test_once_a_loaded_file_drifted_an_edit_of_a_file_the_class_cannot_reach_keeps_its_key(self):
        self.repo.edit(f"{KT}/A.kt")
        before = self.key("ATest")
        self.repo.edit(f"{KT}/B.kt")
        self.assertEqual(before, self.key("ATest"))

    def test_once_a_loaded_file_drifted_an_edit_of_a_file_it_names_now_changes_the_key(self):
        write(self.repo.root, f"{KT}/A.kt", PKG + "fun a() = c()\n")
        before = self.key("ATest")
        self.repo.edit(f"{KT}/C.kt")
        self.assertNotEqual(before, self.key("ATest"))

    def test_once_a_loaded_file_drifted_an_edit_of_a_file_named_by_what_it_reaches_changes_the_key(self):
        write(self.repo.root, f"{KT}/A.kt", PKG + "fun a() = b()\n")
        write(self.repo.root, f"{KT}/B.kt", PKG + "fun b() = c()\n")
        commit(self.repo.root)
        self.repo.edit(f"{KT}/A.kt")
        before = self.key("ATest")
        self.repo.edit(f"{KT}/C.kt")
        self.assertNotEqual(before, self.key("ATest"))

    def test_once_a_loaded_file_drifted_an_app_file_that_is_no_source_changes_the_key(self):
        self.repo.edit(f"{KT}/A.kt")
        before = self.key("ATest")
        write(self.repo.root, "client/ui/card/src/commonMain/composeResources/values/strings.xml", "<resources/>\n")
        self.assertNotEqual(before, self.key("ATest"))

    def test_a_corrupt_or_foreign_key_index_is_rebuilt_and_gives_the_same_key(self):
        before = self.key("UserTest")
        index = Path(run(self.repo.root, "rev-parse", "--absolute-git-dir")) / impact_map.INDEX_FILE
        for text in ("{not json", json.dumps({"version": "other", "decls": "", "files": {}}), "[]"):
            with self.subTest(text):
                index.write_text(text)
                self.assertEqual(before, self.key("UserTest"))

    def test_an_edit_of_an_indexed_source_is_seen_by_the_next_context(self):
        consts, user = self.repo.root / f"{KT}/Consts.kt", self.repo.root / f"{KT}/User.kt"
        for path in self.repo.root.rglob("*.kt"):
            os.utime(path, (1000, 1000))
        before = self.key("UserTest")
        self.assertTrue(list(Path(run(self.repo.root, "rev-parse", "--absolute-git-dir")).glob("fresence-key-index*")))
        self.assertEqual(before, self.key("UserTest"))
        consts.write_text(PKG + "const val LIMIT = 3\nconst val MORE = 5\n")
        os.utime(consts, (2000, 2000))
        self.assertNotEqual(before, self.key("UserTest"))
        user.write_text(PKG + "fun user() = LIMIT + MORE\n")
        os.utime(user, (2000, 2000))
        again = self.key("UserTest")
        consts.write_text(PKG + "const val LIMIT = 3\nconst val MORE = 6\n")
        os.utime(consts, (3000, 3000))
        self.assertNotEqual(again, self.key("UserTest"))

    def test_a_map_far_behind_the_tree_is_named_in_a_note_and_a_fresh_one_is_not(self):
        args = (str(self.repo.map_dir), str(self.repo.root))
        self.assertIsNone(impact_map.stale_map_note(*args, now=7200))
        self.repo.edit(f"{KT}/C.kt")
        self.repo.edit(f"{KT}/A.kt")
        with mock.patch.object(impact_map, "STALE_MAP_FILES", 2):
            note = impact_map.stale_map_note(*args, now=7200)
        self.assertIn("2 files changed since", note)
        self.assertIn("tools/test/verify --record-impact", note)

    def test_a_class_the_map_does_not_know_has_no_key_and_is_not_stored(self):
        write(self.repo.root, f"{TESTS}/NewTest.kt", PKG + "class NewTest\n")
        self.junit("NewTest", [("one", "")])
        self.ran(UI)
        self.assertIsNone(self.key("NewTest"))
        self.assertEqual(set(), self.stored())

    def test_an_unknown_property_or_a_jvm_option_in_the_environment_uses_no_store(self):
        self.junit("ATest", [("one", "")])
        self.ran(UI, "-Dtwitchy.seed=7")
        self.assertEqual(set(), self.stored())
        self.ran(UI)
        self.assertEqual((["-Pfoo=1", UI], [], None), self.answer("-Pfoo=1", UI))
        self.assertFalse(impact_map.args_storable([UI], {"JAVA_TOOL_OPTIONS": "-Djava.io.tmpdir=/t -Dx=1"}))

    def test_the_temp_dir_dev_gradle_gives_the_jvm_keeps_the_store(self):
        self.assertTrue(impact_map.args_storable([UI], {"JAVA_TOOL_OPTIONS": "-Djava.io.tmpdir=/var/tmp/fg -Dskiko.data.path=/s"}))

    def test_a_tree_that_moved_during_the_run_stores_nothing(self):
        self.junit("ATest", [("one", "")])
        self.assertIn("tree changed", self.ran(UI, tree="0" * 40))
        self.assertEqual(set(), self.stored())

    def test_a_method_filter_gives_its_class_no_verdict(self):
        self.junit("ATest", [("one", "")])
        self.ran(UI, "--tests", "app.fresence.ui.ATest.one")
        args = [UI, "--tests", "*ATest*"]
        self.assertEqual((args, [], None), self.answer(*args))

    def record(self, name):
        return json.loads(next((self.store / impact_map.STORE_DIR / f"app.fresence.ui.{name}").glob("*.json")).read_text())

    def test_a_red_fail_fast_run_leaves_a_class_it_passed_partial_and_the_next_run_skips_all_but_one_of_its_methods(self):
        self.junit("ATest", [("one", ""), ("two[jvm]", ""), ("three", "")])
        self.junit("BTest", [("b", '<failure message="boom"/>')])
        self.ran(UI, "-Dfresence.failFast=1", status=1)
        self.assertEqual("partial", self.record("ATest")["result"])
        out, reds, note = self.answer(UI)
        self.assertEqual([("BTest[jvm] > b FAILED", "boom")], reds)
        self.assertIn("-Dfresence.skipTests=BTest,ATest#three,ATest#two", out)
        self.assertIn("2 passed methods of 1 partly run classes", note)

    def test_the_run_of_the_methods_a_partial_record_lacks_completes_it_into_a_green(self):
        self.junit("ATest", [("one", ""), ("two", ""), ("three", "")])
        self.ran(UI, "-Dfresence.failFast=1", status=1)
        shutil.rmtree(self.xml)
        self.junit("ATest", [("one", ""), ("four", "")])
        self.ran(UI, "-Dfresence.skipTests=ATest#three,ATest#two")
        self.assertEqual("pass", self.record("ATest")["result"])
        self.assertEqual([], self.answer(UI, "--tests", "*ATest*")[0])

    def test_a_skip_unit_the_record_does_not_hold_as_passed_keeps_the_class_partial(self):
        self.junit("ATest", [("one", ""), ("two", "")])
        self.ran(UI, "-Dfresence.failFast=1", status=1)
        shutil.rmtree(self.xml)
        self.junit("ATest", [("one", "")])
        self.ran(UI, "-Dfresence.skipTests=ATest#two,ATest#other")
        self.assertEqual("partial", self.record("ATest")["result"])
        args = [UI, "--tests", "*ATest*"]
        self.assertEqual(args, self.answer(*args)[0][:3])

    def test_a_partial_run_never_replaces_a_stored_red_or_green(self):
        for inner, result in (('<failure message="boom"/>', "fail"), ("", "pass")):
            with self.subTest(result):
                shutil.rmtree(self.store)
                shutil.rmtree(self.xml)
                self.junit("ATest", [("one", inner), ("two", "")])
                self.ran(UI, status=1 if inner else 0)
                shutil.rmtree(self.xml)
                self.junit("ATest", [("two", "")])
                self.ran(UI, "--tests", "app.fresence.ui.ATest.two")
                self.assertEqual(result, self.record("ATest")["result"])

    def test_a_class_a_shard_splits_by_method_or_a_direct_filter_is_never_green_from_one_run(self):
        write(self.repo.root, impact_map.SHARD_METHODS, "app.fresence.ui.ATest#one\t30\n")
        for args in (["-PtestShard=1/2"], ["-Dfresence.tests=:screens:jvmTest=ATest.one"]):
            with self.subTest(args[0]):
                shutil.rmtree(self.store, ignore_errors=True)
                self.junit("ATest", [("one", "")])
                self.ran(UI, *args)
                self.assertEqual("partial", self.record("ATest")["result"])

    def test_a_partial_record_of_older_inputs_skips_no_method(self):
        self.junit("ATest", [("one", ""), ("two", "")])
        self.ran(UI, "-Dfresence.failFast=1", status=1)
        self.repo.edit(f"{KT}/A.kt")
        args = [UI, "--tests", "*ATest*"]
        self.assertEqual((args, [], None), self.answer(*args))

    def test_a_simple_name_two_packages_share_gets_no_method_skips(self):
        found = {"app.fresence.ui.ATest": "k"}
        self.junit("ATest", [("one", ""), ("two", "")])
        self.ran(UI, "-Dfresence.failFast=1", status=1)
        key = self.key("ATest")
        self.assertEqual(["ATest#two"], impact_map.resumed_methods(str(self.store), {"app.fresence.ui.ATest": key}, set(found), set(found)))
        self.assertEqual([], impact_map.resumed_methods(str(self.store), {"app.fresence.ui.ATest": key}, set(found), {*found, "b.ATest"}))

    def test_a_case_that_failed_and_then_passed_is_flaky_and_not_stored(self):
        self.junit("ATest", [("one", '<failure message="boom"/>')])
        self.junit("ATest", [("one", "")])
        self.ran(UI)
        self.assertEqual(set(), self.stored())

    def test_a_simple_name_two_packages_share_is_not_skipped_for_one_of_them(self):
        found = {"a.XTest": {"result": "pass"}}
        self.assertEqual([], impact_map.skippable(found, found, {"a.XTest": {}, "b.XTest": {}}, set()))

    def test_select_leaves_out_greens_of_the_store_and_counts_them(self):
        self.repo.edit(f"{KT}/A.kt")
        self.junit("ATest", [("one", "")])
        self.ran(UI)
        plan = self.repo.select(store=str(self.store))
        self.assertNotIn("ATest", self.repo.short(plan))
        self.assertIn("SlowMatrixTest", self.repo.short(plan))
        self.assertIn("1 green from store", plan.message())

    def with_readers(self):
        classes = dict(self.repo.classes)
        for name in ("KeyboardRulesTest", "TreeReaderTest", "ProtoReaderTest", "CasesReaderTest"):
            classes[f"app.fresence.ui.{name}"] = {"seconds": 5, "files": [f"{TESTS}/{name}.kt"]}
        self.repo.write_map(self.repo.sha, classes)

    def test_an_edit_of_the_weights_the_quarantine_list_or_the_native_tree_changes_the_key_of_no_class_that_reads_no_tree(self):
        for path in ("client/ui/screens/test-weights.tsv", "client/flaky-quarantine.txt", "client/ui/screens/test-weights.methods.tsv", "client/engine/core/native/Cargo.toml"):
            with self.subTest(path):
                other = self.key("ATest")
                self.repo.edit(path, "x\t1\n")
                self.assertEqual(other, self.key("ATest"))

    def test_a_test_source_that_names_a_repo_path_is_keyed_on_the_whole_tree(self):
        self.with_readers()
        before = {n: self.key(n) for n in ("TreeReaderTest", "ProtoReaderTest", "ATest")}
        write(self.repo.root, "docs/page.txt", "x\n")
        self.assertNotEqual(before["TreeReaderTest"], self.key("TreeReaderTest"))
        self.assertNotEqual(before["ProtoReaderTest"], self.key("ProtoReaderTest"))
        self.assertEqual(before["ATest"], self.key("ATest"))

    def test_the_protocol_cases_a_test_reads_are_a_build_input_and_not_the_tree(self):
        self.with_readers()
        before = self.key("CasesReaderTest")
        write(self.repo.root, "docs/page.txt", "x\n")
        self.assertEqual(before, self.key("CasesReaderTest"))
        self.repo.edit("protocol/tests/cases/tile.json", " ")
        self.assertNotEqual(before, self.key("CasesReaderTest"))

    def test_a_ui_test_source_reading_a_relative_repo_path_is_a_tree_reader(self):
        relative = re.compile(r'(?:File|Path\.of|Paths\.get)\("(?:\.\./|src/|app/)')
        outputs = re.compile(r'"(?:\.\./)+(?:unsynced/|protocol/tests/cases)')
        readers = [p for p in sorted((REPO / "client/ui/screens/src").glob("*Test/kotlin/**/*.kt"))
                   if relative.search(p.read_text()) and not outputs.search(p.read_text())]
        self.assertTrue(readers)
        for path in readers:
            with self.subTest(path.name):
                self.assertTrue(impact_map.reads_tree(path.read_text()))


CARD, ROOM, REST, PARTS = ":screens:jvmTestCard", ":screens:jvmTestRoom", ":screens:jvmTestRest", ":screens:jvmTestParts"


class StorePartsTest(StoreCase):
    """ATest is the one class of the Card part here; every other class of the fixture is in Rest."""

    def setUp(self):
        super().setUp()
        patch = mock.patch.dict(impact_map.build_digest.UI_PART_PATTERNS, {CARD: ("app.fresence.ui.ATest",)})
        patch.start()
        self.addCleanup(patch.stop)

    def both(self):
        self.junit("ATest", [("one", "")])
        self.junit("BTest", [("one", '<failure message="boom"/>')])
        self.ran(UI, status=1)

    def test_a_part_run_is_answered_from_what_the_whole_task_stored_and_only_for_its_own_classes(self):
        self.both()
        out, reds, note = self.answer(CARD)
        self.assertEqual(([CARD, "-Dfresence.skipTests=ATest"], []), (out, reds))
        self.assertIn("1 :screens:jvmTest classes, 1 green, 0 red", note)

    def test_a_stored_red_of_another_part_does_not_fail_a_part_run(self):
        self.both()
        _, reds, _ = self.answer(CARD)
        self.assertEqual([], reds)
        _, reds, note = self.answer(REST)
        self.assertEqual([("BTest[jvm] > one FAILED", "boom")], reds)
        self.assertNotIn("ATest", note)

    def test_a_part_run_stores_its_classes_under_the_keys_the_whole_task_answers_from(self):
        self.junit("ATest", [("one", "")])
        self.ran(CARD)
        self.assertEqual({"ATest"}, self.stored())
        out, _, note = self.answer(UI, "--tests", "*ATest*")
        self.assertEqual([], out)
        self.assertIn("1 green", note)

    def test_a_part_run_stores_no_class_of_another_part_that_left_a_report_in_the_same_build_dir(self):
        self.junit("ATest", [("one", "")])
        self.junit("BTest", [("one", "")])
        self.ran(CARD)
        self.assertEqual({"ATest"}, self.stored())

    def test_a_part_with_a_class_filter_drops_its_task_when_the_store_answers_every_class_it_names(self):
        self.junit("ATest", [("one", "")])
        self.ran(CARD)
        out, _, note = self.answer(CARD, "--tests", "*ATest*")
        self.assertEqual([], out)
        self.assertIn("1 green", note)

    def test_the_umbrella_of_the_parts_is_answered_for_every_class_like_the_whole_task(self):
        self.both()
        out, reds, note = self.answer(PARTS)
        self.assertIn("2 :screens:jvmTest classes, 1 green, 1 red", note)
        self.assertEqual(1, len(reds))
        self.assertEqual(PARTS, out[0])

    def test_a_part_run_is_not_counted_as_a_run_of_the_whole_task_when_the_rest_of_the_set_has_no_result(self):
        self.junit("ATest", [("one", "")])
        self.ran(CARD)
        out, _, note = self.answer(UI)
        self.assertEqual([UI, "-Dfresence.skipTests=ATest"], out)
        self.assertIn("1 :screens:jvmTest classes", note)

    def test_two_part_tasks_with_class_filters_are_left_to_gradle(self):
        self.junit("ATest", [("one", "")])
        self.ran(CARD)
        args = (CARD, "--tests", "*ATest*", REST, "--tests", "*BTest*")
        self.assertEqual((list(args), [], None), self.answer(*args))
        self.assertIsNone(self.ran(*args))

    def test_the_parts_cover_every_class_exactly_once(self):
        names = ["app.fresence.card.tile.XTest", "app.fresence.ui.room.RTest", "app.fresence.ui.editor.sub.ETest",
                 "app.fresence.ui.app.KeyboardRulesTest", "app.fresence.ui.app.KeyboardRulesTest$Inner", "app.fresence.ui.app.OtherTest"]
        tasks = impact_map.build_digest.UI_PART_TASKS
        with mock.patch.dict(impact_map.build_digest.UI_PART_PATTERNS, {CARD: ("app.fresence.card.*",)}):
            owners = {n: [t for t in tasks if impact_map.in_part(t, n)] for n in names}
        self.assertEqual({n: 1 for n in names}, {n: len(o) for n, o in owners.items()})
        self.assertEqual(":screens:jvmTestRest", owners["app.fresence.ui.app.OtherTest"][0])
        self.assertEqual(":screens:jvmTestGuards", owners["app.fresence.ui.app.KeyboardRulesTest$Inner"][0])


class PartTasksTest(unittest.TestCase):
    def kotlin_parts(self):
        text = (REPO / "client/ui/screens/build.gradle.kts").read_text()
        guards = re.search(r"val sourceScanningGuards = listOf\((.*?)\)\.flatMap", text, re.S)[1]
        block = re.search(r"val jvmTestPartPatterns = linkedMapOf\((.*?)\n\)\n", text, re.S)[1]
        return re.findall(r'"([\w.]+)"', guards), {part: re.findall(r'"([\w.*]+)"', body)
                                                    for part, body in re.findall(r'"(\w+)" to (?:listOf\((.*?)\)|sourceScanningGuards)', block, re.S)}

    def test_the_part_patterns_of_the_harness_are_the_ones_the_build_file_declares(self):
        guards, parts = self.kotlin_parts()
        declared = {f":screens:jvmTest{part}": tuple(patterns or guards) for part, patterns in parts.items()}
        self.assertEqual(impact_map.build_digest.UI_PART_PATTERNS, declared)

    def test_the_task_list_of_dev_gradle_is_the_one_the_harness_knows(self):
        script = (REPO / "tools/build/gradle").read_text()
        listed = re.search(r"^STORE_TASKS=\((.*)\)$", script, re.M)[1].split()
        self.assertEqual(list(impact_map.build_digest.STORE_TASKS), listed)

    def test_every_part_and_the_umbrella_count_as_the_whole_task_in_the_records(self):
        for task in impact_map.build_digest.STORE_TASKS:
            self.assertEqual(":screens:jvmTest", impact_map.build_digest.canonical_task(task))
        self.assertEqual(":core:test", impact_map.build_digest.canonical_task(":core:test"))


CATALOG_TOML = """[versions]
okio = "1"
kotlin = "2"
[libraries]
okio = { module = "x:okio", version.ref = "okio" }
coil-compose = { module = "x:coil", version = "3" }
sentry = { module = "x:sentry", version = "4" }
[plugins]
kotlin-jvm = { id = "k", version.ref = "kotlin" }
[bundles]
images = ["okio", "coil-compose"]
"""


class CatalogSelectTest(unittest.TestCase):
    def setUp(self):
        self.repo = Repo(self)
        write(self.repo.root, impact_map.CATALOG, CATALOG_TOML)
        write(self.repo.root, "client/apps/android/build.gradle.kts", "dependencies { implementation(libs.sentry) }\n")
        write(self.repo.root, "client/ui/screens/build.gradle.kts", "dependencies { implementation(libs.bundles.images) }\n")
        write(self.repo.root, "client/build.gradle.kts", "plugins { alias(libs.plugins.kotlin.jvm) apply false }\n")
        write(self.repo.root, "client/build-logic/src/main/kotlin/B.kt", 'val a = libs.findLibrary("coil-compose")\n')
        self.repo.write_map(commit(self.repo.root))

    def change(self, old, new):
        write(self.repo.root, impact_map.CATALOG, CATALOG_TOML.replace(old, new))
        return self.repo.select()

    def test_a_library_only_an_app_without_loaded_files_reads_selects_only_the_scanners(self):
        plan = self.change('version = "4"', 'version = "5"')
        self.assertIsNone(plan.reason)
        self.assertIsNone(plan.widened)
        self.assertEqual(self.repo.short(plan), {"TranslationsTest"})

    def test_a_library_a_loaded_module_reads_through_a_bundle_selects_the_classes_of_that_module(self):
        plan = self.change('okio = "1"', 'okio = "2"')
        self.assertIsNone(plan.widened)
        self.assertEqual(self.repo.short(plan), set(LOADS))

    def test_an_unreferenced_entry_reaches_no_class(self):
        plan = self.change("[bundles]", 'unused = { module = "x:y", version = "1" }\n[bundles]')
        self.assertIsNone(plan.widened)
        self.assertEqual(self.repo.short(plan), {"TranslationsTest"})

    def test_a_plugin_the_root_build_declares_makes_every_class_a_candidate(self):
        plan = self.change('kotlin = "2"', 'kotlin = "3"')
        self.assertIn("every class a candidate: client/build.gradle.kts reads a changed entry", plan.message())

    def test_a_library_the_build_logic_reads_by_name_makes_every_class_a_candidate(self):
        plan = self.change('version = "3"', 'version = "4"')
        self.assertIn("every class a candidate: the build logic reads a changed entry", plan.message())


class GuardSelectTest(unittest.TestCase):
    def setUp(self):
        self.repo = Repo(self)
        classes = dict(self.repo.classes)
        classes["app.fresence.ui.KeyboardRulesTest"] = {"seconds": 5, "files": [f"{TESTS}/KeyboardRulesTest.kt"]}
        self.repo.write_map(self.repo.sha, classes)

    def test_an_edit_of_a_list_no_ui_test_reads_selects_only_the_scanners_that_stay_for_an_untouched_tree(self):
        for path, text in (("client/ui/screens/slow-tests.txt", "ATest\n"), ("client/ui/screens/test-weights.tsv", "x\t1\n"), ("client/flaky-quarantine.txt", "x\t1\n"),
                           ("client/ui/screens/test-weights.methods.tsv", "app.fresence.ui.ATest#one\t1\n"), ("client/engine/core/native/Cargo.toml", "x = 1\n")):
            with self.subTest(path):
                self.repo.edit(path, text)
                plan = self.repo.select()
                self.assertIsNone(plan.reason)
                self.assertEqual({"TranslationsTest", "KeyboardRulesTest"}, self.repo.short(plan))
                run(self.repo.root, "checkout", "--", path)


CORE = "client/engine/core/src/main/kotlin/app/fresence/client"
CORE_TESTS = "client/engine/core/src/test/kotlin/app/fresence/client"
CORE_PKG = "package app.fresence.client\n"
MLS_TEST = "client/engine/core/src/test/kotlin/app/fresence/mls/MlsBindingTest.kt"
CORE_FILES = {
    f"{CORE}/Store.kt": CORE_PKG + "fun store() = 1\n",
    f"{CORE}/Sync.kt": CORE_PKG + "fun sync() = 2\n",
    f"{CORE}/Orphan.kt": CORE_PKG + "fun orphan() = 9\nprivate const val HIDDEN = 1\n",
    f"{CORE_TESTS}/StoreTest.kt": CORE_PKG + "class StoreTest\n",
    f"{CORE_TESTS}/SyncTest.kt": CORE_PKG + "class SyncTest\n",
    f"{CORE_TESTS}/ChaosScenarioTest.kt": CORE_PKG + "class ChaosScenarioTest\n",
    "client/engine/core/slow-tests.txt": "# slow\nChaosScenarioTest\n",
    "server/main.go": "package main\n",
    "protocol/tests/testdata/frame.json": "{}\n",
    "client/engine/core/native/src/lib.rs": "pub fn mls() {}\n",
    "client/engine/core/native/tests/mls.rs": "#[test]\nfn mls() {}\n",
    MLS_TEST: "package app.fresence.mls\nclass MlsBindingTest\n",
}
CORE_LOADS = {
    "StoreTest": ([f"{CORE}/Store.kt", f"{CORE_TESTS}/StoreTest.kt"], 40),
    "SyncTest": ([f"{CORE}/Sync.kt", f"{CORE_TESTS}/SyncTest.kt"], 40),
    "ChaosScenarioTest": ([f"{CORE}/Store.kt", f"{CORE}/Sync.kt", f"{CORE_TESTS}/ChaosScenarioTest.kt"], 200),
}


class CoreSelectTest(unittest.TestCase):
    def setUp(self):
        self.repo = Repo(self)
        for path, text in CORE_FILES.items():
            write(self.repo.root, path, text)
        self.sha = commit(self.repo.root)
        classes = {f"app.fresence.client.{name}": {"seconds": seconds, "files": files} for name, (files, seconds) in CORE_LOADS.items()}
        path = self.repo.map_dir / f"core-test-{self.sha}.json"
        path.write_text(json.dumps({"commit": self.sha, "recorded": 1000, "classes": classes}))
        os.utime(path, (1000, 1000))

    def select(self, **kwargs):
        kwargs.setdefault("budget", 240)
        kwargs.setdefault("class_seconds_cap", 1e9)
        return impact_map.select(str(self.repo.map_dir), str(self.repo.root), now=1000 + 7200, suite="core", **kwargs)

    def test_a_one_file_core_fix_runs_the_classes_that_loaded_it_and_not_the_whole_suite(self):
        self.repo.edit(f"{CORE}/Sync.kt")
        plan = self.select()
        self.assertIsNone(plan.reason)
        self.assertEqual(self.repo.short(plan), {"SyncTest", "ChaosScenarioTest"})
        self.assertEqual(plan.task, ":core:test")
        self.assertIn("selected 2 of 3 :core:test classes", plan.message())

    def test_an_edit_that_puts_back_the_master_text_a_branch_commit_changed_still_selects_the_classes_that_loaded_it(self):
        run(self.repo.root, "switch", "-q", "-c", "replay")
        master_text = (self.repo.root / f"{CORE}/Sync.kt").read_text()
        self.repo.edit(f"{CORE}/Sync.kt", "// reverted fix\n")
        commit(self.repo.root)
        write(self.repo.root, f"{CORE}/Sync.kt", master_text)
        plan = self.select()
        self.assertIsNone(plan.reason)
        self.assertEqual(self.repo.short(plan), {"SyncTest", "ChaosScenarioTest"})

    def test_the_test_in_the_package_of_a_changed_source_goes_first_within_the_budget(self):
        near, far = f"{CORE_TESTS}/StoreViewTest.kt", f"{CORE_TESTS}/feed/FeedTest.kt"
        write(self.repo.root, near, CORE_PKG + "class StoreViewTest\n")
        write(self.repo.root, far, "package app.fresence.client.feed\nclass FeedTest\n")
        sha = commit(self.repo.root)
        classes = {
            "app.fresence.client.StoreViewTest": {"seconds": 30, "files": [f"{CORE}/Store.kt", f"{CORE}/Sync.kt", f"{CORE}/Room.kt", near]},
            "app.fresence.client.feed.FeedTest": {"seconds": 30, "files": [f"{CORE}/Store.kt", far]},
        }
        path = self.repo.map_dir / f"core-test-{sha}.json"
        path.write_text(json.dumps({"commit": sha, "recorded": 1001, "classes": classes}))
        os.utime(path, (1001, 1001))
        self.repo.edit(f"{CORE}/Store.kt")
        self.assertEqual(self.repo.short(self.select(budget=40)), {"StoreViewTest"})

    def test_a_core_test_file_selects_its_class(self):
        self.repo.edit(f"{CORE_TESTS}/StoreTest.kt")
        self.assertEqual(self.repo.short(self.select()), {"StoreTest"})

    def test_an_existing_core_source_no_class_loaded_leaves_the_task_out_instead_of_running_it_whole(self):
        self.repo.edit(f"{CORE}/Orphan.kt")
        plan = self.select()
        self.assertIsNone(plan.reason)
        self.assertTrue(plan.skip)
        self.assertIn("selected 0 of 3 :core:test classes, the task is left out", plan.message())

    def test_an_edit_of_an_orphan_and_of_a_loaded_source_selects_the_loaded_source_classes_only(self):
        self.repo.edit(f"{CORE}/Orphan.kt")
        self.repo.edit(f"{CORE}/Sync.kt")
        plan = self.select()
        self.assertFalse(plan.skip)
        self.assertEqual(self.repo.short(plan), {"SyncTest", "ChaosScenarioTest"})

    def test_a_ui_file_and_a_ui_build_file_reach_no_core_class_and_leave_the_task_out(self):
        for path in (f"{KT}/B.kt", "client/ui/screens/build.gradle.kts"):
            with self.subTest(path):
                self.repo.edit(path)
                plan = self.select()
                self.assertIsNone(plan.reason)
                self.assertTrue(plan.skip)
                run(self.repo.root, "checkout", "--", path)

    def test_a_change_no_module_owns_still_runs_the_core_task_whole(self):
        write(self.repo.root, "client/testing/watchdog/src/main/kotlin/X.kt", "x\n")
        self.assertEqual(self.select().reason, "nothing to select")

    def test_the_real_server_and_the_protocol_data_the_scenarios_read_run_every_class_when_no_class_names_them(self):
        for path in ("server/main.go", "protocol/tests/testdata/frame.json"):
            with self.subTest(path):
                self.repo.edit(path)
                plan = self.select()
                self.assertIn("is read by the real server and the scenarios", plan.reason)
                run(self.repo.root, "checkout", "--", path)

    def with_stand_readers(self):
        harness = "client/engine/core/src/testFixtures/kotlin/app/fresence/client/NextHarness.kt"
        vectors = "client/engine/core/src/testFixtures/kotlin/app/fresence/client/VectorFiles.kt"
        wire = f"{CORE_TESTS}/WireServicesTest.kt"
        write(self.repo.root, harness, CORE_PKG + 'val next = System.getProperty("fresence.next-dir")\n')
        write(self.repo.root, vectors, CORE_PKG + 'val vectors = File("../../protocol/tests/testdata/vectors")\n')
        write(self.repo.root, wire, CORE_PKG + 'val proto = File("../../protocol/protobuf/proto")\n')
        sha = commit(self.repo.root)
        classes = {
            "app.fresence.client.ScenarioTest": {"seconds": 30, "files": [f"{CORE}/Store.kt", harness]},
            "app.fresence.client.VectorsTest": {"seconds": 30, "files": [f"{CORE}/Sync.kt", vectors]},
            "app.fresence.client.WireServicesTest": {"seconds": 5, "files": [wire]},
            "app.fresence.client.SyncTest": {"seconds": 30, "files": [f"{CORE}/Sync.kt", f"{CORE_TESTS}/SyncTest.kt"]},
        }
        path = self.repo.map_dir / f"core-test-{sha}.json"
        path.write_text(json.dumps({"commit": sha, "recorded": 1001, "classes": classes}))
        os.utime(path, (1001, 1001))

    def test_a_server_source_selects_the_classes_that_start_the_real_server(self):
        self.with_stand_readers()
        self.repo.edit("server/main.go")
        plan = self.select()
        self.assertIsNone(plan.reason)
        self.assertEqual(self.repo.short(plan), {"ScenarioTest"})

    def test_a_server_test_file_or_note_reaches_no_class(self):
        self.with_stand_readers()
        write(self.repo.root, "server/internal/stats/harness_test.go", "package stats\n")
        write(self.repo.root, "server/CLAUDE.md", "x\n")
        write(self.repo.root, f"{CORE}/Sync.kt", CORE_PKG + "fun sync() = 3\n")
        self.assertEqual(self.repo.short(self.select()), {"VectorsTest", "SyncTest"})

    def test_protocol_testdata_selects_the_classes_that_read_it_and_not_the_ones_that_start_the_server(self):
        self.with_stand_readers()
        self.repo.edit("protocol/tests/testdata/frame.json")
        self.assertEqual(self.repo.short(self.select()), {"VectorsTest"})

    def test_a_proto_change_selects_the_core_class_that_reads_the_proto_directory(self):
        self.with_stand_readers()
        write(self.repo.root, "protocol/protobuf/proto/fresence/x.proto", "syntax = \"proto3\";\n")
        self.assertEqual(self.repo.short(self.select()), {"WireServicesTest"})

    def with_mls_class(self):
        classes = {
            "app.fresence.mls.MlsBindingTest": {"seconds": 30, "files": [MLS_TEST]},
            "app.fresence.client.SyncTest": {"seconds": 30, "files": [f"{CORE}/Sync.kt", f"{CORE_TESTS}/SyncTest.kt"]},
        }
        path = self.repo.map_dir / f"core-test-{self.sha}.json"
        path.write_text(json.dumps({"commit": self.sha, "recorded": 1001, "classes": classes}))
        os.utime(path, (1001, 1001))

    def test_a_native_source_selects_the_classes_that_use_the_generated_mls_binding(self):
        self.with_mls_class()
        for path in ("client/engine/core/native/src/lib.rs", "client/engine/core/native/Cargo.toml"):
            with self.subTest(path):
                write(self.repo.root, path, "// edit\n")
                plan = self.select()
                self.assertIsNone(plan.reason)
                self.assertIsNone(plan.widened)
                self.assertEqual(self.repo.short(plan), {"MlsBindingTest"})

    def test_a_cargo_test_reaches_no_gradle_test_and_leaves_the_task_out(self):
        self.with_mls_class()
        self.repo.edit("client/engine/core/native/tests/mls.rs")
        self.assertTrue(self.select().skip)

    def test_a_native_source_no_class_names_a_binding_for_makes_every_class_a_candidate(self):
        self.repo.edit("client/engine/core/native/src/lib.rs")
        plan = self.select()
        self.assertIn("every class a candidate: client/engine/core/native/src/lib.rs", plan.message())

    def test_a_core_build_file_makes_every_class_a_candidate_within_the_budget_and_says_so(self):
        write(self.repo.root, "client/engine/core/build.gradle.kts", "x\n")
        plan = self.select(budget=40)
        self.assertIsNone(plan.reason)
        self.assertIn("every class a candidate: build file client/engine/core/build.gradle.kts", plan.message())
        self.assertLessEqual(plan.seconds, 40)

    def test_a_class_listed_in_the_core_slow_tests_leaves_a_scoped_selection_unless_kept(self):
        self.repo.edit(f"{CORE}/Sync.kt")
        self.assertEqual(self.repo.short(self.select(slow_skip=True)), {"SyncTest"})
        self.assertEqual(self.repo.short(self.select(slow_skip=True, keep=["ChaosScenarioTest"])), {"SyncTest", "ChaosScenarioTest"})

    def test_the_budget_ranks_with_the_core_rows_of_costs_not_the_ui_ones(self):
        self.repo.edit(f"{CORE}/Sync.kt")
        costs = self.repo.root.parent / (self.repo.root.name + "-core-costs.tsv")
        self.addCleanup(costs.unlink, True)
        costs.write_text("time\tstamp\tkind\ttask\tname\tseconds\n" + "".join(
            f"1970-01-02T00:00:00+00:00\ts\tclass\t{task}\t{name}\t{seconds}\n"
            for task, name, seconds in ((":core:test", "SyncTest", 3), (":core:test", "ChaosScenarioTest", 500), (":screens:jvmTest", "SyncTest", 400))))
        plan = self.select(costs=str(costs), class_seconds_cap=60)
        self.assertEqual(self.repo.short(plan), {"SyncTest"})
        self.assertEqual(plan.postsubmit, ["ChaosScenarioTest"])


TEST_PLUGIN = REPO / "client/build-logic/src/main/kotlin/TestPlugin.kt"
def test_sources():
    return sorted(source for directory in MODULE_DIRS.values() for source in REPO.glob(f"{directory}/src/*[Tt]est*/**/*.kt"))
REPO_TOPS = {"client", "protocol", "docs", "gradle", "server", "cli", "packaging"}
NOT_GRADLE_INPUTS = ("dev/", "unsynced/")


def glob_regex(pattern):
    return re.compile("".join(".*" if part == "**" else "[^/]*" if part == "*" else re.escape(part)
                              for part in re.split(r"(\*\*|\*)", pattern)) + r"\Z")


def declared_reads(module):
    """Globs from the repo root that Gradle tracks as inputs of the module's test tasks: the TestPlugin.kt table and `dir("../x")` in its build file."""
    text = TEST_PLUGIN.read_text()
    table = text.split("fun readsOutsideTheClasspath(task: String) = when {", 1)[1].split("\n        }\n", 1)[0]
    branch = "\n".join(b for b in re.split(r'\n\s*(?=name == |else ->)', table) if b.startswith(f'name == "{module}"'))
    for name in set(re.findall(r"\b[a-z]\w*Scans\b", branch)):
        branch += "\n" + text.split(f"val {name} = ", 1)[1].split("\n        val ", 1)[0].split("\n        fun ", 1)[0]
    globs = []
    for root, args in re.findall(r"\b(app|client|repo)Files\(([^)]*)\)", branch):
        globs += [("" if root == "repo" else "client/") + p for p in re.findall(r'"([^"]+)"', args)]
    build = REPO / MODULE_DIRS[module] / "build.gradle.kts"
    globs += [p + "/**" for p in re.findall(r'\bdir\("\.\./([^"]+)"\)', build.read_text())] if build.exists() else []
    return globs


def repo_reads(module, text):
    """(repo-relative path, whether the tail was a `$template`) of every path a test source names, resolved from the module directory."""
    found = []
    for raw in impact_map.TREE_PATH.findall(text):
        if re.search(r"\s", raw.split("$", 1)[0]):
            continue
        literal = raw.split("$", 1)[0]
        templated = "$" in raw or raw.endswith("/")
        path = literal.rsplit("/", 1)[0] if "$" in raw and "/" in literal else "" if "$" in raw else literal.rstrip("/")
        resolved = os.path.normpath(f"{MODULE_DIRS[module]}/{path}") if raw.startswith(("../", "src/")) else os.path.normpath(path)
        top = resolved.split("/")
        if not path or top[0] == ".." or top[0] not in REPO_TOPS or resolved.startswith(NOT_GRADLE_INPUTS):
            continue
        if top[0] == "client" and not owner(resolved):
            continue
        found.append((resolved, templated))
    return found


def declares_below(parts, segments):
    for i, segment in enumerate(segments):
        if i >= len(parts) or (parts[i] != "**" and not glob_regex(parts[i]).match(segment)):
            return False
        if parts[i] == "**":
            return True
    return True


def covers(globs, path, templated):
    if templated:
        return any(declares_below(glob.split("/"), path.split("/")) for glob in globs)
    return any(glob_regex(glob).match(path) or glob_regex(glob).match(path + "/x") for glob in globs)


class DeclaredGuardReadsTest(unittest.TestCase):
    def test_a_repo_path_read_by_a_module_test_is_declared_as_a_gradle_test_input(self):
        self.assertTrue(test_sources())
        gaps = {}
        for source in test_sources():
            relative = source.relative_to(REPO)
            module = owner(relative.as_posix())
            text = source.read_text()
            reads = repo_reads(module, text)
            globs = declared_reads(module) if reads else []
            for path, templated in reads:
                if not covers(globs, path, templated):
                    gaps.setdefault(str(relative), set()).add(path + ("/..." if templated else ""))
        self.assertEqual({}, {k: sorted(v) for k, v in gaps.items()},
                         "add the path to the module's table in client/build-logic TestPlugin.kt (readsOutsideTheClasspath)")

    def test_a_test_that_reads_a_repo_path_is_keyed_by_the_tree_unless_the_path_is_a_declared_build_input(self):
        for source in test_sources():
            module = owner(source.relative_to(REPO).as_posix())
            text = source.read_text()
            reads = [p for p, _ in repo_reads(module, text) if not p.startswith(impact_map.NOT_TREE_INPUTS)]
            if reads and impact_map.simple_outer(source.stem) not in impact_map.SCANNERS:
                with self.subTest(str(source.relative_to(REPO))):
                    self.assertTrue(impact_map.reads_tree(text), reads)


if __name__ == "__main__":
    unittest.main()
