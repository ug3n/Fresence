# /// script
# requires-python = ">=3.11"
# ///
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import build_digest  # noqa: E402

LOGS = Path(__file__).parent / "build-logs"


TESTDATA = Path(__file__).parents[1] / "test" / "testdata"


def digest(name):
    return build_digest.digest((LOGS / name).read_text())


def entries(text):
    return [{"check": build_digest.check_name(f), "line": f.line()} for f in build_digest.failures(text)[0]]


def against_master(name, red):
    return build_digest.digest_against_master((TESTDATA / name).read_text(), entries((TESTDATA / red).read_text()), "abc12345")


class DigestTest(unittest.TestCase):
    def snapshot_log(self, task, classes):
        return "\n".join(f"{name} > wideRoom FAILED\n"
                         f"    java.lang.AssertionError: Roborazzi: client/apps/desktop/snapshots/{name}/wideRoom.png is changed.\n"
                         for name in classes) + f"\n> Task {task} FAILED\n"

    def test_snapshot_only_failures_give_one_record_command_for_all_classes_in_both_tasks(self):
        text = self.snapshot_log(":desktopApp:test", ["StickerTest", "StickerTest"]) + \
            self.snapshot_log(":desktopApp:verifyRoborazziJvm", ["DayStorySnapshotTest", "OtherSnapshotTest"])
        self.assertEqual(build_digest.snapshot_record_hint(text), [
            "tools/build/gradle :desktopApp:recordRoborazziJvm --tests '*.DayStorySnapshotTest' --tests '*.OtherSnapshotTest' --tests '*.StickerTest'",
            "Record these snapshots, then run tools/test/verify once."])

    def test_record_command_includes_classes_beyond_the_digest_limit(self):
        names = [f"Snapshot{i}Test" for i in range(60)]
        hint = build_digest.snapshot_record_hint(self.snapshot_log(":desktopApp:test", names))
        self.assertEqual(hint[0].count("--tests"), 60)
        self.assertTrue(all(f"*.{name}'" in hint[0] for name in names))

    def test_mixed_failures_and_non_diff_snapshot_assertions_give_no_record_advice(self):
        snapshots = self.snapshot_log(":desktopApp:test", ["StickerTest"])
        for extra in ("> Task :screens:compileKotlinJvm FAILED\n",
                      "BadTest > broken FAILED\n    java.lang.AssertionError: timeout\n> Task :desktopApp:test FAILED\n"):
            self.assertEqual(build_digest.snapshot_record_hint(snapshots + extra), [])
        self.assertEqual(build_digest.snapshot_record_hint(snapshots.replace("Roborazzi:", "snapshot_bytes_differ:")), [])
        self.assertEqual(build_digest.snapshot_record_hint("BUILD SUCCESSFUL\n"), [])

    def test_failing_test_names_class_test_failure_and_frame(self):
        lines = digest("failing-test.txt")
        self.assertEqual(lines[0], "failed: :desktopApp:test :screens:jvmTest")
        self.assertIn("FlyoutStatusTest > theStatusRowOpensTheEditorPanel: androidx.compose.ui.test.ComposeTimeoutException: "
                      "Condition still not satisfied after 10000 ms (FlyoutStatusTest.kt:75)", lines)
        self.assertIn("UiRatchetsTest > collectAsStateDoesNotGrow: java.lang.AssertionError: collectAsState calls: 4, ceiling 2; "
                      "use collectAsStateWithLifecycle on Android (UiRatchetsTest.kt:24)", lines)

    def test_platform_suffix_assigns_a_test_to_its_task(self):
        tasks = build_digest.by_task((LOGS / "failing-test.txt").read_text())
        self.assertEqual([f["name"] for f in tasks[":screens:jvmTest"]], ["UiRatchetsTest > collectAsStateDoesNotGrow"])
        self.assertEqual([f["name"] for f in tasks[":desktopApp:test"]], ["FlyoutStatusTest > theStatusRowOpensTheEditorPanel"])

    def test_a_test_failing_after_its_task_failed_line_belongs_to_that_task(self):
        log = ("> Task :model:jvmTest FAILED\nPicked up JAVA_TOOL_OPTIONS: -Djava.io.tmpdir=/var/tmp/x\n\n"
               "CardFallbackTest[jvm] > everyKind[jvm] FAILED\n    java.lang.AssertionError: boom\n\nBUILD FAILED in 5s\n")
        found, _ = build_digest.parse(log)
        self.assertEqual([(f.kind, f.task, f.name) for f in found], [("test", ":model:jvmTest", "CardFallbackTest > everyKind")])

    def test_compile_error_has_relative_file_line_and_message(self):
        lines = digest("compile-error.txt")
        self.assertEqual(lines[0], "failed: :desktopApp:compileSnapshotKotlin")
        self.assertEqual(lines[1], "e: client/apps/desktop/src/snapshot/kotlin/app/fresence/desktop/snapshot/PlacesAppSnapshotTest.kt:34 "
                                   "Unresolved reference 'PlacesFrame'.")
        self.assertFalse(any("What went wrong" in line or "Execution failed" in line for line in lines))

    def test_ktlint_keeps_the_first_line_of_a_compose_message(self):
        lines = digest("ktlint.txt")
        self.assertIn("client/ui/card/src/androidMain/kotlin/app/fresence/ui/card/Clip.android.kt:263:70 "
                      "Lambda parameters in a composable function should be in present tense, not past tense.", lines)
        self.assertFalse(any(line.startswith(("Examples:", "See https")) for line in lines))
        self.assertFalse(any("/home/" in line for line in lines))

    def test_lint_error_is_listed_once(self):
        lines = digest("lint.txt")
        shell = [line for line in lines if "Shell.kt:247" in line]
        self.assertEqual(shell, ["lint client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Shell.kt:247: StateFlow.value should not be called "
                                 "within composition [StateFlowValueCalledInComposition from androidx.compose.runtime]"])

    def test_roborazzi_change_names_the_image(self):
        lines = digest("roborazzi.txt")
        self.assertIn("SharedHeaderSnapshotTest > newPollDark: java.lang.AssertionError: Roborazzi: "
                      "client/apps/desktop/snapshots/SharedHeaderSnapshotTest/newPollDark.png is changed. (SnapshotRule.kt:139)", lines)

    def test_many_failures_stay_within_the_limit_and_count_the_rest(self):
        lines = digest("many-failures.txt")
        self.assertLessEqual(len(lines), build_digest.LIMIT)
        self.assertEqual(lines[-1], f"  and {120 - (build_digest.LIMIT - 2)} more failed tests")

    def test_unrecognised_failure_carries_gradles_text(self):
        lines = digest("unrecognised.txt")
        self.assertEqual(lines, ["failed: :desktopApp:test", "Execution failed for task ':desktopApp:test'.",
                                 "  > No tests found for given includes: [*SnapshotSuiteTest*](--tests filter)"])

    def test_go_failure_names_test_package_and_message(self):
        self.assertEqual(digest("go-failure.txt"), [
            "TestKotlinTypesAreFresh (protocol/internal/kotlingen): main_test.go:26: "
            "../client/engine/model/src/commonMain/kotlin/app/fresence/protocol/TileRules.kt is stale, run go generate ./protocol"])

    def test_tests_come_last(self):
        text = (LOGS / "compile-error.txt").read_text() + (LOGS / "failing-test.txt").read_text()
        lines = build_digest.digest(text)
        kinds = [("test" if " > " in line else "other") for line in lines[1:] if not line.startswith(" ")]
        self.assertEqual(kinds, sorted(kinds, key=lambda k: k == "test"))

    def test_only_the_last_attempt_counts(self):
        text = (LOGS / "compile-error.txt").read_text() + f"\n{build_digest.ATTEMPT}2\nBUILD SUCCESSFUL in 3s\n"
        self.assertEqual(build_digest.digest(text), [])

    def test_a_test_that_passed_on_retry_is_flaky_not_failed(self):
        lines = digest("flaky-retry.txt")
        self.assertIn("MediaFilesTest > aFileLivesWhilePostIsLive passed on retry", lines)
        self.assertFalse(any("ComposeTimeoutException" in line for line in lines))
        self.assertEqual(sum("NoticeTest" in line for line in lines), 1)
        self.assertEqual(lines[-1], "MediaFilesTest > aFileLivesWhilePostIsLive passed on retry")

    def test_flaky_tests_stay_off_the_boards_failures(self):
        tasks = build_digest.by_task((LOGS / "flaky-retry.txt").read_text())
        self.assertEqual([f["name"] for f in tasks[":screens:jvmTest"]], ["NoticeTest > aNewNoticeReplacesTheShownOneAtOnce"])

    def test_a_passing_run_lists_its_flaky_tests(self):
        self.assertEqual(build_digest.digest("> Task :screens:jvmTest\nflaky_test A > b\n\nBUILD SUCCESSFUL in 40s\n"), ["A > b passed on retry"])

    def test_failures_all_held_by_the_record_collapse_to_one_line_per_kind(self):
        self.assertEqual(against_master("verify-run-all-at-base.txt", "verify-base-core-test.txt"), ["1 failed tests"])
        two_kinds = against_master("verify-run-new-ktlint.txt", "verify-run-new-ktlint.txt")
        self.assertEqual(two_kinds, ["1 ktlint violations", "1 failed tests"])

    def test_new_failures_come_first_and_masters_are_counted(self):
        lines = against_master("verify-run-new-ktlint.txt", "verify-base-core-test.txt")
        self.assertEqual(lines[:3], ["new against master abc12345:", "failed: :screens:ktlintCommonMainSourceSetCheck",
                                     "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/rooms/FreshPill.kt:16:1 Unused import"])
        self.assertEqual(lines[-1], "and 1 that are also red on master")
        self.assertFalse(any("SourceRulesTest" in line for line in lines))

    def test_a_flaky_test_is_listed_but_never_counted_against_either_side(self):
        lines = against_master("verify-run-new-ktlint.txt", "verify-base-core-test.txt")
        self.assertIn("MediaFilesTest > aFileLivesWhileItsPostIsLiveAndGoesWhenThePostLeavesTheModel passed on retry", lines)
        self.assertEqual(against_master("verify-run-all-at-base.txt", "verify-base-core-test.txt"), ["1 failed tests"])

    def test_with_no_record_entries_the_digest_is_plain(self):
        text = (TESTDATA / "verify-run-new-ktlint.txt").read_text()
        self.assertEqual(build_digest.digest_against_master(text, [], "abc12345"), build_digest.digest(text))

    def test_the_same_test_with_another_first_line_is_new(self):
        text = (TESTDATA / "verify-run-all-at-base.txt").read_text()
        held = [{**e, "line": e["line"].replace("rule 5", "rule 6")} for e in entries(text)]
        new, old, _, _ = build_digest.against_master(text, held)
        self.assertEqual(([f.name for f in new], old), (["SourceRulesTest > rule05ClientTestsWaitWithoutSleeping"], []))

    def test_shifted_line_numbers_are_the_same_failure(self):
        text = "e: file:///x/client/ui/screens/src/commonMain/kotlin/A.kt:12:5 Unresolved reference 'b'.\n> Task :screens:compileKotlinJvm FAILED\nBUILD FAILED\n"
        held = [{"check": ":screens:compileKotlinJvm /x/client/ui/screens/src/commonMain/kotlin/A.kt:40", "line": "e: /x/client/ui/screens/src/commonMain/kotlin/A.kt:40 Unresolved reference 'b'."}]
        self.assertEqual(len(build_digest.against_master(text, held)[1]), 1, entries(text))

    def test_check_names_and_kinds_of_the_record(self):
        text = ("> Task :screens:jvmTest\napp.fresence.ui.FooTest[jvm] > barBaz[jvm] FAILED\n    java.lang.AssertionError: boom\n\n> Task :screens:jvmTest FAILED\n"
                "> Task :desktopApp:verifyRoborazziJvm\nRoomShot > wide FAILED\n    AssertionError: x\n\n> Task :desktopApp:verifyRoborazziJvm FAILED\n"
                "> Task :androidApp:lintVitalRelease FAILED\nBUILD FAILED\n")
        found = build_digest.failures(text)[0]
        self.assertEqual([(build_digest.check_name(f), build_digest.record_kind(f)) for f in found],
                         [(":screens:jvmTest app.fresence.ui.FooTest.barBaz", "test"), (":desktopApp:verifyRoborazziJvm RoomShot.wide", "snapshot"),
                          (":androidApp:lintVitalRelease", "task")])

    def test_a_failed_class_of_a_ui_part_belongs_to_the_part_task(self):
        text = "> Task :screens:jvmTestRoom\nRoomTest[jvm] > opens[jvm] FAILED\n    java.lang.AssertionError: boom\n\n> Task :screens:jvmTestRoom FAILED\nBUILD FAILED\n"
        found = build_digest.failures(text)[0]
        self.assertEqual([build_digest.check_name(f) for f in found], [":screens:jvmTestRoom RoomTest.opens"])
        self.assertTrue(build_digest.is_store_task(found[0].task))

    def test_a_run_with_only_flaky_tests_keeps_the_plain_digest(self):
        text = "> Task :screens:jvmTest\nflaky_test A > b\nBUILD SUCCESSFUL in 40s\n"
        self.assertEqual(build_digest.digest_against_master(text, [{"check": "x", "line": "y"}], "abc12345"), ["A > b passed on retry"])

    def test_a_failed_task_without_a_parsed_failure_counts_as_a_failure(self):
        text = "> Task :desktopApp:test FAILED\nBUILD FAILED in 1m\n"
        new, old, _, _ = build_digest.against_master(text, entries("> Task :screens:jvmTest FAILED\nBUILD FAILED in 1m\n"))
        self.assertEqual(([f.task for f in new], old), ([":desktopApp:test"], []))

    def test_the_logs_of_two_shards_report_each_failed_test_once_under_the_task(self):
        failed = "> Task :screens:jvmTest\n\nRoomTest[jvm] > opens[jvm] FAILED\n    java.lang.AssertionError: boom\n\n> Task :screens:jvmTest FAILED\nBUILD FAILED in 1m\n"
        passed = "> Task :screens:jvmTest\n\nBUILD SUCCESSFUL in 1m\n"
        text = failed + passed + failed.replace("RoomTest", "HoldTest")
        tasks = build_digest.by_task(text)
        self.assertEqual(sorted(f["name"] for f in tasks[":screens:jvmTest"]), ["HoldTest > opens", "RoomTest > opens"])
        self.assertEqual(list(dict.fromkeys(build_digest.failures(text)[2])), [":screens:jvmTest"])

    def leaked_log(self, suppressed):
        blocks = "".join(f"        Suppressed: java.lang.IllegalStateException: leak {n}\n" +
                         "".join(f"            at app.fresence.core.Leak{n}.frame{k}(Leak{n}.kt:{k})\n" for k in range(1, 7))
                         for n in range(suppressed))
        return ("> Task :core:jvmTest\n\nSystemMetricsTest[jvm] > samples[jvm] FAILED\n"
                "    kotlinx.coroutines.test.UncaughtExceptionsBeforeTest: There were uncaught exceptions before the test started.\n"
                "        at app//kotlinx.coroutines.test.TestScopeImpl.enter(TestScope.kt:276)\n"
                + blocks + "\n> Task :core:jvmTest FAILED\nBUILD FAILED in 1m\n")

    def test_suppressed_blocks_of_a_failed_test_keep_their_header_and_first_three_frames(self):
        lines = build_digest.digest(self.leaked_log(2))
        for n in range(2):
            at = lines.index(f"  Suppressed: java.lang.IllegalStateException: leak {n}")
            self.assertEqual(lines[at + 1:at + 4], [f"    at app.fresence.core.Leak{n}.frame{k}(Leak{n}.kt:{k})" for k in (1, 2, 3)])
            self.assertNotIn(f"    at app.fresence.core.Leak{n}.frame4(Leak{n}.kt:4)", lines)

    def test_caused_by_lines_are_kept_with_the_suppressed_ones(self):
        log = self.leaked_log(1).replace("\n> Task :core:jvmTest FAILED",
                                         "        Caused by:\n        java.io.IOException: disk\n            at a.B.c(B.kt:1)\n\n> Task :core:jvmTest FAILED")
        lines = build_digest.digest(log)
        self.assertIn("  Caused by: java.io.IOException: disk", lines)
        self.assertIn("    at a.B.c(B.kt:1)", lines)

    def test_a_failure_without_suppressed_or_caused_by_blocks_is_one_line(self):
        log = self.leaked_log(0)
        self.assertEqual(build_digest.digest(log), ["failed: :core:jvmTest", "SystemMetricsTest > samples: "
                         "kotlinx.coroutines.test.UncaughtExceptionsBeforeTest: There were uncaught exceptions before the test started."])

    def test_the_lines_of_one_test_are_capped(self):
        found, _ = build_digest.parse(self.leaked_log(30))
        self.assertLessEqual(len(found[0].rows()), build_digest.TEST_LINES)
        self.assertEqual(found[0].extra[0], "Suppressed: java.lang.IllegalStateException: leak 0")

    def test_a_red_answered_from_the_store_is_named_by_the_task_of_the_store(self):
        stored = "> Task :screens:jvmTest FAILED\nMediaNeighbourClipTest[jvm] > aClip FAILED\n    ComposeTimeoutException (from store)\n"
        found, _, failed = build_digest.failures(stored)
        self.assertEqual([build_digest.check_name(f) for f in found], [":screens:jvmTest MediaNeighbourClipTest.aClip"])
        self.assertEqual(failed, [":screens:jvmTest"])

    def test_a_record_entry_written_without_the_task_holds_the_failure_of_the_same_test(self):
        stored = "> Task :screens:jvmTest FAILED\nMediaNeighbourClipTest[jvm] > aClip FAILED\n    ComposeTimeoutException (from store)\n"
        found, _, _ = build_digest.failures(stored)
        legacy = {"check": "MediaNeighbourClipTest.aClip", "kind": "test", "line": found[0].line()}
        self.assertTrue(build_digest.held_by(found[0], legacy))
        self.assertFalse(build_digest.held_by(found[0], {**legacy, "check": "OtherTest.aClip"}))

    def test_a_record_entry_and_a_cost_row_under_an_old_module_name_match_the_renamed_task(self):
        stored = "> Task :screens:jvmTest FAILED\nMediaNeighbourClipTest[jvm] > aClip FAILED\n    ComposeTimeoutException (from store)\n"
        found, _, _ = build_digest.failures(stored)
        old = {"check": ":ui:jvmTest MediaNeighbourClipTest.aClip", "kind": "test", "line": found[0].line()}
        self.assertTrue(build_digest.held_by(found[0], old))
        self.assertEqual(build_digest.canonical_task(":ui:jvmTestCard"), ":screens:jvmTest")
        self.assertEqual(build_digest.canonical_task(":ui-kit:jvmTest"), ":design:jvmTest")
        self.assertEqual(build_digest.canonical_task(":protocol:jvmTest"), ":model:jvmTest")
        self.assertEqual(build_digest.canonical_task(":arch-test:test"), ":architecture:test")

    def test_a_path_of_another_worktree_is_made_relative(self):
        for top in ("client/ui/screens", "app/ui"):
            self.assertEqual(build_digest.relative(f"e: file:///home/a/repo/.claude/worktrees/w1/{top}/src/A.kt:3:1 x"), f"e: {top}/src/A.kt:3:1 x")

    def test_a_passing_log_has_no_digest(self):
        self.assertEqual(build_digest.digest("> Task :screens:jvmTest\n\nBUILD SUCCESSFUL in 40s\n"), [])


if __name__ == "__main__":
    unittest.main()
