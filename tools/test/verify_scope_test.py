# /// script
# requires-python = ">=3.11"
# ///
import contextlib
import io
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import verify_scope  # noqa: E402

CORE_FILE = "client/engine/core/src/main/kotlin/app/fresence/core/Room.kt"
UI_FILE = "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Shell.kt"


class RepeatTest(unittest.TestCase):
    PATH = "client/engine/core/src/test/kotlin/a/RoomTest.kt"
    BEFORE = ("package a\n\nclass RoomTest {\n    private fun room() = 1\n\n    @Test\n    fun opens() {\n        room()\n    }\n\n"
              "    @Test\n    fun `closes twice`() = runTest {\n        room()\n    }\n}\n")

    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)
        self.git("init", "-q", "-b", "master")
        self.write(self.PATH, self.BEFORE)
        self.git("add", "-A")
        self.git("-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "-c", "core.hooksPath=/dev/null",
                 "commit", "-qm", "base")

    def git(self, *args):
        subprocess.run(["git", "-C", str(self.root), *args], check=True)

    def write(self, path, text):
        target = self.root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text)

    def changed(self):
        return [(name, count) for _, _, name, count, _ in verify_scope.changed_methods(["client"], "HEAD", root=self.root)]

    def commit(self):
        self.git("add", "-A")
        self.git("-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "-c", "core.hooksPath=/dev/null",
                 "commit", "-qm", "more")

    def contract(self):
        self.write("client/engine/core/src/test/kotlin/a/Contract.kt",
                   "package a\n\nabstract class Contract : Base() {\n    @Test\n    fun holds() = Unit\n}\n")
        self.write("client/engine/core/src/test/kotlin/b/Runners.kt",
                   "package b\n\nclass CoreContractTest : Contract() {\n}\n\n"
                   "abstract class MidContract : a.Base(), Contract() {\n}\n\n"
                   "class SampleContractTest(\n    private val seed: Int = 1,\n) : MidContract() {\n}\n\n"
                   "class ContractOwner(val contract: Contract)\n")

    def test_an_edit_of_one_method_repeats_that_method_alone(self):
        self.write(self.PATH, self.BEFORE.replace("= runTest {\n        room()", "= runTest {\n        room() + 1"))
        self.assertEqual(self.changed(), [("closes twice", 2)])

    def test_a_helper_edit_repeats_nothing(self):
        self.write(self.PATH, self.BEFORE.replace("= 1", "= 2"))
        self.assertEqual(self.changed(), [])

    def test_an_untracked_test_file_repeats_every_method(self):
        self.write("client/engine/core/src/test/kotlin/a/NewTest.kt", "class NewTest {\n    @Test fun one() = Unit\n}\n")
        self.assertEqual(self.changed(), [("one", 1)])

    def test_a_listed_slow_class_and_an_over_budget_one_are_left_to_nightly(self):
        self.write("client/engine/core/slow-tests.txt", "SlowTest\n")
        self.write("client/engine/core/test-weights.tsv", "a.QuickTest\t0.3\na.HeavyTest\t40.0\n")
        tasks, deferred, seconds, _ = verify_scope.repeats(
            [("core", f"a.{name}Test", "m", 1, [f"a.{name}Test"]) for name in ("Quick", "Slow", "Heavy")], root=self.root)
        self.assertEqual(tasks, [":core:testRepeat", "--tests", "a.QuickTest.m"])
        self.assertEqual(sorted(deferred), [(":core:test", "a.HeavyTest.m"), (":core:test", "a.SlowTest.m")])
        self.assertEqual(seconds, 3)

    def test_a_changed_contract_method_repeats_in_each_concrete_subclass(self):
        self.contract()
        changed = verify_scope.changed_methods(["client"], "HEAD", root=self.root)
        self.assertEqual([(name, sorted(runners)) for _, _, name, _, runners in changed],
                         [("holds", ["b.CoreContractTest", "b.SampleContractTest"])])

    def test_an_abstract_class_nothing_extends_is_skipped_with_a_reason(self):
        self.write("client/engine/core/src/test/kotlin/a/Lonely.kt", "package a\n\nabstract class Lonely {\n    @Test fun holds() = Unit\n}\n")
        tasks, deferred, _, notes = verify_scope.repeats(verify_scope.changed_methods(["client"], "HEAD", root=self.root), self.root)
        self.assertEqual((tasks, deferred), ([], []))
        self.assertIn("Lonely.holds is not repeated", notes[0])

    def test_a_method_takes_its_share_of_the_class_time_in_the_costs_and_an_unmeasured_class_waits_for_nightly(self):
        costs = self.root / "costs.tsv"
        stamp = time.strftime("%Y-%m-%dT%H:%M:%S+00:00", time.gmtime())
        costs.write_text(f"{stamp}\ts1\tclass\t:core:test\ta.MeasuredTest\t4.000\tpass\n")
        tasks, deferred, seconds, notes = verify_scope.repeats(
            [("core", f"a.{name}Test", "m", 2, [f"a.{name}Test"]) for name in ("Measured", "New")], self.root, costs)
        self.assertEqual((tasks, seconds), ([":core:testRepeat", "--tests", "a.MeasuredTest.m"], 20))
        self.assertEqual(deferred, [(":core:test", "a.NewTest.m")])
        self.assertIn("no measured time yet", notes[-1])

    def test_nightly_keeps_a_contract_method_recorded_under_its_subclass(self):
        self.contract()
        self.commit()
        lines = [":core:test\tb.CoreContractTest.holds", ":core:test\tb.CoreContractTest.removed"]
        self.assertEqual(verify_scope.deferred_tasks(lines, self.root), [":core:testRepeat", "--tests", "b.CoreContractTest.holds"])

    def test_nightly_drops_a_recorded_method_that_is_gone(self):
        lines = [":core:test\ta.RoomTest.opens", ":core:test\ta.RoomTest.removed"]
        self.assertEqual(verify_scope.deferred_tasks(lines, self.root), [":core:testRepeat", "--tests", "a.RoomTest.opens"])


class ScopeTest(unittest.TestCase):
    def test_core_runs_its_own_tests_and_compiles_the_apps_that_use_it(self):
        tasks, _ = verify_scope.scope([CORE_FILE])
        self.assertEqual(tasks[0], ":core:test")
        self.assertIn(":androidApp:compileGithubDebugKotlin", tasks)
        self.assertIn(":desktopApp:compileKotlin", tasks)
        self.assertEqual(tasks[-1], ":core:ktlintCheck")

    def test_a_native_or_core_build_change_loads_the_shipped_library_through_the_bindings(self):
        for path in ("client/engine/core/native/src/ffi.rs", "client/engine/core/build.gradle.kts"):
            self.assertIn(":core:mlsShippedLibraryTest", verify_scope.scope([path])[0])
        self.assertNotIn(":core:mlsShippedLibraryTest", verify_scope.scope([CORE_FILE])[0])

    def test_a_native_change_checks_the_advisories_of_its_crates(self):
        for path in ("client/engine/core/native/Cargo.lock", "client/engine/core/native/deny.toml"):
            self.assertIn(":core:cargoDeny", verify_scope.scope([path])[0])
        self.assertNotIn(":core:cargoDeny", verify_scope.scope([CORE_FILE])[0])

    def test_core_does_not_touch_ui_modules(self):
        tasks, _ = verify_scope.scope([CORE_FILE])
        self.assertFalse([t for t in tasks if t.startswith((":screens:", ":card:", ":design:", ":webDemo:"))])

    def test_ui_tests_itself_and_compiles_its_dependents(self):
        tasks, _ = verify_scope.scope([UI_FILE])
        self.assertEqual(tasks[0], ":screens:jvmTest")
        self.assertFalse([t for t in tasks if "lintAndroid" in t])
        for task in (":androidApp:compileGithubDebugKotlin", ":desktopApp:compileKotlin", ":webDemo:compileKotlinWasmJs"):
            self.assertIn(task, tasks)
        self.assertNotIn(":core:compileKotlin", tasks)
        self.assertNotIn(":card:jvmTest", tasks)

    def test_ui_test_only_edit_does_not_compile_consumers(self):
        for source_set in ("jvmTest", "commonTest", "jvmAndAndroidTest"):
            tasks, _ = verify_scope.scope([f"client/ui/screens/src/{source_set}/kotlin/ExampleTest.kt"])
            self.assertEqual(tasks, [":screens:jvmTest", ":screens:detekt", ":architecture:test", ":screens:ktlintCheck"])

    def test_ui_test_and_production_edit_still_compile_consumers(self):
        tasks, _ = verify_scope.scope(["client/ui/screens/src/jvmTest/kotlin/ExampleTest.kt", UI_FILE])
        self.assertIn(":androidApp:compileGithubDebugKotlin", tasks)
        self.assertIn(":desktopApp:compileTestKotlin", tasks)
        self.assertIn(":webDemo:compileKotlinWasmJs", tasks)

    def test_private_test_sources_do_not_recompile_consumers(self):
        for module, source_set in (("model", "commonTest"), ("demo", "commonTest"), ("core", "test"),
                                   ("card", "jvmTest"), ("design", "commonTest"), ("media", "jvmTest")):
            with self.subTest(module=module):
                path = f"{verify_scope.MODULE_DIRS[module]}/src/{source_set}/kotlin/ExampleTest.kt"
                tasks, _ = verify_scope.scope([path])
                self.assertIn(":core:test" if module == "core" else f":{module}:jvmTest", tasks)
                self.assertIn(f":{module}:ktlintCheck", tasks)
                self.assertIn(f":{module}:detekt", tasks)
                self.assertIn(":architecture:test", tasks)
                self.assertFalse(any(":compile" in task for task in tasks), tasks)

    def test_core_test_fixtures_and_mixed_changes_still_reach_both_apps(self):
        for source in ("testFixtures", "main", "unknown"):
            tasks, _ = verify_scope.scope(["client/engine/core/src/test/kotlin/ATest.kt", f"client/engine/core/src/{source}/kotlin/A.kt"])
            self.assertIn(":androidApp:compileGithubDebugUnitTestKotlin", tasks)
            self.assertIn(":desktopApp:compileTestKotlin", tasks)

    def test_ui_kit_reaches_card_and_ui(self):
        tasks, _ = verify_scope.scope(["client/ui/design/src/commonMain/kotlin/A.kt"])
        self.assertIn(":card:compileKotlinJvm", tasks)
        self.assertIn(":screens:compileKotlinJvm", tasks)
        self.assertIn(":design:jvmTest", tasks)

    def test_protocol_reaches_every_other_module(self):
        tasks, _ = verify_scope.scope(["client/engine/model/src/commonMain/kotlin/Types.kt"])
        for task in (":core:compileKotlin", ":design:compileKotlinJvm", ":card:compileKotlinJvm", ":screens:compileKotlinJvm",
                     ":androidApp:compileGithubDebugKotlin", ":desktopApp:compileKotlin", ":webDemo:compileKotlinWasmJs"):
            self.assertIn(task, tasks)

    def test_a_media_change_runs_the_ui_media_flicker_and_series_player_tests(self):
        tasks, _ = verify_scope.scope(["client/ui/media/src/commonMain/kotlin/app/fresence/media/MediaObject.kt"])
        self.assertEqual(tasks[0], ":media:jvmTest")
        ui = tasks.index(":screens:jvmTest")
        self.assertEqual(tasks[ui + 1:ui + 5], ["--tests", "*.MediaFlickerTest", "--tests", "*.SeriesPlayerTest"])

    def test_a_media_and_ui_change_leaves_the_ui_tests_to_the_impact_selection(self):
        tasks, _ = verify_scope.scope(["client/ui/media/src/commonMain/kotlin/A.kt", UI_FILE])
        self.assertEqual(tasks.count(":screens:jvmTest"), 1)
        self.assertNotIn("--tests", tasks)

    def test_protocol_schema_directory_is_the_protocol_module(self):
        self.assertEqual(verify_scope.scope(["protocol/schemas/a.json"])[0], verify_scope.scope(["client/engine/model/x.kt"])[0])

    def test_leaf_module_compiles_nothing_downstream(self):
        tasks, _ = verify_scope.scope(["client/apps/web/src/wasmJsMain/kotlin/Main.kt"])
        self.assertEqual(tasks, [":webDemo:compileKotlinWasmJs", ":webDemo:detekt", ":architecture:test", ":webDemo:ktlintCheck"])

    def test_a_demo_change_runs_the_demo_tests_not_only_its_compile(self):
        tasks, _ = verify_scope.scope(["client/engine/demo/src/commonMain/kotlin/app/fresence/demo/SampleModel.kt"])
        self.assertEqual(tasks[0], ":demo:jvmTest")

    def test_android_app_runs_its_own_set(self):
        tasks, notes = verify_scope.scope(["client/apps/android/src/main/kotlin/A.kt"])
        self.assertEqual(tasks, [":androidApp:testDebugUnitTest", ":androidApp:detekt", ":architecture:test", ":androidApp:ktlintCheck"])
        self.assertIn(verify_scope.LINT_NOTE, notes)

    def test_android_lint_stays_in_the_nightly_set(self):
        full = (verify_scope.ROOT / "tools" / "test" / "verify").read_text()
        for task in (":screens:lintAndroidMain", ":design:lintAndroidMain", ":card:lintAndroidMain",
                     ":androidApp:lintVitalGithubRelease", ":androidApp:assembleDebug"):
            self.assertIn(task, full)

    def test_ktlint_only_for_touched_modules(self):
        tasks, _ = verify_scope.scope([UI_FILE])
        self.assertEqual([t for t in tasks if "ktlint" in t], [":screens:ktlintCheck"])

    def test_two_modules_do_not_compile_each_other_twice(self):
        tasks, _ = verify_scope.scope([CORE_FILE, UI_FILE])
        self.assertEqual(len(tasks), len(set(tasks)))
        self.assertIn(":screens:jvmTest", tasks)
        self.assertNotIn(":screens:compileKotlinJvm", tasks)
        self.assertIn(":core:test", tasks)

    def test_the_snapshot_suite_is_in_no_scoped_set_but_its_sources_compile_when_the_change_reaches_them(self):
        for path in (CORE_FILE, UI_FILE, "client/ui/design/src/commonMain/kotlin/A.kt", "client/ui/card/src/commonMain/kotlin/A.kt",
                     "client/apps/desktop/src/snapshot/kotlin/A.kt", "client/apps/desktop/src/main/kotlin/A.kt",
                     "client/apps/desktop/src/test/kotlin/A.kt", "client/apps/desktop/snapshots.manifest"):
            tasks, _ = verify_scope.scope([path])
            self.assertNotIn(":desktopApp:verifyRoborazziJvm", tasks, path)
            self.assertIn(":desktopApp:compileSnapshotKotlin", tasks, path)

    def test_a_module_desktop_does_not_use_does_not_run_roborazzi(self):
        tasks, _ = verify_scope.scope(["client/apps/web/src/wasmJsMain/kotlin/A.kt"])
        self.assertNotIn(":desktopApp:verifyRoborazziJvm", tasks)

    def test_a_path_of_the_app_outside_a_module_means_the_whole_set(self):
        for path in ("client/testing/watchdog/src/main/kotlin/Watchdog.kt", "client/apps/android/baselineprofile/src/main/kotlin/Profile.kt"):
            self.assertEqual(verify_scope.scope([path, CORE_FILE])[0], ["--full"], path)

    def test_a_build_file_or_the_version_catalog_is_scoped_to_a_compile_of_every_module_not_refused(self):
        every_compile = [t for m in verify_scope.ORDER for t in verify_scope.COMPILE[m]]
        for path in ("client/gradle/libs.versions.toml", "client/build.gradle.kts", "client/gradle.properties",
                     "client/build-logic/src/main/kotlin/TestPlugin.kt", "client/settings.gradle.kts"):
            with self.subTest(path):
                out, err = io.StringIO(), io.StringIO()
                with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                    status = verify_scope.main([path])
                self.assertEqual(status, 0)
                lines = out.getvalue().splitlines()
                self.assertEqual(lines[0], f"@ {verify_scope.BUILD}")
                self.assertNotIn("--full", lines)
                self.assertTrue(set(every_compile) <= set(lines), set(every_compile) - set(lines))
                self.assertIn(f"# {verify_scope.BUILD_NOTE}", lines)
                self.assertEqual(err.getvalue(), "")

    def test_a_module_build_file_also_runs_that_modules_own_tests_and_the_other_paths_keep_theirs(self):
        tasks, _ = verify_scope.scope(["client/ui/screens/build.gradle.kts", CORE_FILE])
        self.assertIn(":screens:jvmTest", tasks)
        self.assertIn(":core:test", tasks)
        self.assertIn(":androidApp:compileGithubDebugKotlin", tasks)
        self.assertIn(":model:compileKotlinJvm", tasks)
        self.assertNotIn(":model:jvmTest", tasks)

    def test_a_kotlin_source_of_a_module_is_no_build_file(self):
        self.assertEqual(verify_scope.build_paths([CORE_FILE, UI_FILE, "tools/build/gradle", "dev/tools/gradle_test.py"]), [])

    def test_the_editorconfig_runs_every_ktlint_check_and_nothing_else(self):
        tasks, _ = verify_scope.scope(["client/.editorconfig"])
        self.assertEqual(tasks, [f":{m}:ktlintCheck" for m in verify_scope.ORDER])
        tasks, _ = verify_scope.scope(["client/.editorconfig", CORE_FILE])
        self.assertIn(":core:test", tasks)
        self.assertIn(":screens:ktlintCheck", tasks)
        self.assertNotIn(":screens:jvmTest", tasks)

    def test_paths_outside_gradle_modules_run_no_gradle_task(self):
        for path in ("server/main.go", "cli/a.go", "docs/a.md", "tools/test/verify"):
            self.assertEqual(verify_scope.scope([path]), ([], []), path)

    def test_go_path_beside_a_module_path_keeps_the_module_scope(self):
        self.assertEqual(verify_scope.scope(["server/main.go", CORE_FILE]), verify_scope.scope([CORE_FILE]))


PHASE_FILE = "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/room/ClipOverlayPhase.kt"
GESTURE_FILE = "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/room/RoomSwipe.kt"
BODY_EDIT = ["        val width = 1", "    return width + other(width)", "        Text(\"a\", modifier = Modifier.padding(4.dp))"]
SIGNATURE_EDIT = ["fun shellTitle(count: Int): String {"]
CONSUMERS = (":androidApp:compileGithubDebugKotlin", ":desktopApp:compileKotlin", ":webDemo:compileKotlinWasmJs", ":desktopApp:compileSnapshotKotlin")
CHEAP_UI_SET = [":screens:jvmTest", ":screens:detekt", ":architecture:test", ":screens:ktlintCheck"]


class ClassTableTest(unittest.TestCase):
    def test_agent_instructions_beside_docs_do_not_schedule_the_whole_go_suite(self):
        paths = [".claude/skills/merge/SKILL.md", "docs/testbed.md"]
        self.assertEqual(verify_scope.classify(paths), verify_scope.DOCS)
        self.assertNotEqual(verify_scope.classify([*paths, "cli/a.go"]), verify_scope.DOCS)
        self.assertNotEqual(verify_scope.classify([".claude/skills/x/tool.py"]), verify_scope.DOCS)

    def test_docs_without_executable_inputs_run_nothing_at_all(self):
        paths = ["docs/index.md", "README.md"]
        self.assertEqual(verify_scope.classify(paths), verify_scope.DOCS)
        self.assertEqual(verify_scope.scope(paths), ([], []))

    def test_a_markdown_file_in_app_is_docs_and_does_not_widen_a_scoped_set_to_the_full_one(self):
        self.assertEqual(verify_scope.classify(["client/CLAUDE.md"]), verify_scope.DOCS)
        self.assertEqual(verify_scope.scope(["client/CLAUDE.md"]), ([], []))
        self.assertEqual(verify_scope.scope(["client/CLAUDE.md", CORE_FILE]), verify_scope.scope([CORE_FILE]))
        self.assertEqual(verify_scope.classify(["client/detekt.yml"]), verify_scope.FULL)

    def test_every_doc_the_app_sources_read_is_listed_as_an_input(self):
        reads = set()
        for source in (verify_scope.ROOT / "app").rglob("*.kt"):
            if "/build/" not in str(source):
                reads.update(re.findall(r'File\("(?:\.\./)+(docs/[^"]+)"\)', source.read_text(errors="replace")))
        self.assertLessEqual(reads, verify_scope.DOC_INPUTS)

    def test_docs_beside_code_leave_the_code_class(self):
        self.assertEqual(verify_scope.classify(["docs/a.md", CORE_FILE]), verify_scope.STORAGE)
        self.assertEqual(verify_scope.scope(["docs/a.md", CORE_FILE]), verify_scope.scope([CORE_FILE]))

    def test_ui_test_only_is_its_own_class_with_no_consumer_compile(self):
        path = "client/ui/screens/src/jvmTest/kotlin/ExampleTest.kt"
        self.assertEqual(verify_scope.classify([path]), verify_scope.UI_TEST)
        self.assertEqual(verify_scope.scope([path])[0], CHEAP_UI_SET)

    def test_a_private_ui_edit_compiles_only_the_touched_module(self):
        removed = {UI_FILE: BODY_EDIT}
        self.assertEqual(verify_scope.classify([UI_FILE], removed), verify_scope.UI_PRIVATE)
        tasks, _ = verify_scope.scope([UI_FILE], removed)
        self.assertEqual(tasks, CHEAP_UI_SET)
        for task in CONSUMERS:
            self.assertNotIn(task, tasks)

    def test_a_viewmodel_or_phase_edit_is_its_own_class_with_the_private_set(self):
        removed = {PHASE_FILE: BODY_EDIT}
        self.assertEqual(verify_scope.classify([PHASE_FILE], removed), verify_scope.PHASE)
        self.assertEqual(verify_scope.scope([PHASE_FILE], removed)[0], CHEAP_UI_SET)

    def test_a_gesture_or_rendering_edit_is_its_own_class_with_the_private_set(self):
        removed = {GESTURE_FILE: BODY_EDIT}
        self.assertEqual(verify_scope.classify([GESTURE_FILE], removed), verify_scope.GESTURE)
        self.assertEqual(verify_scope.scope([GESTURE_FILE], removed)[0], CHEAP_UI_SET)

    def test_a_changed_signature_is_public_api_and_compiles_the_consumers(self):
        for removed in ({UI_FILE: SIGNATURE_EDIT}, {UI_FILE: BODY_EDIT + SIGNATURE_EDIT}):
            self.assertEqual(verify_scope.classify([UI_FILE], removed), verify_scope.API)
            tasks, _ = verify_scope.scope([UI_FILE], removed)
            for task in CONSUMERS:
                self.assertIn(task, tasks)

    def test_a_ui_source_equal_to_the_merge_base_compiles_no_consumers(self):
        self.assertEqual(verify_scope.classify([UI_FILE], {UI_FILE: []}), verify_scope.UI_PRIVATE)
        tasks, _ = verify_scope.scope([UI_FILE], {UI_FILE: []})
        for task in CONSUMERS:
            self.assertNotIn(task, tasks)

    def test_a_ui_source_without_a_diff_widens_to_the_consumer_compiles(self):
        self.assertEqual(verify_scope.classify([UI_FILE]), verify_scope.API)
        self.assertEqual(verify_scope.classify([UI_FILE], {}), verify_scope.API)
        self.assertEqual(verify_scope.scope([UI_FILE], {}), verify_scope.scope([UI_FILE]))

    def test_a_private_edit_of_the_media_module_keeps_its_pinned_ui_tests(self):
        path = "client/ui/media/src/commonMain/kotlin/app/fresence/media/MediaObject.kt"
        tasks, _ = verify_scope.scope([path], {path: BODY_EDIT})
        self.assertEqual(tasks[0], ":media:jvmTest")
        self.assertIn("*.MediaFlickerTest", tasks)
        self.assertNotIn(":screens:compileKotlinJvm", tasks)
        self.assertNotIn(":card:compileKotlinJvm", tasks)

    def test_an_edit_of_a_linking_screen_or_the_identity_runs_the_link_journeys(self):
        for path in ("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/onboarding/LinkPictures.kt",
                     "client/engine/core/src/main/kotlin/app/fresence/client/identity/Identity.kt"):
            tasks, _ = verify_scope.scope([path], {path: BODY_EDIT})
            at = tasks.index(":desktopApp:test")
            self.assertEqual(tasks[at + 1:at + 5], ["--tests", "*.PhoneJoinsComputerJourneyTest", "--tests", "*.ComputerJoinsPhoneJourneyTest"])
        self.assertNotIn(":desktopApp:test", verify_scope.scope([UI_FILE], {UI_FILE: BODY_EDIT})[0])

    def test_an_edit_of_the_invite_or_the_join_runs_the_invite_journey(self):
        for path in ("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/rooms/JoinSheet.kt",
                     "client/engine/core/src/main/kotlin/app/fresence/client/rooms/Rooms.kt"):
            tasks, _ = verify_scope.scope([path], {path: BODY_EDIT})
            at = tasks.index(":desktopApp:test")
            self.assertEqual(tasks[at + 1:at + 3], ["--tests", "*.FriendJoinsByInviteJourneyTest"])
        self.assertIn("*.KickAndLeaveJourneyTest", tasks)

    def test_an_edit_of_the_retry_after_a_lost_network_runs_the_offline_journey(self):
        path = "client/engine/core/src/main/kotlin/app/fresence/client/rpc/OutboxLoop.kt"
        tasks, _ = verify_scope.scope([path], {path: BODY_EDIT})
        self.assertIn("*.OfflineEditJourneyTest", tasks)

    def test_an_edit_of_the_queued_posts_runs_the_offline_photo_journey(self):
        for path in ("client/engine/core/src/main/kotlin/app/fresence/client/store/OutboxStore.kt",
                     "client/engine/core/src/main/kotlin/app/fresence/client/media/Media.kt"):
            tasks, _ = verify_scope.scope([path], {path: BODY_EDIT})
            self.assertIn("*.OfflinePhotoJourneyTest", tasks)

    def test_an_edit_of_the_sealed_card_or_the_hide_menu_runs_the_incognito_journey(self):
        for path in ("client/engine/model/src/commonMain/kotlin/app/fresence/model/CardProjection.kt",
                     "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/room/HoldMenu.kt"):
            tasks, _ = verify_scope.scope([path], {path: BODY_EDIT})
            self.assertIn("*.IncognitoJourneyTest", tasks)

    def test_an_edit_of_the_device_list_or_the_signed_out_screen_runs_the_unlink_journey(self):
        for path in ("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/settings/DevicesPage.kt",
                     "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/app/StartScreens.kt"):
            tasks, _ = verify_scope.scope([path], {path: BODY_EDIT})
            self.assertIn("*.UnlinkJourneyTest", tasks)

    def test_a_private_edit_beside_a_public_one_in_the_module_compiles_the_consumers(self):
        other = "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Other.kt"
        tasks, _ = verify_scope.scope([UI_FILE, other], {UI_FILE: BODY_EDIT, other: SIGNATURE_EDIT})
        self.assertIn(":androidApp:compileGithubDebugKotlin", tasks)

    def test_protocol_and_generated_schema_compile_every_consumer(self):
        for path in ("client/engine/model/src/commonMain/kotlin/Types.kt", "protocol/schemas/a.json"):
            self.assertEqual(verify_scope.classify([path]), verify_scope.PROTOCOL)
            self.assertIn(":androidApp:compileGithubDebugKotlin", verify_scope.scope([path])[0])

    def test_storage_sync_and_e2ee_run_the_core_tests_and_compile_the_apps(self):
        self.assertEqual(verify_scope.classify([CORE_FILE]), verify_scope.STORAGE)
        self.assertEqual(verify_scope.scope([CORE_FILE])[0][0], ":core:test")

    def test_server_paths_run_no_gradle_task(self):
        for path in ("server/main.go", "cli/a.go"):
            self.assertEqual(verify_scope.classify([path]), verify_scope.SERVER)
            self.assertEqual(verify_scope.scope([path]), ([], []))

    def test_contracts_and_generated_go_under_protocol_run_no_gradle_task_by_themselves(self):
        for path, expected in (("protocol/protobuf/proto/fresence/a.proto", verify_scope.OTHER), ("protocol/protobuf/proto", verify_scope.OTHER),
                               ("protocol/go/gen/fresence/a.pb.go", verify_scope.SERVER)):
            with self.subTest(path):
                self.assertEqual(verify_scope.classify([path]), expected)
                self.assertEqual(verify_scope.scope([path]), ([], []))

    def test_a_build_file_and_build_logic_are_the_build_class(self):
        self.assertEqual(verify_scope.classify(["client/ui/screens/build.gradle.kts"]), verify_scope.BUILD)
        self.assertEqual(verify_scope.classify(["client/gradle/libs.versions.toml", UI_FILE]), verify_scope.BUILD)
        self.assertEqual(verify_scope.classify(["client/build-logic/src/main/kotlin/TestPlugin.kt"]), verify_scope.BUILD)

    def test_an_unknown_path_widens_to_the_old_behaviour(self):
        self.assertEqual(verify_scope.classify(["client/testing/watchdog/src/main/kotlin/W.kt"]), verify_scope.FULL)
        self.assertEqual(verify_scope.classify(["go.mod"]), verify_scope.OTHER)
        self.assertEqual(verify_scope.classify(["tools/test/verify"]), verify_scope.OTHER)
        self.assertEqual(verify_scope.scope(["tools/test/verify"]), ([], []))

    def run_main(self, paths):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            verify_scope.main(paths)
        return out.getvalue().splitlines()

    def test_harness_scripts_and_docs_run_no_go(self):
        paths = ["tools/merge/train.py", "dev/tools/train_test.py", "tools/test/verify", "docs/testbed.md",
                 ".claude/skills/merge/SKILL.md", "tools/hooks/pre-commit"]
        self.assertIn("! no-go", self.run_main(paths))

    def test_a_path_that_can_change_a_go_build_or_test_keeps_the_go_run(self):
        for path in ("tools/run/server.d/qa/main.go", "dev/server", "go.mod", "server/internal/stats/a.go", "cli/x.go",
                     "protocol/go/chain/a.go", "protocol/protobuf/proto/a.proto", "dev/tools/x.go"):
            with self.subTest(path):
                self.assertNotIn("! no-go", self.run_main(["tools/test/verify", path]))

    def test_a_gradle_task_never_comes_with_no_go(self):
        self.assertNotIn("! no-go", self.run_main([CORE_FILE, "tools/test/verify"]))

    def verify_checks(self, paths, tasks=(":core:test",), label="full set"):
        """The checks tools/test/verify picks for paths, by its own lines between the scoped tasks and the list of checks."""
        lines = (verify_scope.ROOT / "tools" / "test" / "verify").read_text().splitlines()
        start = next(i for i, l in enumerate(lines) if l.startswith("if ! $tasks_given && ((${#scope_paths[@]})) && {"))
        end = next(i for i, l in enumerate(lines) if l.startswith("$go_runs && checks+=(go)"))
        script = "\n".join(["set -euo pipefail", "mapfile -t scope_paths", f"tasks=({shlex.join(tasks)}) tasks_given=false no_gradle=false scope_label='{label}'",
                            "no_go=false go_asked=false scope_class=storage-sync-e2ee", *lines[start:end + 1], 'echo "${checks[*]}"'])
        done = subprocess.run(["bash", "-c", script], input="".join(p + "\n" for p in paths), capture_output=True, text=True)
        return done.stdout.split()

    def test_a_path_list_longer_than_a_pipe_buffer_keeps_its_gradle_and_go_checks(self):
        client = [CORE_FILE.replace("Room.kt", f"Room{i}.kt") for i in range(4000)]
        self.assertGreater(sum(map(len, client)), 2 * 65536)
        self.assertEqual(self.verify_checks(["protocol/go/chain/a.go", *client]), [":core:test", "go"])
        self.assertEqual(self.verify_checks(client), [":core:test"])
        self.assertEqual(self.verify_checks([f"server/internal/stats/a{i}.go" for i in range(8000)]), ["go"])

    def test_a_server_refusal_change_runs_the_limit_table_test(self):
        tasks = verify_scope.scope(["server/internal/platform/rpcbody.go"])[0]
        self.assertEqual(tasks, [":core:test", "--tests", verify_scope.LIMITS_TEST])
        self.assertEqual(self.verify_checks(["server/internal/platform/rpcbody.go"], tasks, "scoped set"), [*tasks, "go"])
        self.assertEqual(verify_scope.scope(["server/internal/platform/rpcbody_test.go"])[0], [])
        self.assertNotIn(verify_scope.LIMITS_TEST, verify_scope.scope(["server/internal/platform/rpcbody.go", CORE_FILE])[0])

    def test_a_change_of_the_limit_table_runs_the_text_test(self):
        tasks = verify_scope.scope([verify_scope.LIMITS_TABLE])[0]
        self.assertIn(verify_scope.LIMIT_TEXTS_TEST, tasks)
        self.assertEqual(tasks[tasks.index(verify_scope.LIMIT_TEXTS_TEST) - 2], ":design:jvmTest")

    def test_a_client_test_source_asks_for_the_guard_on_undeclared_reads(self):
        for path in (f"{verify_scope.MODULE_DIRS['core']}/src/test/kotlin/a/XTest.kt", "client/ui/screens/src/jvmTest/kotlin/a/XTest.kt",
                     "client/build-logic/src/main/kotlin/TestPlugin.kt"):
            with self.subTest(path):
                self.assertIn("! guard-reads", self.run_main([path]))
        self.assertNotIn("! guard-reads", self.run_main([CORE_FILE, "server/internal/stats/a_test.go"]))

    def test_no_script_under_pipefail_pipes_into_a_grep_that_stops_at_the_first_match(self):
        for script in ("test/verify", "build/gradle"):
            text = (verify_scope.ROOT / "tools" / script).read_text()
            self.assertEqual(re.findall(r".*[^|]\| *grep -\w*q.*", text), [], f"tools/{script}: the writer dies of SIGPIPE and turns a match into a failure, use grep -q ... < <(...)")

    def test_the_widest_class_names_a_mixed_change(self):
        removed = {UI_FILE: BODY_EDIT}
        self.assertEqual(verify_scope.classify([UI_FILE, CORE_FILE], removed), verify_scope.STORAGE)
        self.assertEqual(verify_scope.classify([UI_FILE, "client/engine/model/x.kt"], removed), verify_scope.PROTOCOL)
        self.assertEqual(verify_scope.classify([UI_FILE, "server/a.go"], removed), verify_scope.UI_PRIVATE)

    def test_a_declaration_is_public_unless_private_or_internal(self):
        for line in ("fun a(x: Int) {", "@Composable fun Card(", "    override fun draw() {", "data class A(",
                     "    val title: String,", "    x: Int = 0,", "): Foo {", "val top = 1", "    const val K = 1", "interface B {"):
            self.assertTrue(verify_scope.public_declaration(line), line)
        for line in ("private fun a() {", "internal class A", "    private val x: Int,", "    val local = compute(1)", "    val y: Int = other(1,",
                     "    Text(\"a\")", "    return x", "        modifier = Modifier.padding(4.dp),", "// fun note"):
            self.assertFalse(verify_scope.public_declaration(line), line)


class RemovedLinesTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.git("init", "-q", "-b", "master")
        self.git("config", "user.email", "t@t")
        self.git("config", "user.name", "t")
        (self.root / "A.kt").write_text("fun a() {\n    val x = 1\n    use(x)\n}\n")
        (self.root / "B.kt").write_text("fun b() {}\n")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "base")

    def tearDown(self):
        shutil.rmtree(self.root)

    def git(self, *args):
        subprocess.run(["git", "-C", str(self.root), *args], check=True, capture_output=True)

    def test_the_removed_lines_of_a_working_tree_edit(self):
        (self.root / "A.kt").write_text("fun a() {\n    val x = 2\n    use(x)\n}\n")
        removed = verify_scope.removed_lines(["A.kt", "B.kt"], root=self.root)
        self.assertEqual(removed, {"A.kt": ["    val x = 1"]})

    def test_a_new_file_has_no_removed_lines_and_an_unchanged_one_is_left_out(self):
        (self.root / "C.kt").write_text("fun c() {}\n")
        removed = verify_scope.removed_lines(["B.kt", "C.kt"], root=self.root)
        self.assertEqual(removed, {"C.kt": []})

    def test_a_path_restored_to_the_merge_base_content_on_a_branch_has_no_removed_lines(self):
        self.git("switch", "-q", "-c", "lane")
        (self.root / "A.kt").write_text("fun a(y: Int) {\n}\n")
        self.git("commit", "-qam", "edit")
        self.git("checkout", "-q", "master", "--", "A.kt")
        self.assertEqual(verify_scope.removed_lines(["A.kt", "B.kt"], root=self.root), {"A.kt": [], "B.kt": []})

    def test_an_unchanged_path_between_two_given_revisions_has_no_removed_lines(self):
        (self.root / "A.kt").write_text("fun a(y: Int) {\n}\n")
        self.git("commit", "-qam", "edit")
        self.assertEqual(verify_scope.removed_lines(["B.kt"], base="HEAD^", head="HEAD", root=self.root), {"B.kt": []})

    def test_a_deleted_file_removes_all_its_lines(self):
        (self.root / "B.kt").unlink()
        self.assertEqual(verify_scope.removed_lines(["B.kt"], root=self.root), {"B.kt": ["fun b() {}"]})

    def test_a_committed_edit_is_read_between_two_revisions(self):
        (self.root / "A.kt").write_text("fun a(y: Int) {\n    val x = 1\n    use(x)\n}\n")
        self.git("commit", "-qam", "edit")
        removed = verify_scope.removed_lines(["A.kt"], base="HEAD^", head="HEAD", root=self.root)
        self.assertEqual(removed, {"A.kt": ["fun a() {"]})

    def test_a_committed_edit_on_master_without_a_base_is_unknown(self):
        (self.root / "A.kt").write_text("fun a(y: Int) {\n    val x = 1\n    use(x)\n}\n")
        self.git("commit", "-qam", "edit")
        self.assertEqual(verify_scope.removed_lines(["A.kt"], root=self.root), {})

    def test_a_removed_line_starting_with_dashes_is_not_a_file_header(self):
        (self.root / "A.kt").write_text("fun a() {\n    val x = 1\n    use(x)\n}\n// -- c\n")
        self.git("commit", "-qam", "comment")
        (self.root / "A.kt").write_text("fun a() {\n    val x = 1\n    use(x)\n}\n")
        self.assertEqual(verify_scope.removed_lines(["A.kt"], root=self.root), {"A.kt": ["// -- c"]})


class SlowTestsTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        (self.root / "client/ui/screens").mkdir(parents=True)
        (self.root / "client/ui/screens/slow-tests.txt").write_text("# header\nNoticeTest.twitchy\nNoticeTest.other\nRoomSwipeTest.scan\nTileTextFitMatrixTest\n")

    def tearDown(self):
        shutil.rmtree(self.root)

    def test_a_ui_path_skips_the_listed_slow_tests(self):
        args, notes = verify_scope.slow_test_args([UI_FILE], self.root)
        self.assertEqual(args, ["-PslowTests=skip"])
        self.assertIn("3 slow test classes of screens", notes[0])

    def test_a_touched_file_keeps_the_slow_classes_its_name_starts(self):
        args, _ = verify_scope.slow_test_args(["client/ui/screens/src/commonMain/kotlin/app/fresence/ui/TileTextFit.kt",
                                               "client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/NoticeTest.kt"], self.root)
        self.assertEqual(args, ["-PslowTests=skip", "-PslowTestsKeep=NoticeTest,TileTextFitMatrixTest"])

    def test_a_touched_test_file_does_not_bring_back_its_quarantined_nightly_methods(self):
        (self.root / "client/ui/card").mkdir()
        (self.root / "client/ui/card/nightly-tests.txt").write_text("# header\nPictureTest\nOtherTest.one\n")
        args, notes = verify_scope.slow_test_args(["client/ui/card/src/jvmTest/kotlin/app/fresence/ui/card/PictureTest.kt"], self.root)
        self.assertEqual(args, [])
        self.assertEqual(notes, [])

    def test_the_real_nightly_lists_name_test_classes_that_exist(self):
        for module in ("card", "media", "screens"):
            sources = "\n".join(p.read_text() for part in ("jvmTest", "commonTest") for p in (verify_scope.ROOT / verify_scope.MODULE_DIRS[module] / "src" / part).rglob("*.kt"))
            for name in verify_scope.nightly_classes(module):
                self.assertRegex(sources, rf"class {name}\b", name)
        desktop = "\n".join(p.read_text() for part in ("snapshot", "test") for p in (verify_scope.ROOT / "client/apps/desktop/src" / part).rglob("*.kt"))
        for name in verify_scope.nightly_classes("desktopApp"):
            self.assertRegex(desktop, rf"class {name}\b", name)

    def real_card_args(self, path):
        return verify_scope.slow_test_args([path], verify_scope.ROOT)[0]

    def test_a_sky_painter_file_keeps_precipitation_edge_test(self):
        args = self.real_card_args("client/ui/card/src/commonMain/kotlin/app/fresence/card/sky/SkyPainter.kt")
        self.assertEqual(args, ["-PslowTests=skip", "-PslowTestsKeep=PrecipitationEdgeTest"])

    def test_an_unrelated_card_file_leaves_precipitation_edge_test_skipped(self):
        args = self.real_card_args("client/ui/card/src/commonMain/kotlin/app/fresence/ui/card/PersonCard.kt")
        self.assertEqual(args, ["-PslowTests=skip"])

    def test_precipitation_edge_test_file_keeps_its_own_class(self):
        args = self.real_card_args("client/ui/card/src/jvmTest/kotlin/app/fresence/ui/card/PrecipitationEdgeTest.kt")
        self.assertEqual(args, ["-PslowTests=skip", "-PslowTestsKeep=PrecipitationEdgeTest"])

    def test_the_real_card_list_names_test_classes_that_exist(self):
        sources = "\n".join(p.read_text() for p in (verify_scope.ROOT / "client/ui/card/src/jvmTest").rglob("*.kt"))
        for name in verify_scope.slow_classes("card"):
            self.assertRegex(sources, rf"class {name}\b", name)
        for name, globs in verify_scope.declared_inputs("card").items():
            self.assertIn(name, verify_scope.slow_classes("card"))
            for glob in globs:
                self.assertTrue(list(verify_scope.ROOT.glob(glob)), glob)

    def test_a_module_without_a_list_skips_nothing(self):
        self.assertEqual(verify_scope.slow_test_args([CORE_FILE], self.root), ([], []))

    def test_the_real_list_names_test_classes_that_exist(self):
        tests = verify_scope.ROOT / "client/ui/screens/src/jvmTest"
        sources = "\n".join(p.read_text() for p in tests.rglob("*.kt"))
        for name in verify_scope.slow_classes("screens"):
            self.assertRegex(sources, rf"class {name}\b", name)


if __name__ == "__main__":
    unittest.main()
