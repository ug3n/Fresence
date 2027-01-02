# /// script
# requires-python = ">=3.11"
# ///
import datetime
import fcntl
import json
import os
import re
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
import impact_map  # noqa: E402
import verify_stamps  # noqa: E402

TESTDATA = Path(__file__).parent / "testdata"
FULL = [":core:test", ":screens:jvmTest", "ktlintCheck"]
PASSING_LOG = "> Task :core:test\n> Task :screens:jvmTest\n> Task :screens:ktlintCheck\n> Task :core:ktlintCheck\nBUILD SUCCESSFUL in 90s\n"
FAILING_TEST_LOG = ("> Task :screens:ktlintCheck\n> Task :core:test\n> Task :screens:jvmTest FAILED\n"
                    "RoomTest > opens FAILED\nBUILD FAILED in 90s\n")
RED_LOG = ("> Task :screens:ktlintCheck\n> Task :core:test\n> Task :screens:jvmTest\nRoomTest[jvm] > opens[jvm] FAILED\n    boom\n"
           "> Task :screens:jvmTest FAILED\nBUILD FAILED in 90s\n")


class StampTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())

    def write(self, log_text, status, statuses, checks, go_result="", name="a"):
        log = self.dir / f"{name}.log"
        log.write_text(log_text)
        out = self.dir / f"{name}.json"
        verify_stamps.write(out, log, "head", "tree", str(status), statuses, go_result, "here+primarypc", checks, ["client/x.kt"])
        return json.loads(out.read_text())

    def test_pass(self):
        stamp = self.write(PASSING_LOG, 0, "0", FULL)
        self.assertEqual(stamp["results"], {":core:test": "pass", ":screens:jvmTest": "pass", "ktlintCheck": "pass"})
        self.assertEqual((stamp["checks"], stamp["status"], stamp["hosts"], stamp["reusable"]), (FULL, 0, ["here", "primarypc"], True))

    def test_classes_answered_by_the_result_store_are_counted_in_the_stamp(self):
        note = "tools/build/gradle: from store: 5 :screens:jvmTest classes, 4 green, 1 red (RoomTest), --no-reuse runs them\n"
        stamp = self.write(note + PASSING_LOG + note.replace("5 ", "2 ").replace("4 green, 1 red", "2 green, 0 red"), 0, "0", FULL)
        self.assertEqual(stamp["from_store"], {"classes": 7, "green": 6, "red": 1})
        self.assertEqual(stamp["results"][":screens:jvmTest"], "pass")

    def test_a_run_the_store_did_not_answer_has_no_store_count(self):
        self.assertNotIn("from_store", self.write(PASSING_LOG, 0, "0", FULL))

    def test_failing_test_leaves_ktlint_passing(self):
        stamp = self.write(FAILING_TEST_LOG, 1, "1", FULL)
        self.assertEqual(stamp["results"], {":core:test": "pass", ":screens:jvmTest": "fail", "ktlintCheck": "pass"})
        self.assertTrue(stamp["reusable"])

    def test_a_shard_that_failed_keeps_the_task_failed_when_a_later_shard_passed(self):
        log = FAILING_TEST_LOG + "> Task :core:test\n> Task :screens:jvmTest\nBUILD SUCCESSFUL in 90s\n"
        stamp = self.write(log, 1, "1 0", FULL)
        self.assertEqual(stamp["results"][":screens:jvmTest"], "fail")

    def test_failed_bare_task(self):
        stamp = self.write("> Task :card:ktlintCheck FAILED\nBUILD FAILED\n", 1, "1", ["ktlintCheck"])
        self.assertEqual(stamp["results"], {"ktlintCheck": "fail"})

    def test_failed_source_set_check_fails_ktlint(self):
        log = "> Task :core:ktlintCheck\n> Task :screens:ktlintCommonMainSourceSetCheck FAILED\nBUILD FAILED\n"
        stamp = self.write(log, 1, "1", ["ktlintCheck"])
        self.assertEqual(stamp["results"], {"ktlintCheck": "fail"})

    def test_go_only(self):
        stamp = self.write("ok  \tgithub.com/ug3n/Fresence/server\n", 0, "", ["go"], go_result="pass")
        self.assertEqual((stamp["results"], stamp["checks"], stamp["reusable"]), ({"go": "pass"}, ["go"], True))

    def test_skipped_task_is_neither_pass_nor_fail(self):
        checks = [":core:test", ":desktopApp:verifyRoborazziJvm"]
        log = self.dir / "s.log"
        log.write_text("> Task :core:test FAILED\nBUILD FAILED\n")
        out = self.dir / "s.json"
        verify_stamps.write(out, log, "head", "tree", "1", "1", "", "here", checks, [], skipped=[":desktopApp:verifyRoborazziJvm"])
        stamp = json.loads(out.read_text())
        self.assertEqual(stamp["results"], {":core:test": "fail"})
        self.assertEqual(stamp["skipped"], [":desktopApp:verifyRoborazziJvm"])

    def test_filtered_run_has_no_task_results(self):
        stamp = self.write(FAILING_TEST_LOG, 1, "1", [":screens:jvmTest", "--tests", "*Room*"])
        self.assertEqual(stamp["results"], {})

    def test_outside_causes_are_not_reusable(self):
        for status in (69, 75, 130, 137, 143, 255):
            with self.subTest(status=status):
                self.assertFalse(self.write(PASSING_LOG, status, f"0 {status}", FULL)["reusable"])
        for line in ("Caused by: java.io.EOFException", "Process 'Gradle Test Executor 3' finished with non-zero exit value 137",
                     "> Timeout has been exceeded", "Gradle build daemon disappeared unexpectedly (it may have been killed)",
                     "> Timeout waiting to lock journal cache (/g/caches/journal-1). It is currently in use by another process."):
            with self.subTest(line=line):
                self.assertFalse(self.write(FAILING_TEST_LOG + line + "\n", 1, "1", FULL)["reusable"])

    def test_a_red_run_that_could_not_start_a_process_is_not_reusable(self):
        for line in ("> A problem occurred starting process 'command 'go''",
                     "Caused by: net.rubygrapefruit.platform.NativeException: Could not start 'go'\n"
                     "Caused by: java.io.IOException: Cannot run program \"go\" (in directory \"/repo\"): error=2, No such file or directory"):
            with self.subTest(line=line):
                log = "> Task :core:buildFresenceNext FAILED\n" + line + "\n"
                self.assertFalse(self.write(log, 1, "1", [":core:test"])["reusable"])

    def test_a_run_that_passed_on_an_infrastructure_retry_is_not_reusable(self):
        line = "tools/build/gradle: attempt 2, infrastructure retry after daemon_disappeared\n"
        self.assertFalse(self.write(PASSING_LOG + line, 0, "0", FULL)["reusable"])

    def test_a_run_that_left_out_a_slow_test_rise_held_by_master_is_not_reusable(self):
        line = "slow_test_ratchet_left_out subject=TileTextFitTest rule=class_grew_over_20_percent master_seconds=15.5\n"
        self.assertFalse(self.write(PASSING_LOG + line, 4, "4", FULL)["reusable"])

    def test_suspend_timeouts_are_not_test_failures(self):
        stamp = self.write(FAILING_TEST_LOG, 75, "1 75", FULL)
        self.assertEqual(stamp["results"], {})
        self.assertFalse(stamp["reusable"])

    def test_eof_thrown_by_a_test_is_its_own_failure(self):
        log = FAILING_TEST_LOG + "    java.io.EOFException at RoomTest.kt:40\n"
        self.assertTrue(self.write(log, 1, "1", FULL)["reusable"])


class FindTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.now = datetime.datetime(2026, 11, 13, 12, tzinfo=datetime.UTC)

    def stamp(self, name, hours_ago=1, tree="tree", checks=FULL, reusable=True, status=1, **extra):
        stamp = {"time": (self.now - datetime.timedelta(hours=hours_ago)).isoformat(), "head": "h", "tree": tree,
                 "paths": [], "results": {}, "status": status, "hosts": ["here"], "reusable": reusable, **extra}
        if checks is not None:
            stamp["checks"] = checks
        (self.dir / f"{name}.json").write_text(json.dumps(stamp))

    def find(self, tree="tree", checks=FULL):
        hit = verify_stamps.find(self.dir, tree, checks, now=self.now)
        return hit and hit[0]

    def test_hit_takes_the_newest(self):
        self.stamp("old", hours_ago=3)
        self.stamp("new", hours_ago=2)
        self.assertEqual(self.find(), "new")

    def test_miss_on_tree(self):
        self.stamp("a")
        self.assertIsNone(self.find(tree="other"))

    def test_go_only_does_not_answer_the_full_set(self):
        self.stamp("a", checks=["go"])
        self.assertIsNone(self.find(checks=FULL + ["go"]))

    def test_full_set_with_one_more_task(self):
        self.stamp("a")
        self.assertIsNone(self.find(checks=FULL + [":desktopApp:test"]))

    def test_too_old(self):
        self.stamp("a", hours_ago=25)
        self.assertIsNone(self.find())

    def test_not_reusable(self):
        self.stamp("a", reusable=False)
        self.assertIsNone(self.find())

    def test_stamp_without_checks(self):
        self.stamp("a", checks=None)
        self.assertIsNone(self.find())

    def test_a_red_set_is_not_reused_once_its_failed_class_passed_alone_on_the_same_tree(self):
        self.stamp("set", hours_ago=3, results={":core:test": "fail", ":screens:jvmTest": "pass", "ktlintCheck": "pass"})
        self.stamp("alone", hours_ago=2, checks=[":core:test", "--tests", "*.PushScenarioTest*"], status=0)
        self.assertIsNone(self.find())

    def test_a_red_set_is_reused_when_the_later_green_is_of_a_task_it_passed_or_another_tree(self):
        self.stamp("set", hours_ago=3, results={":core:test": "fail", ":screens:jvmTest": "pass", "ktlintCheck": "pass"})
        self.stamp("ui", hours_ago=2, checks=[":screens:jvmTest"], status=0)
        self.stamp("elsewhere", hours_ago=2, tree="other", checks=[":core:test"], status=0)
        self.assertEqual(self.find(), "set")

    def test_a_green_before_the_red_set_does_not_unmake_it(self):
        self.stamp("alone", hours_ago=4, checks=[":core:test"], status=0)
        self.stamp("set", hours_ago=3, results={":core:test": "fail"})
        self.assertEqual(self.find(), "set")

    def test_a_red_set_of_another_batch_tree_is_not_reused(self):
        self.stamp("set", tree="batch-a-and-b", results={":core:test": "fail"})
        self.assertIsNone(self.find(tree="batch-a"))

    def test_a_timed_out_run_is_not_reused(self):
        log = self.dir / "t.log"
        log.write_text("> Task :screens:jvmTest\n")
        verify_stamps.write(self.dir / "t.json", log, "head", "tree", "124", "124", "", "here", FULL, [])
        stamp = json.loads((self.dir / "t.json").read_text())
        self.assertEqual((stamp["status"], stamp["reusable"], stamp["results"]), (124, False, {}))
        self.assertIsNone(verify_stamps.find(self.dir, "tree", FULL))


def failed_log(tests, flaky=(), line="boom"):
    failing = "".join(f"{name} > check FAILED\n    java.lang.AssertionError: {line} {name}\n\n" for name in tests)
    retried = "".join(f"flaky_test {name} > check\n" for name in flaky)
    return f"> Task :core:test\n{failing}{retried}> Task :core:test FAILED\nBUILD FAILED in 1m\n"


class SortTest(unittest.TestCase):
    """The base sorting of a failed run against the red master record (build-harness: sorted against the red master record)."""

    def setUp(self):
        self.main = Path(tempfile.mkdtemp())
        self.git("init", "-q", "-b", "master")
        self.red_head = self.commit("red")
        self.base = self.commit("lane base")
        self.record = self.main / "unsynced/check/master/red.json"
        self.record.parent.mkdir(parents=True)
        self.log = self.main / "run.log"

    def git(self, *args):
        return subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-C", str(self.main), *args],
                              check=True, capture_output=True, text=True).stdout.strip()

    def commit(self, name):
        self.git("commit", "-q", "--allow-empty", "-m", name)
        return self.git("rev-parse", "HEAD")

    def red(self, tests, first_red=None, line="boom"):
        found = verify_stamps.build_digest.failures(failed_log(tests, line=line))[0]
        entries = [{"check": verify_stamps.build_digest.check_name(f), "kind": "test", "line": f.line(), "first_red": first_red or self.red_head,
                    "last_pass": None, "commits": [], "logs": [], "time": 1.0} for f in found]
        self.record.write_text(json.dumps({"opened": 1.0, "first_red": first_red or self.red_head, "entries": entries}))

    def sort(self, log, stamp=None):
        self.log.write_text(log)
        return verify_stamps.sort(self.log, self.main, self.base, stamp)

    def digest(self, against, since):
        done = subprocess.run([sys.executable, "-I", str(Path(verify_stamps.__file__).parents[1] / "build" / "build_digest.py"), str(self.log),
                               json.dumps(against), since], capture_output=True, text=True, check=True)
        return done.stdout.splitlines()

    def test_every_failure_is_masters(self):
        self.red([f"T{i}" for i in range(12)])
        mode, also, since, against = self.sort(failed_log([f"T{i}" for i in range(5)]))
        self.assertEqual((mode, also, since), ("same", 5, self.red_head[:9]))
        self.assertEqual(len(against["entries"]), 5)
        self.assertEqual(self.digest(against, since), ["5 failed tests"])

    def test_one_new_failure(self):
        self.red(["T0", "T1", "T2", "T3"])
        mode, also, since, against = self.sort(failed_log(["T0", "T1", "T2", "T3", "Fresh"]))
        self.assertEqual((mode, also), ("new", 4))
        lines = self.digest(against, since)
        self.assertEqual(lines[0], f"new against master {self.red_head[:9]}:")
        self.assertIn("Fresh > check: java.lang.AssertionError: boom Fresh", lines)
        self.assertEqual(lines[-1], "and 4 that are also red on master")

    def test_same_test_another_failure_is_new(self):
        self.red(["T0"], line="expected 3")
        self.assertEqual(self.sort(failed_log(["T0"], line="expected 4"))[:2], ("plain", 0))

    def test_master_is_green(self):
        self.assertEqual(self.sort(failed_log(["T0"]))[:3], ("plain", 0, ""))

    def test_the_base_is_older_than_the_red_head(self):
        self.git("checkout", "-q", "-b", "later")
        later = self.commit("red later")
        self.red(["T0"], first_red=later)
        self.assertEqual(self.sort(failed_log(["T0"]))[0], "plain")

    def test_a_flaky_test_makes_no_run_new(self):
        self.red(["T0"])
        self.assertEqual(self.sort(failed_log(["T0"], flaky=["Wobbly"]))[:2], ("same", 1))

    def test_a_reused_verdict_sorts_against_the_entries_of_its_stamp(self):
        self.red(["T0", "T1"])
        _, _, since, against = self.sort(failed_log(["T0", "T1"]))
        stamp = self.main / "stamp.json"
        verify_stamps.write(stamp, self.log, self.base, "tree", "4", "1", "", "here", FULL, [], against=against)
        self.record.unlink()
        self.assertEqual(self.sort(failed_log(["T0", "T1"]), stamp=stamp), ("same", 2, since, against))
        self.assertEqual(json.loads(stamp.read_text())["status"], 4)

    def test_a_stamp_without_entries_is_sorted_against_the_record(self):
        self.red(["T0"])
        stamp = self.main / "stamp.json"
        stamp.write_text(json.dumps({"status": 1}))
        self.assertEqual(self.sort(failed_log(["T0"]), stamp=stamp)[0], "same")

    def sort_at_base(self, log, base_log, sha=None):
        (self.main / "base.log").write_text(base_log)
        self.log.write_text(log)
        return verify_stamps.sort(self.log, self.main, self.base, None, (self.main / "base.log", sha or self.base))

    def test_a_class_red_at_base_that_the_record_lacks_yet_is_masters(self):
        mode, also, since, against = self.sort_at_base(failed_log(["T0"]), failed_log(["T0"]))
        self.assertEqual((mode, also, since), ("same", 1, self.base[:9]))
        self.assertTrue(against["entries"][0]["at_base"])
        self.assertEqual(self.digest(against, since), ["1 failed tests"])

    def test_a_class_that_passes_at_base_stays_the_lanes_red(self):
        mode, also, _, against = self.sort_at_base(failed_log(["T0"]), PASSING_LOG)
        self.assertEqual((mode, also, against["entries"]), ("plain", 0, []))

    def test_only_the_classes_red_at_base_are_masters(self):
        self.red(["T1"])
        mode, also, _, against = self.sort_at_base(failed_log(["T0", "T1", "T2"]), failed_log(["T0"]))
        self.assertEqual((mode, also), ("new", 2))
        self.assertEqual(sorted(e.get("at_base", False) for e in against["entries"]), [False, True])

    def test_a_stamp_keeps_the_entries_red_at_base(self):
        _, _, since, against = self.sort_at_base(failed_log(["T0"]), failed_log(["T0"]))
        stamp = self.main / "stamp.json"
        verify_stamps.write(stamp, self.log, self.base, "tree", "4", "1", "", "here", FULL, [], against=against)
        self.assertEqual(self.sort(failed_log(["T0"]), stamp=stamp), ("same", 1, since, against))

    def base_tests(self, log):
        self.log.write_text(log)
        return verify_stamps.base_tests(self.log, self.main, self.base)

    def test_the_new_test_classes_are_named_for_the_run_at_base(self):
        self.red(["T0"])
        self.assertEqual(self.base_tests(failed_log(["T0", "T1", "T2"])), [":core:test", "--tests", "T1", "--tests", "T2"])

    def test_nothing_runs_at_base_when_a_failure_is_not_a_test_case(self):
        log = failed_log(["T1"]) + "e: file:///client/ui/screens/A.kt:3:4 Unresolved reference: x\n"
        self.assertEqual(self.base_tests(log + "> Task :screens:compileKotlinJvm FAILED\n"), [])
        self.assertEqual(self.base_tests(failed_log(["T1"]).replace(":core:test", ":architecture:test")), [])
        self.assertEqual(self.base_tests(failed_log(["T1"]).replace(":core:test", ":desktopApp:verifyRoborazziJvm")), [])

    def test_a_snapshot_class_that_failed_an_assertion_runs_at_base_through_the_record_task(self):
        source = self.main / verify_stamps.SNAPSHOT_SOURCES / "kotlin/T1.kt"
        source.parent.mkdir(parents=True)
        source.write_text("class T1 {\n}\n")
        self.assertEqual(self.base_tests(failed_log(["T1", "T2"]).replace(":core:test", ":desktopApp:test")),
                         [":desktopApp:recordRoborazziJvm", "--tests", "T1", ":desktopApp:test", "--tests", "T2"])

    def test_nothing_runs_at_base_for_a_broad_red_or_when_the_record_holds_all(self):
        self.assertEqual(self.base_tests(failed_log([f"T{i}" for i in range(verify_stamps.BASE_MAX_CLASSES + 1)])), [])
        self.red(["T0"])
        self.assertEqual(self.base_tests(failed_log(["T0"])), [])

    def test_the_command_prints_the_mode_line_and_the_entries(self):
        self.red(["T0"])
        self.log.write_text(failed_log(["T0"]))
        done = subprocess.run([sys.executable, "-I", verify_stamps.__file__, "sort", str(self.log), str(self.main), self.base, "-"],
                              capture_output=True, text=True, check=True)
        mode_line, entries = done.stdout.splitlines()
        self.assertEqual(mode_line, f"same\t1\t{self.red_head[:9]}")
        self.assertEqual(json.loads(entries)["entries"][0]["first_red"], self.red_head)


class MasterRedTest(unittest.TestCase):
    def setUp(self):
        self.main = Path(tempfile.mkdtemp())
        self.record = self.main / "unsynced/check/master/red.json"

    def test_no_record_no_line(self):
        self.assertIsNone(verify_stamps.master_red(self.main))

    def test_the_line_names_the_first_red_head_the_count_the_first_suspect_and_the_record(self):
        self.record.parent.mkdir(parents=True)
        commits = [{"sha": "c" * 40, "subject": "feat(ui): third", "touches": True}, {"sha": "a" * 40, "subject": "fix: first", "touches": False}]
        self.record.write_text(json.dumps({"opened": 1.0, "first_red": "f" * 40, "entries": [
            {"check": ":screens:jvmTest A.b", "commits": commits}, {"check": ":screens:jvmTest A.c", "commits": []}]}))
        self.assertEqual(verify_stamps.master_red(self.main),
                         f"tools/test/verify: master red since fffffffff: 2 failed checks, first suspect ccccccccc feat(ui): third, record {self.record}")


class WatchStaticTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.log, self.pid_file, self.marker = self.dir / "gradle.log", self.dir / "gradle.pid", self.dir / "static-red"
        self.log.write_text("")
        self.child = subprocess.Popen(["sleep", "60"])
        self.addCleanup(lambda: (self.child.kill(), self.child.wait()))
        self.pid_file.write_text(str(self.child.pid))

    def watch(self, text):
        self.log.write_text(text)
        with mock.patch.object(verify_stamps, "red_entries", return_value=[]):
            return verify_stamps.watch_static(self.log, self.pid_file, self.marker, self.dir, "base", grace=0, sleep=lambda _: None)

    def test_a_failed_static_task_stops_the_build_and_is_named_in_the_marker(self):
        self.assertEqual(self.watch("> Task :screens:jvmTest\n> Task :core:detekt FAILED\n"), ":core:detekt")
        self.assertEqual(self.child.wait(timeout=5), -15)
        self.assertEqual(self.marker.read_text(), ":core:detekt")

    def test_compile_and_arch_tasks_are_static(self):
        for task in (":screens:compileKotlinJvm", ":desktopApp:compileTestKotlinJvm", ":architecture:test"):
            self.assertEqual(verify_stamps.static_failure(f"> Task {task} FAILED"), task)

    def test_a_failed_test_task_is_not_static(self):
        for task in (":screens:jvmTest", ":core:test", ":screens:ktlintCheck"):
            self.assertIsNone(verify_stamps.static_failure(f"> Task {task} FAILED"))

    def test_a_static_task_red_on_master_does_not_stop_the_build(self):
        def build_ends(_):
            self.child.kill()
            self.child.wait()

        self.log.write_text("> Task :screens:detekt FAILED\n")
        with mock.patch.object(verify_stamps, "red_entries", return_value=[{"check": ":screens:detekt client/ui/screens/Feature.kt"}]):
            stopped = verify_stamps.watch_static(self.log, self.pid_file, self.marker, self.dir, "base", grace=0, sleep=build_ends)
        self.assertIsNone(stopped)
        self.assertFalse(self.marker.exists())


class RedTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())

    def stamp(self, name, log_text, status, checks=FULL, tree="tree", days_ago=0, go_result=""):
        log = self.dir / f"{name}.log"
        log.write_text(log_text)
        out = self.dir / f"{name}.json"
        verify_stamps.write(out, log, "head", tree, str(status), str(status), go_result, "here", checks, [])
        if days_ago:
            stamp = json.loads(out.read_text())
            time = datetime.datetime.fromisoformat(stamp["time"]) - datetime.timedelta(days=days_ago)
            out.write_text(json.dumps({**stamp, "time": time.isoformat()}))

    def red(self, tree="tree"):
        return verify_stamps.red(self.dir, tree)

    def test_a_failed_whole_run_lists_the_failing_tests(self):
        self.stamp("a", RED_LOG, 1)
        (line,) = self.red()
        self.assertRegex(line, r"^HEAD tree tree is red \(verify \d\d-\d\d \d\d:\d\d\): :screens:jvmTest: RoomTest > opens$")

    def test_a_passing_run_prints_nothing(self):
        self.stamp("a", PASSING_LOG, 0)
        self.assertEqual(self.red(), [])

    def test_no_stamp_of_the_tree_prints_nothing(self):
        self.stamp("a", RED_LOG, 1, tree="other")
        self.assertEqual(self.red(), [])
        self.assertEqual(verify_stamps.red(self.dir / "missing", "tree"), [])

    def test_the_newest_verdict_wins(self):
        self.stamp("20261101T000000Z-1", RED_LOG, 1)
        self.stamp("20261102T000000Z-2", PASSING_LOG, 0)
        self.assertEqual(self.red(), [])
        self.stamp("20261103T000000Z-3", RED_LOG, 1)
        self.assertEqual(len(self.red()), 1)

    def test_a_filtered_run_is_not_a_verdict_of_the_tree(self):
        self.stamp("20261101T000000Z-1", RED_LOG, 1)
        self.stamp("20261102T000000Z-2", PASSING_LOG, 0, checks=[":screens:jvmTest", "--tests", "*Room*"])
        self.assertEqual(len(self.red()), 1)

    def test_a_cancelled_run_is_not_a_verdict(self):
        self.stamp("20261101T000000Z-1", RED_LOG, 1)
        self.stamp("20261102T000000Z-2", PASSING_LOG, 130)
        self.assertEqual(len(self.red()), 1)

    def test_a_verdict_older_than_a_week_is_ignored(self):
        self.stamp("a", RED_LOG, 1, days_ago=8)
        self.assertEqual(self.red(), [])

    def test_a_timed_out_run_says_so_in_one_line(self):
        self.stamp("a", "> Task :screens:jvmTest\n", 124)
        (line,) = self.red()
        self.assertRegex(line, r"^HEAD tree tree: the last verify of this tree timed out \(\d\d-\d\d \d\d:\d\d\)")

    def test_a_failing_go_check_is_listed(self):
        self.stamp("a", "--- FAIL: TestRoom (0.1s)\n    room_test.go:9: boom\nFAIL\tgithub.com/ug3n/Fresence/server\n", 1,
                   checks=["go"], go_result="fail")
        (line,) = self.red()
        self.assertIn("go: TestRoom", line)

    def test_a_failed_task_without_a_parsed_test_is_named_by_the_task(self):
        self.stamp("a", "> Task :core:test FAILED\nBUILD FAILED in 1m\n", 1)
        self.assertTrue(self.red()[0].endswith(": :core:test"))

    def test_many_failures_are_capped(self):
        tests = "".join(f"RoomTest > case{n} FAILED\n    boom\n" for n in range(40))
        self.stamp("a", f"> Task :screens:jvmTest\n{tests}> Task :screens:jvmTest FAILED\n", 1)
        lines = self.red()
        self.assertEqual(len(lines), verify_stamps.RED_LINES)
        self.assertRegex(lines[-1], r"^and \d+ more$")

    def test_the_command_prints_the_same_lines(self):
        self.stamp("a", RED_LOG, 1)
        run = subprocess.run([sys.executable, "-I", str(Path(verify_stamps.__file__)), "red", str(self.dir), "tree"],
                             capture_output=True, text=True, check=True)
        self.assertEqual(run.stdout.splitlines(), self.red())


class SkipRedTest(unittest.TestCase):
    """A lane run leaves out the test classes red on master unless its own paths touch them."""

    def setUp(self):
        self.main = Path(tempfile.mkdtemp())
        self.git("init", "-q", "-b", "master")
        self.git("commit", "-q", "--allow-empty", "-m", "red")
        self.red_head = self.git("rev-parse", "HEAD")
        self.git("commit", "-q", "--allow-empty", "-m", "lane base")
        self.base = self.git("rev-parse", "HEAD")
        record = self.main / "unsynced/check/master/red.json"
        record.parent.mkdir(parents=True)
        checks = [":screens:jvmTest RoomSwipeTest.closes", ":screens:jvmTest RoomSwipeTest.opens",
                  ":screens:jvmTest TileTextFitMatrixTest$EnglishOnAWideCard.app.fresence.ui.card.TileTextFitMatrixTest.Engl",
                  ":core:test SampleRoomAdminContractTest.leavingARoomRemovesItFromTheModel", ":desktopApp:test", ":screens:jvmTest GoneTest.x"]
        entries = [{"check": check, "kind": "task" if check == ":desktopApp:test" else "test", "line": "boom",
                    "first_red": self.base if "GoneTest" in check else self.red_head} for check in checks]
        record.write_text(json.dumps({"opened": 1.0, "first_red": self.red_head, "entries": entries}))
        self.git("branch", "old", self.red_head)
        classes = {"app.fresence.ui.RoomSwipeTest": {"seconds": 1, "files": ["client/ui/screens/src/commonMain/Swipe.kt", "client/ui/screens/src/commonMain/Shared.kt"]},
                   "app.fresence.ui.OtherTest": {"seconds": 1, "files": ["client/ui/screens/src/commonMain/Shared.kt"]}}
        (self.main / "unsynced/impact").mkdir()
        (self.main / "unsynced/impact/ui-jvmTest-x.json").write_text(json.dumps({"commit": self.base, "recorded": 1.0, "classes": classes}))

    def git(self, *args):
        return subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-C", str(self.main), *args],
                              check=True, capture_output=True, text=True).stdout.strip()

    def skipped(self, *changed, base=None):
        return verify_stamps.skip_red(self.main, self.main, base or self.base, list(changed))

    def test_every_red_class_of_the_record_is_left_out(self):
        self.assertEqual(self.skipped(), ["GoneTest", "RoomSwipeTest", "SampleRoomAdminContractTest", "TileTextFitMatrixTest"])

    def test_a_class_whose_test_file_changed_runs(self):
        self.assertEqual(self.skipped("client/ui/screens/src/jvmTest/kotlin/RoomSwipeTest.kt"), ["GoneTest", "SampleRoomAdminContractTest", "TileTextFitMatrixTest"])

    def test_a_source_only_that_class_loads_makes_it_run(self):
        self.assertNotIn("RoomSwipeTest", self.skipped("client/ui/screens/src/commonMain/Swipe.kt"))

    def test_a_source_other_classes_load_too_does_not(self):
        self.assertIn("RoomSwipeTest", self.skipped("client/ui/screens/src/commonMain/Shared.kt"))

    def test_an_entry_first_red_after_the_base_is_not_masters_yet(self):
        self.assertIn("GoneTest", self.skipped(base=self.base))
        self.assertNotIn("GoneTest", self.skipped(base=self.red_head))

    def test_no_record_leaves_nothing_out(self):
        (self.main / "unsynced/check/master/red.json").unlink()
        self.assertEqual(self.skipped(), [])

    def test_the_command_prints_one_class_per_line(self):
        run = subprocess.run([sys.executable, "-I", verify_stamps.__file__, "skip-red", str(self.main), str(self.main), self.base,
                              "client/ui/screens/src/jvmTest/kotlin/RoomSwipeTest.kt"], capture_output=True, text=True, check=True)
        self.assertEqual(run.stdout.split(), ["GoneTest", "SampleRoomAdminContractTest", "TileTextFitMatrixTest"])


    def test_an_entry_written_without_its_task_still_names_its_class(self):
        record = self.main / "unsynced/check/master/red.json"
        entry = {"check": "MediaNeighbourClipTest.aClipPagedToStarts", "kind": "test", "line": "boom", "first_red": self.red_head, "task": None}
        record.write_text(json.dumps({"opened": 1.0, "first_red": self.red_head, "entries": [entry]}))
        self.assertEqual(self.skipped(), ["MediaNeighbourClipTest"])
        self.assertEqual(verify_stamps.red_class_inputs(self.main, self.base),
                         {"MediaNeighbourClipTest": (":screens:jvmTest", self.red_head)})


class SkipRedSinceCheckedTest(unittest.TestCase):
    """A red class is a verdict until an input moved since it last ran."""

    def setUp(self):
        self.main = Path(tempfile.mkdtemp())
        self.git("init", "-q", "-b", "master")
        (self.main / ".gitignore").write_text("unsynced/\n")
        for path in ("client/ui/screens/src/commonMain/Swipe.kt", "client/ui/screens/src/commonMain/Shared.kt", "client/engine/core/src/main/Sync.kt"):
            (self.main / path).parent.mkdir(parents=True, exist_ok=True)
            (self.main / path).write_text("x\n")
        self.git("add", ".")
        self.git("commit", "-q", "-m", "red")
        self.red_head = self.git("rev-parse", "HEAD")
        record = self.main / "unsynced/check/master/red.json"
        record.parent.mkdir(parents=True)
        self.entries = [{"check": ":screens:jvmTest RoomSwipeTest.opens", "kind": "test", "line": "boom", "first_red": self.red_head},
                        {"check": ":core:test SampleRoomAdminContractTest.leaves", "kind": "test", "line": "boom", "first_red": self.red_head},
                        {"check": ":desktopApp:test", "kind": "task", "line": "boom", "first_red": self.red_head}]
        self.write_record()
        classes = {"app.fresence.ui.RoomSwipeTest": {"seconds": 1, "files": ["client/ui/screens/src/commonMain/Swipe.kt"]}}
        (self.main / "unsynced/impact").mkdir()
        (self.main / "unsynced/impact/ui-jvmTest-x.json").write_text(json.dumps({"commit": self.red_head, "recorded": 1.0, "classes": classes}))

    def write_record(self):
        (self.main / "unsynced/check/master/red.json").write_text(json.dumps({"opened": 1.0, "first_red": self.red_head, "entries": self.entries}))

    def git(self, *args):
        return subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-C", str(self.main), *args],
                              check=True, capture_output=True, text=True).stdout.strip()

    def change(self, path):
        (self.main / path).parent.mkdir(parents=True, exist_ok=True)
        (self.main / path).write_text(f"{path} {self.git('rev-list', '--count', 'HEAD')}\n")
        self.git("add", ".")
        self.git("commit", "-q", "-m", f"change {path}")
        return self.git("rev-parse", "HEAD")

    def skipped(self):
        return verify_stamps.skip_red_since_checked(self.main, self.main, self.git("rev-parse", "HEAD"))

    def test_nothing_changed_since_the_red_head_leaves_every_red_class_out(self):
        self.change("docs/notes.md")
        self.assertEqual(self.skipped(), ["RoomSwipeTest", "SampleRoomAdminContractTest"])

    def test_a_file_the_class_loaded_makes_it_run_again(self):
        self.change("client/ui/screens/src/commonMain/Swipe.kt")
        self.assertEqual(self.skipped(), ["SampleRoomAdminContractTest"])

    def test_a_file_of_the_same_module_the_class_did_not_load_does_not(self):
        self.change("client/ui/screens/src/commonMain/Shared.kt")
        self.assertEqual(self.skipped(), ["RoomSwipeTest", "SampleRoomAdminContractTest"])

    def test_a_class_no_map_knows_runs_when_its_modules_source_changed(self):
        self.change("client/engine/core/src/main/Sync.kt")
        self.assertEqual(self.skipped(), ["RoomSwipeTest"])

    def test_a_build_file_makes_every_class_run(self):
        self.change("client/ui/screens/build.gradle.kts")
        self.assertEqual(self.skipped(), [])

    def test_a_class_that_ran_after_the_change_waits_for_the_next_one(self):
        checked = self.change("client/ui/screens/src/commonMain/Swipe.kt")
        self.entries[0]["checked"] = checked
        self.write_record()
        self.change("docs/notes.md")
        self.assertEqual(self.skipped(), ["RoomSwipeTest", "SampleRoomAdminContractTest"])
        self.change("client/ui/screens/src/commonMain/Swipe.kt")
        self.assertEqual(self.skipped(), ["SampleRoomAdminContractTest"])

    def test_the_command_prints_one_class_per_line(self):
        self.change("client/engine/core/src/main/Sync.kt")
        run = subprocess.run([sys.executable, "-I", verify_stamps.__file__, "skip-red", str(self.main), str(self.main),
                              self.git("rev-parse", "HEAD"), "--since-checked"], capture_output=True, text=True, check=True)
        self.assertEqual(run.stdout.split(), ["RoomSwipeTest"])


SCOPED = [":core:test", ":core:ktlintCheck", ":screens:jvmTest", "--tests", "*.RoomTest*", ":screens:ktlintCheck", "go"]


class RebasedTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.repo = Path(tempfile.mkdtemp())
        self.now = datetime.datetime.now(datetime.UTC)
        subprocess.run(["git", "init", "-q", str(self.repo)], check=True)
        self.files = {"client/engine/core/src/A.kt": "a", "client/ui/screens/src/B.kt": "b", "docs/x.md": "x", "server/s.go": "s"}
        self.old_tree = self.tree()

    def tree(self, **changes):
        self.files.update({re.sub(r"_(py|md|kt|go|kts)$", r".\1", k.replace("__", "/")): v for k, v in changes.items()})
        for path, text in self.files.items():
            (self.repo / path).parent.mkdir(parents=True, exist_ok=True)
            (self.repo / path).write_text(text)
        subprocess.run(["git", "-C", str(self.repo), "add", "-A"], check=True)
        return subprocess.run(["git", "-C", str(self.repo), "write-tree"], capture_output=True, text=True, check=True).stdout.strip()

    def stamp(self, name, tree, status=0, checks=SCOPED, hours_ago=1, results=None):
        stamp = {"time": (self.now - datetime.timedelta(hours=hours_ago)).isoformat(), "head": "h", "tree": tree, "paths": [],
                 "results": results or {}, "status": status, "hosts": ["here"], "reusable": True, "checks": checks}
        (self.dir / f"{name}.json").write_text(json.dumps(stamp))

    def rebased(self, tree, checks=SCOPED):
        hit = verify_stamps.rebased(self.dir, self.repo, tree, checks, now=self.now)
        return hit and (hit[0], hit[3], hit[4])

    def test_a_rebase_over_docs_only_commits_reuses_the_green_stamp(self):
        self.stamp("old", self.old_tree)
        self.assertEqual(self.rebased(self.tree(docs__x_md="y", docs__p_md="p", dev__verify="v")), ("old", [], 3))

    def test_a_rebase_over_a_core_change_reruns_the_core_checks_only(self):
        self.stamp("old", self.old_tree)
        self.assertEqual(self.rebased(self.tree(client__engine__core__src__A_kt="a2")), ("old", [":core:test", ":core:ktlintCheck"], 1))

    def test_a_change_in_a_module_reruns_the_modules_depending_on_it(self):
        self.stamp("old", self.old_tree)
        rerun = self.rebased(self.tree(client__engine__model__src__P_kt="p"))[1]
        self.assertEqual(rerun, SCOPED[:-1])

    def test_a_server_change_reruns_go_and_the_tests_that_start_the_server(self):
        self.stamp("old", self.old_tree)
        self.assertEqual(self.rebased(self.tree(server__s_go="s2"))[1], [":core:test", ":core:ktlintCheck", "go"])

    def test_a_build_file_change_runs_everything(self):
        self.stamp("old", self.old_tree)
        self.assertIsNone(self.rebased(self.tree(client__build_gradle_kts="plugins {}")))

    def test_an_unknown_path_and_a_tool_the_build_reads_run_everything(self):
        self.stamp("old", self.old_tree)
        self.assertIsNone(self.rebased(self.tree(dev__server="#!/bin/sh")))
        self.stamp("old", self.tree())
        self.assertIsNone(self.rebased(self.tree(dev__tools__test_shard_py="x")))

    def test_a_red_old_stamp_is_never_reused(self):
        self.stamp("old", self.old_tree, status=1)
        self.assertIsNone(self.rebased(self.tree(docs__x_md="y")))

    def test_a_tree_missing_from_the_object_store_falls_back(self):
        self.stamp("old", "0123456789abcdef0123456789abcdef01234567")
        self.assertIsNone(self.rebased(self.tree(docs__x_md="y")))

    def test_other_tasks_or_an_old_stamp_do_not_answer(self):
        self.stamp("other", self.old_tree, checks=[":core:test"])
        self.stamp("stale", self.old_tree, hours_ago=30)
        self.assertIsNone(self.rebased(self.tree(docs__x_md="y")))

    def test_a_green_of_another_test_class_does_not_answer_a_rerun_of_a_failing_class_after_a_rebase(self):
        self.stamp("old", self.old_tree, checks=[":core:test", "--tests", "*.DeliveryScenarioTest*"])
        new_tree = self.tree(docs__x_md="y")
        self.assertIsNone(self.rebased(new_tree, [":core:test", "--tests", "*.OfflineChaosTest*"]))
        self.assertIsNone(self.rebased(new_tree, [":core:test"]))

    def test_a_green_of_the_same_test_filter_answers_after_a_rebase(self):
        self.stamp("old", self.old_tree, checks=[":core:test", "--tests", "*.OfflineChaosTest*"])
        self.assertEqual(self.rebased(self.tree(docs__x_md="y"), [":core:test", "--tests", "*.OfflineChaosTest*"]), ("old", [], 1))

    def test_the_stamp_leaving_least_to_run_wins(self):
        self.stamp("newer", self.old_tree, hours_ago=1)
        core_tree = self.tree(client__engine__core__src__A_kt="a2")
        self.stamp("older", core_tree, hours_ago=2)
        self.assertEqual(self.rebased(self.tree(docs__x_md="y")), ("older", [], 1))

    def test_a_carried_write_keeps_the_results_of_the_checks_it_did_not_run(self):
        self.stamp("old", self.old_tree, results={":core:test": "pass", ":screens:jvmTest": "pass", "go": "pass"})
        log = self.dir / "new.log"
        log.write_text("> Task :core:test FAILED\nBUILD FAILED\n")
        verify_stamps.write(self.dir / "new.json", log, "h2", "t2", "1", "1", "", "here", [":core:test", ":screens:jvmTest", "go"], [],
                            carried="old", ran=[":core:test"])
        stamp = json.loads((self.dir / "new.json").read_text())
        self.assertEqual(stamp["results"], {":core:test": "fail", ":screens:jvmTest": "pass", "go": "pass"})
        self.assertEqual((stamp["checks"], stamp["carried"]), ([":core:test", ":screens:jvmTest", "go"], "old"))

    def test_a_carried_write_does_not_fill_a_rerun_check_that_was_skipped(self):
        self.stamp("old", self.old_tree, results={":core:test": "pass", ":core:ktlintCheck": "pass", ":screens:jvmTest": "pass"})
        log = self.dir / "new.log"
        log.write_text("> Task :core:ktlintCheck FAILED\nBUILD FAILED\n")
        verify_stamps.write(self.dir / "new.json", log, "h2", "t2", "1", "1", "", "here", [":core:test", ":core:ktlintCheck", ":screens:jvmTest"],
                            [], skipped=[":core:test"], carried="old", ran=[":core:ktlintCheck", ":core:test"])
        stamp = json.loads((self.dir / "new.json").read_text())
        self.assertEqual(stamp["results"], {":core:ktlintCheck": "fail", ":screens:jvmTest": "pass"})

    def test_cli_prints_the_stamp_and_the_checks_to_rerun(self):
        self.stamp("old", self.old_tree)
        tree = self.tree(client__engine__core__src__A_kt="a3")
        run = subprocess.run([sys.executable, "-I", verify_stamps.__file__, "rebased", str(self.dir), str(self.repo), tree, *SCOPED],
                             capture_output=True, text=True)
        head, rerun = run.stdout.splitlines()
        self.assertEqual((head.split("\t")[0], head.split("\t")[3], rerun), ("old", "1", ":core:test\t:core:ktlintCheck"))


class InputsTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.repo = Path(tempfile.mkdtemp())
        self.now = datetime.datetime.now(datetime.UTC)
        subprocess.run(["git", "init", "-q", str(self.repo)], check=True)
        self.files = {"client/engine/core/src/A.kt": "a", "client/ui/screens/src/B.kt": "b", "client/engine/model/src/P.kt": "p", "docs/x.md": "x",
                      "server/s.go": "s", "client/build.gradle.kts": "plugins {}", "tools/test/verify": "v"}

    def tree(self, **changes):
        self.files.update({re.sub(r"_(py|md|kt|go|kts)$", r".\1", k.replace("__", "/")): v for k, v in changes.items()})
        for path, text in self.files.items():
            (self.repo / path).parent.mkdir(parents=True, exist_ok=True)
            (self.repo / path).write_text(text)
        subprocess.run(["git", "-C", str(self.repo), "add", "-A"], check=True)
        return subprocess.run(["git", "-C", str(self.repo), "write-tree"], capture_output=True, text=True, check=True).stdout.strip()

    def run_stamp(self, name, tree, checks=SCOPED, paths=("client/engine/core/src/A.kt",), status="0", hours_ago=1):
        log = self.dir / f"{name}.log"
        log.write_text("BUILD SUCCESSFUL\n")
        verify_stamps.write(self.dir / f"{name}.json", log, "h", tree, status, "", "pass", "here", checks, list(paths), repo=self.repo)
        path = self.dir / f"{name}.json"
        stamp = json.loads(path.read_text())
        stamp["time"] = (self.now - datetime.timedelta(hours=hours_ago)).isoformat()
        path.write_text(json.dumps(stamp))

    def hit(self, tree, checks=SCOPED, paths=("client/engine/core/src/A.kt",)):
        found = verify_stamps.find_inputs(self.dir, self.repo, tree, checks, list(paths), now=self.now)
        return found and found[0]

    def test_a_green_scoped_run_before_the_commit_is_a_stamp_hit_for_the_submit(self):
        before_commit = self.tree(client__engine__core__src__A_kt="a2")
        self.run_stamp("lane", before_commit)
        master_moved = self.tree(docs__x_md="y", dev__verify="v2")
        self.assertIsNone(verify_stamps.find(self.dir, master_moved, SCOPED, now=self.now))
        self.assertEqual(self.hit(master_moved), "lane")

    def test_a_changed_path_is_a_miss(self):
        self.run_stamp("lane", self.tree(client__engine__core__src__A_kt="a2"))
        self.assertIsNone(self.hit(self.tree(client__engine__core__src__A_kt="a3")))

    def test_a_changed_build_file_is_a_miss(self):
        self.run_stamp("lane", self.tree(client__engine__core__src__A_kt="a2"))
        self.assertIsNone(self.hit(self.tree(client__build_gradle_kts="plugins { kotlin }")))

    def test_a_changed_dependency_is_a_miss_and_an_unrelated_module_is_a_hit(self):
        self.run_stamp("lane", self.tree(client__engine__core__src__A_kt="a2"), checks=[":screens:jvmTest", ":core:test"])
        checks = [":screens:jvmTest", ":core:test"]
        self.assertIsNone(self.hit(self.tree(client__engine__model__src__P_kt="p2"), checks))
        self.files["client/engine/model/src/P.kt"] = "p"
        self.run_stamp("core", self.tree(), checks=[":core:test"])
        self.assertEqual(self.hit(self.tree(client__ui__screens__src__B_kt="b2"), [":core:test"]), "core")

    def test_a_changed_server_file_is_a_miss_for_go(self):
        self.run_stamp("lane", self.tree(client__engine__core__src__A_kt="a2"))
        self.assertIsNone(self.hit(self.tree(server__s_go="s2")))

    def test_the_whole_tree_arch_test_misses_on_any_module_change(self):
        self.run_stamp("lane", self.tree(), checks=[":architecture:test"])
        self.assertIsNone(self.hit(self.tree(client__ui__screens__src__B_kt="b2"), [":architecture:test"]))

    def test_another_test_filter_is_a_miss(self):
        self.run_stamp("lane", self.tree(client__engine__core__src__A_kt="a2"), checks=[":core:test", "--tests", "*.DeliveryScenarioTest*"])
        self.assertIsNone(self.hit(self.tree(), [":core:test", "--tests", "*.OfflineChaosTest*"]))

    def test_a_run_that_named_fewer_paths_is_a_miss(self):
        self.run_stamp("lane", self.tree(client__engine__core__src__A_kt="a2"), paths=["client/engine/core/src/A.kt"])
        self.assertIsNone(self.hit(self.tree(), paths=["client/engine/core/src/A.kt", "client/engine/core/src/C.kt"]))

    def test_a_red_stale_or_unwritten_stamp_is_a_miss(self):
        tree = self.tree(client__engine__core__src__A_kt="a2")
        self.run_stamp("red", tree, status="1")
        self.run_stamp("stale", tree, hours_ago=30)
        self.assertIsNone(self.hit(tree))

    def test_a_stamp_without_inputs_is_a_miss(self):
        tree = self.tree()
        stamp = {"time": self.now.isoformat(), "head": "h", "tree": tree, "paths": ["client/engine/core/src/A.kt"], "results": {}, "status": 0,
                 "hosts": [], "reusable": True, "checks": SCOPED}
        (self.dir / "old.json").write_text(json.dumps(stamp))
        self.assertIsNone(self.hit(tree))

    def test_cli_prints_the_stamp_of_equal_inputs(self):
        self.run_stamp("lane", self.tree(client__engine__core__src__A_kt="a2"))
        tree = self.tree(docs__x_md="z")
        run = subprocess.run([sys.executable, "-I", verify_stamps.__file__, "inputs", str(self.dir), str(self.repo), tree, "1",
                              "client/engine/core/src/A.kt", *SCOPED], capture_output=True, text=True)
        self.assertEqual((run.returncode, run.stdout.split("\t")[0]), (0, "lane"))


WHOLE_CORE = ["--continue", "-Dfresence.nightlyTests=skip", "-Dfresence.failFast=1", ":model:jvmTest", ":core:test"]


class TaskStoreTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.repo = Path(tmp.name) / "repo"
        self.index = Path(tmp.name) / "gradle-reuse.tsv"
        self.log = Path(tmp.name) / "run.log"
        self.log.write_text("BUILD SUCCESSFUL\n")
        self.jdks = Path(tmp.name) / "jdks"
        self.jdk(self.jdks / "temurin-25", 'JAVA_VERSION="25.0.1"\n')
        patcher = mock.patch.object(verify_stamps, "JDK_HOMES", (str(self.jdks / "*"),))
        patcher.start()
        self.addCleanup(patcher.stop)
        self.env = {"PATH": os.environ.get("PATH", ""), "JAVA_HOME": "/usr/lib/jvm/default"}
        self.now = time.time()
        subprocess.run(["git", "init", "-q", str(self.repo)], check=True)
        self.files = {
            "client/engine/core/src/main/kotlin/Feed.kt": "class Feed",
            "client/engine/core/src/test/kotlin/FeedTest.kt": 'class FeedTest { val v = File("../../../protocol/tests/testdata/vectors") }',
            "client/engine/core/src/test/kotlin/OtherTest.kt": "class OtherTest",
            "client/engine/core/src/test/resources/stand.json": "{}",
            "client/engine/core/build.gradle.kts": 'val url = providers.environmentVariable("FRESENCE_STAND_URL")',
            "client/engine/core/detekt-baseline.xml": "<baseline/>",
            "client/engine/core/lint-baseline.xml": "<issues/>",
            "client/engine/core/README.md": "core",
            "client/engine/model/src/commonMain/kotlin/Wire.kt": "class Wire",
            "client/ui/screens/src/commonMain/kotlin/Room.kt": "class Room",
            "client/ui/screens/src/jvmTest/kotlin/RoomTest.kt": "class RoomTest",
            "client/apps/desktop/src/test/kotlin/TileLooksTest.kt": 'val looks = File("../../../docs/tile-looks.md")',
            "client/build.gradle.kts": "plugins {}",
            "client/gradle/libs.versions.toml": "[versions]",
            "client/build-logic/src/main/kotlin/TestPlugin.kt": "class TestPlugin",
            "dev/tools/skip-tests.init.gradle": "allprojects {}",
            "tools/run/server": "#!/bin/sh",
            "go.mod": "module x", "go.sum": "",
            "server/feed.go": "package server", "server/feed_test.go": "package server",
            "protocol/wire.go": "package protocol", "protocol/tests/testdata/vectors/a.json": "{}",
            "protocol/protobuf/proto/fresence/feed.proto": "syntax",
            "docs/x.md": "x", "docs/tile-looks.md": "looks", "docs/y.md": "y",
        }

    @staticmethod
    def jdk(home, release=None, modules=b"jimage"):
        (home / "bin").mkdir(parents=True, exist_ok=True)
        (home / "lib").mkdir(exist_ok=True)
        (home / "lib" / "modules").write_bytes(modules)
        if release is not None:
            (home / "release").write_text(release)
        return home

    def tree(self, **changes):
        self.files.update(changes)
        for path, text in self.files.items():
            (self.repo / path).parent.mkdir(parents=True, exist_ok=True)
            (self.repo / path).write_text(text)
        subprocess.run(["git", "-C", str(self.repo), "add", "-A"], check=True)
        return subprocess.run(["git", "-C", str(self.repo), "write-tree"], capture_output=True, text=True, check=True).stdout.strip()

    def store(self, args=WHOLE_CORE, tree=None, env=None, answer=True, now=None):
        return verify_stamps.task_store(self.index, self.repo, tree or self.tree(), args, answer=answer, environ={**self.env, **(env or {})},
                                        now=now or self.now)

    def keys(self, args=WHOLE_CORE, **kwargs):
        return {line.split("\t")[1]: line.split("\t")[2] for line in self.store(args, **kwargs) if line.startswith("key\t")}

    def key(self, task=":core:test", args=WHOLE_CORE + [":desktopApp:test"], **kwargs):
        return self.keys(args, **kwargs).get(task)

    def change(self, path, text="changed"):
        before = self.key(), self.key(":desktopApp:test")
        self.tree(**{path: text})
        return before, (self.key(), self.key(":desktopApp:test"))

    def test_every_input_class_of_core_moves_its_key(self):
        for path in ("client/engine/core/src/main/kotlin/Feed.kt", "client/engine/core/src/test/kotlin/FeedTest.kt", "client/engine/core/src/test/resources/stand.json",
                     "client/engine/model/src/commonMain/kotlin/Wire.kt", "client/engine/core/build.gradle.kts", "client/build.gradle.kts",
                     "client/gradle/libs.versions.toml", "client/build-logic/src/main/kotlin/TestPlugin.kt", "dev/tools/skip-tests.init.gradle",
                     "tools/run/server", "go.mod", "go.sum", "server/feed.go", "protocol/wire.go", "protocol/tests/testdata/vectors/a.json",
                     "protocol/protobuf/proto/fresence/feed.proto", "server/new.go"):
            with self.subTest(path=path):
                (core, _), (moved, _) = self.change(path, path + " changed")
                self.assertNotEqual(moved, core)

    def test_the_environment_and_toolchains_move_the_key(self):
        base = self.key()
        self.assertNotEqual(self.key(env={"FRESENCE_STAND_URL": "https://stand"}), base)
        self.assertNotEqual(self.key(env={"JAVA_HOME": "/usr/lib/jvm/java-17"}), base)
        self.assertNotEqual(self.key(now=self.now + 86400), base)
        (self.jdks / "temurin-25" / "release").write_text('JAVA_VERSION="25.0.2"\n')
        self.assertNotEqual(self.key(), base)

    def test_the_jdk_of_java_home_and_of_gradle_user_home_move_the_key_outside_the_scanned_dirs(self):
        java_home = self.jdk(self.repo.parent / "opt" / "jdk", 'JAVA_VERSION="25.0.1"\nIMPLEMENTOR="Eclipse Adoptium"\n')
        gradle_jdk = self.jdk(self.repo.parent / "gradle-home" / "jdks" / "jbr-25", 'JAVA_VERSION="25.0.1"\n')
        env = {"JAVA_HOME": str(java_home), "GRADLE_USER_HOME": str(gradle_jdk.parent.parent)}
        base = self.key(env=env)
        (java_home / "release").write_text('JAVA_VERSION="25.0.1"\nIMPLEMENTOR="JetBrains s.r.o."\n')
        self.assertNotEqual(self.key(env=env), base)
        moved = self.key(env=env)
        (gradle_jdk / "release").write_text('JAVA_VERSION="25.0.2"\n')
        self.assertNotEqual(self.key(env=env), moved)

    def test_a_jre_without_a_release_file_moves_the_key_by_its_runtime_image(self):
        jre = self.jdk(self.jdks / "java-21-openjdk", modules=b"21.0.13")
        base = self.key()
        self.jdk(jre, modules=b"21.0.14 upgraded")
        self.assertNotEqual(self.key(), base)

    def test_docs_baselines_and_go_tests_leave_the_key(self):
        for path in ("client/engine/core/detekt-baseline.xml", "client/engine/core/lint-baseline.xml", "client/engine/core/README.md", "docs/x.md", "docs/y.md",
                     "server/feed_test.go", "client/ui/screens/src/commonMain/kotlin/Room.kt"):
            with self.subTest(path=path):
                (core, _), (moved, _) = self.change(path, path + " changed")
                self.assertEqual(moved, core)

    def test_desktop_follows_its_closure_and_the_doc_its_test_reads(self):
        for path in ("client/ui/screens/src/commonMain/kotlin/Room.kt", "client/engine/core/src/main/kotlin/Feed.kt", "docs/tile-looks.md", "server/feed.go"):
            with self.subTest(path=path):
                (_, desktop), (_, moved) = self.change(path, path + " changed")
                self.assertNotEqual(moved, desktop)
        for path in ("client/engine/core/src/test/kotlin/OtherTest.kt", "client/engine/core/detekt-baseline.xml", "docs/x.md"):
            with self.subTest(path=path):
                (_, desktop), (_, moved) = self.change(path, path + " changed")
                self.assertEqual(moved, desktop)

    def test_docs_a_test_reads_from_the_repo_root_a_template_or_a_fixture_move_the_key(self):
        self.tree(**{
            "client/engine/core/src/main/kotlin/Feed.kt": 'class Feed { val kind = "app"; val missing = "docs/none" }',
            "client/engine/core/src/testFixtures/kotlin/Stand.kt": 'val repo = File(System.getProperty("fresence.dev-server")).parentFile.parentFile\n'
                                                         'val motion = File(repo, "docs/motion.md")',
            "client/engine/core/src/test/kotlin/SpecsTest.kt": 'val specs = repo.resolve(".claude").resolve("specs")',
            "client/apps/desktop/src/test/kotlin/DesignTest.kt": 'fun design(name: String) = File("../../../design/$name.json")\n'
                                                            'val guide = File("$repo/docs/guide/cards.md")',
            "client/apps/desktop/src/audit/kotlin/Audit.kt": 'val specs = File("../../../.claude/specs")',
            "docs/motion.md": "m", ".claude/specs/feed/spec.md": "s", "design/tiles.json": "{}", "docs/guide/cards.md": "c",

        })
        for path, core_moves, desktop_moves in (
                ("docs/motion.md", True, True), (".claude/specs/feed/spec.md", True, True),
                ("client/engine/core/src/testFixtures/kotlin/Stand.kt", True, True), ("design/tiles.json", False, True),
                ("docs/guide/cards.md", False, True), ("docs/y.md", False, False), ("docs/x.md", False, False),
                ("client/ui/screens/src/commonMain/kotlin/Room.kt", False, True)):
            with self.subTest(path=path):
                (core, desktop), (core_after, desktop_after) = self.change(path, path + " changed")
                self.assertEqual((core_after != core, desktop_after != desktop), (core_moves, desktop_moves))

    def test_test_filters_move_the_key_only_where_they_reach_the_task(self):
        base = self.key(args=WHOLE_CORE)
        self.assertEqual(self.key(args=[a for a in WHOLE_CORE if "failFast" not in a]), base)
        self.assertEqual(self.key(args=WHOLE_CORE + ["-Dfresence.skipTests=RoomTest,HoldMenuTest"]), base)
        self.assertNotEqual(self.key(args=WHOLE_CORE + ["-Dfresence.skipTests=RoomTest,FeedTest"]), base)
        self.assertNotEqual(self.key(args=WHOLE_CORE + ["-Dfresence.skipTests=OtherTest#a"]), base)
        self.assertNotEqual(self.key(args=WHOLE_CORE + ["-Dfresence.slowTests=skip"]), base)
        self.assertNotEqual(self.key(args=[a for a in WHOLE_CORE if "nightly" not in a]), base)

    def test_a_run_that_is_not_whole_or_plain_is_neither_keyed_nor_answered(self):
        self.index.write_text(f"{self.key()}\t{int(self.now)}\trun-1\t0\t{self.log}\n")
        for extra in (["--tests", "*FeedTest*"], ["-Dfresence.tests=:core:test=*Feed*"], ["-Dfresence.testShard=1/2"], ["-PkeyringTest"],
                      ["-Pjourney=pair"], ["-Dfresence.devRelease=abc"], ["-Dfresence.season-date=2026-01-01"], ["-x", ":core:buildFresenceNext"],
                      ["-PimpactLog=/tmp/x"], ["--rerun-tasks"], [":desktopApp:verifyRoborazziJvm"]):
            with self.subTest(extra=extra):
                self.assertEqual(self.store(WHOLE_CORE + extra), [])
        for env in ({"JAVA_TOOL_OPTIONS": "-Dx=1"}, {"ORG_GRADLE_PROJECT_journey": "pair"}):
            with self.subTest(env=env):
                self.assertEqual(self.store(env=env), [])
        self.assertEqual(self.keys([":core:test", "--tests", "*Feed*", ":desktopApp:test"]).keys(), {":desktopApp:test"})

    def test_a_green_newest_entry_answers_and_leaves_the_task_out(self):
        key = self.key(args=WHOLE_CORE)
        self.index.write_text(f"{key}\t{int(self.now) - 60}\trun-1\t0\t{self.log}\n")
        out = self.store()
        self.assertEqual(out[0].split("\t")[:3], ["hit", ":core:test", "run-1"])
        self.assertEqual([line.split("\t", 1)[1] for line in out if line.startswith("args\t")], WHOLE_CORE[:-1])
        self.assertNotIn("run\t0", out)
        self.assertEqual(self.store(answer=False), [f"key\t:core:test\t{key}"])
        self.index.write_text(f"{self.key(args=[':core:test'])}\t{int(self.now) - 60}\trun-2\t0\t{self.log}\n")
        self.assertEqual(self.store([":core:test"])[-1], "run\t0")

    def test_a_red_old_or_logless_newest_entry_runs_the_task(self):
        key = self.key(args=WHOLE_CORE)
        for rows in (f"{key}\t{int(self.now) - 120}\tgreen\t0\t{self.log}\n{key}\t{int(self.now) - 60}\tred\t1\t{self.log}\n",
                     f"{key}\t{int(self.now) - 25 * 3600}\told\t0\t{self.log}\n",
                     f"{key}\t{int(self.now) - 60}\tgone\t0\t{self.log}.gone\n"):
            with self.subTest(rows=rows):
                self.index.write_text(rows)
                self.assertEqual(self.store(), [f"key\t:core:test\t{key}"])

    def test_cli_answers_a_stored_green(self):
        command = [sys.executable, "-I", verify_stamps.__file__, "task-store", str(self.index), str(self.repo), self.tree(), "--", ":core:test"]
        first = subprocess.run(command, capture_output=True, text=True, env=self.env)
        tag, task, key = first.stdout.strip().split("\t")
        self.index.write_text(f"{key}\t{int(time.time())}\trun-1\t0\t{self.log}\n")
        second = subprocess.run(command, capture_output=True, text=True, env=self.env)
        self.assertEqual(((tag, task), second.stdout.splitlines()[-1]), (("key", ":core:test"), "run\t0"), second.stderr)


SUITE ='<?xml version="1.0"?><testsuite name="{name}" tests="2" time="{time}"><testcase name="a" classname="{name}" time="1"/></testsuite>'


class CostsTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.build = self.dir / "build"
        self.costs = self.dir / "check" / "costs.tsv"
        self.since = self.dir / "gradle.start"
        self.since.write_text("")
        os.utime(self.since, (time.time() - 60, time.time() - 60))

    def xml(self, module, task, name, seconds):
        path = self.build / module / "test-results" / task / f"TEST-{name}.xml"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(SUITE.format(name=name, time=seconds))
        return path

    def run_costs(self, since="gradle.start", label="scoped set", wall=95, status=None, fail_fast=0):
        roots = os.pathsep.join([str(self.build), str(self.dir / "offload-out")])
        tail = [] if status is None else [str(status), str(fail_fast)]
        subprocess.run([sys.executable, "-I", verify_stamps.__file__, "costs", str(self.costs), "stamp-1", roots,
                        str(self.dir / since), label, str(wall), *tail], check=True)
        lines = [line.split("\t") for line in self.costs.read_text().splitlines()]
        return lines[0], [row[2:] for row in lines[1:] if row[2] != "load"]

    def test_a_run_adds_a_load_row_of_its_stamp_that_the_cost_readers_skip(self):
        self.xml("screens", "jvmTest", "app.RoomTest", "1")
        self.run_costs()
        loads = [line.split("\t") for line in self.costs.read_text().splitlines() if line.split("\t")[2:3] == ["load"]]
        self.assertEqual(1, len(loads))
        self.assertEqual("stamp-1", loads[0][1])
        self.assertRegex(loads[0][4], r"^cores=\d+ mem_available_mb=\d+$")
        self.assertGreaterEqual(float(loads[0][5]), 0.0)
        with self.costs.open() as handle:
            self.assertEqual(["app.RoomTest"], [row[4] for row, _ in impact_map.cost_class_rows(handle)])

    def test_the_load_row_of_an_offloaded_class_is_the_hosts_reading_and_missing_without_one(self):
        out = self.dir / "offload-out" / "1-2"
        path = out / "screens" / "test-results" / "jvmTest" / "TEST-app.PulledTest.xml"
        path.parent.mkdir(parents=True)
        path.write_text(SUITE.format(name="app.PulledTest", time="4"))
        self.assertEqual([], [r for r in verify_stamps.cost_rows(f"{self.build}:{self.dir / 'offload-out'}", 0, "s", "-", 9) if r[2] == "load"])
        (out / "box.load").write_text("13.50 8 2048\n")
        loads = [r for r in verify_stamps.cost_rows(f"{self.build}:{self.dir / 'offload-out'}", 0, "s", "-", 9) if r[2] == "load"]
        self.assertEqual([("cores=8 mem_available_mb=2048", "13.50")], [(r[4], r[5]) for r in loads])

    def test_host_load_writes_the_reading_of_this_box_for_the_sender(self):
        target = self.dir / "box.load"
        verify_stamps.write_host_load(target)
        load, cores, mem = target.read_text().split()
        self.assertGreaterEqual((float(load), int(cores), int(mem)), (0.0, 1, 0))

    def test_a_run_adds_a_row_per_class_of_this_run_and_one_with_the_wall_seconds(self):
        stale = self.xml("screens", "jvmTest", "app.OldTest", "9.5")
        self.xml("screens", "jvmTest", "app.RoomTest", "12.345")
        self.xml("core", "test", "app.CoreTest", "3")
        os.utime(stale, (1, 1))
        header, rows = self.run_costs()
        self.assertEqual(header, ["time", "stamp", "kind", "task", "name", "seconds", "outcome"])
        self.assertEqual(sorted(rows), sorted([["class", ":screens:jvmTest", "app.RoomTest", "12.345", "pass"], ["class", ":core:test", "app.CoreTest", "3.000", "pass"],
                                               ["run", "-", "scoped set", "95", "pass"]]))

    def test_the_results_of_an_offloaded_run_count_from_the_offload_out_dir(self):
        path = self.dir / "offload-out" / "1-2" / "screens" / "test-results" / "jvmTest" / "TEST-app.PulledTest.xml"
        path.parent.mkdir(parents=True)
        path.write_text(SUITE.format(name="app.PulledTest", time="4"))
        _, rows = self.run_costs()
        self.assertEqual(rows, [["class", ":screens:jvmTest", "app.PulledTest", "4.000", "pass"], ["run", "-", "scoped set", "95", "pass"]])

    def test_a_second_run_appends_without_a_second_header(self):
        self.xml("screens", "jvmTest", "app.RoomTest", "1")
        self.run_costs()
        self.run_costs(label="full set", wall=7)
        self.assertEqual([line.split("\t")[0] for line in self.costs.read_text().splitlines()].count("time"), 1)
        self.assertEqual(len([line for line in self.costs.read_text().splitlines() if "\tload\t" not in line]), 5)

    def test_a_run_that_started_no_gradle_adds_only_the_wall_row(self):
        self.xml("screens", "jvmTest", "app.RoomTest", "1")
        _, rows = self.run_costs(since="-")
        self.assertEqual(rows, [["run", "-", "scoped set", "95", "pass"]])

    def test_a_failed_class_gets_a_row_with_outcome_fail(self):
        self.xml("screens", "jvmTest", "app.RoomTest", "2")
        path = self.build / "screens" / "test-results" / "jvmTest" / "TEST-app.BrokenTest.xml"
        path.write_text('<?xml version="1.0"?><testsuite name="app.BrokenTest" tests="2" failures="1" time="0.5">'
                        '<testcase name="a" classname="app.BrokenTest" time="0.5"><failure message="x"/></testcase></testsuite>')
        _, rows = self.run_costs(status=1)
        self.assertEqual(sorted(rows), sorted([["class", ":screens:jvmTest", "app.RoomTest", "2.000", "pass"],
                                               ["class", ":screens:jvmTest", "app.BrokenTest", "0.500", "fail"], ["run", "-", "scoped set", "95", "fail"]]))

    def test_an_errored_case_is_a_failed_class(self):
        path = self.build / "screens" / "test-results" / "jvmTest" / "TEST-app.ErrTest.xml"
        path.parent.mkdir(parents=True)
        path.write_text('<?xml version="1.0"?><testsuite name="app.ErrTest" tests="1" time="0.1">'
                        '<testcase name="a" classname="app.ErrTest" time="0.1"><error message="x"/></testcase></testsuite>')
        _, rows = self.run_costs(status=1)
        self.assertEqual(rows[0], ["class", ":screens:jvmTest", "app.ErrTest", "0.100", "fail"])

    def test_the_run_row_names_a_red_fail_fast_set_cut_and_a_green_one_pass(self):
        self.assertEqual(self.run_costs(status=1, fail_fast=1)[1], [["run", "-", "scoped set", "95", "cut"]])
        self.assertEqual(self.run_costs(status=1, fail_fast=0)[1][-1], ["run", "-", "scoped set", "95", "fail"])
        self.assertEqual(self.run_costs(status=0, fail_fast=1)[1][-1], ["run", "-", "scoped set", "95", "pass"])

    def test_a_class_row_longer_than_its_run_wall_time_is_not_counted_as_cost(self):
        self.xml("screens", "jvmTest", "app.RoomTest", "12")
        self.xml("screens", "jvmTest", "app.SleptTest", "23394.7")
        _, rows = self.run_costs(wall=95)
        self.assertEqual(sorted(rows), sorted([["class", ":screens:jvmTest", "app.RoomTest", "12.000", "pass"],
                                               ["class", ":screens:jvmTest", "app.SleptTest", "23394.700", "asleep"], ["run", "-", "scoped set", "95", "pass"]]))
        seconds = impact_map.class_seconds({"app.SleptTest": {"seconds": 5}}, str(self.costs), time.time())
        self.assertEqual(seconds, {"app.SleptTest": 5})

    def test_a_part_run_writes_class_rows_under_its_own_task_and_its_failure_is_a_test_failure(self):
        self.xml("screens", "jvmTestRoom", "app.RoomTest", "12")
        _, rows = self.run_costs()
        self.assertEqual(rows[0], ["class", ":screens:jvmTestRoom", "app.RoomTest", "12.000", "pass"])
        for task in (":screens:jvmTest", ":screens:jvmTestCard", ":screens:jvmTestRest", ":screens:jvmTestParts", ":core:test", ":media:jvmTest"):
            self.assertTrue(verify_stamps.TEST_TASK.search(task), task)
        self.assertFalse(verify_stamps.TEST_TASK.search(":screens:jvmTestJar"))

    def test_a_broken_xml_is_skipped(self):
        self.xml("screens", "jvmTest", "app.RoomTest", "1").write_text("<testsuite")
        _, rows = self.run_costs()
        self.assertEqual(rows, [["run", "-", "scoped set", "95", "pass"]])


class MainCheckoutTest(unittest.TestCase):
    def test_dev_verify_resolves_the_main_checkout_from_a_linked_worktree(self):
        line = next(l for l in Path(__file__).with_name("verify").read_text().splitlines() if l.startswith("MAIN="))
        main = Path(tempfile.mkdtemp()).resolve()
        linked = main.parent / (main.name + "-linked")
        git = ["git", "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "-C", str(main)]
        subprocess.run([*git, "init", "-q", "-b", "master"], check=True)
        subprocess.run([*git, "commit", "-q", "--allow-empty", "-m", "c"], check=True)
        subprocess.run([*git, "worktree", "add", "-q", "--detach", str(linked)], check=True)
        for root in (main, linked):
            done = subprocess.run(["bash", "-c", f'ROOT="$1"; {line}; echo "$MAIN"', "_", str(root)], capture_output=True, text=True, check=True)
            self.assertEqual(done.stdout.strip(), str(main), root)
class MasterStaleTest(unittest.TestCase):
    def setUp(self):
        self.main = Path(tempfile.mkdtemp())
        self.git("init", "-q", "-b", "master")
        self.head = self.commit("one")
        self.moved = verify_stamps.master_moved_at(self.main)
        self.loop = self.main / "unsynced/check/master"
        self.loop.mkdir(parents=True)

    def git(self, *args):
        return subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-C", str(self.main), *args],
                              check=True, capture_output=True, text=True).stdout.strip()

    def commit(self, name):
        self.git("commit", "-q", "--allow-empty", "-m", name)
        return self.git("rev-parse", "HEAD")

    def checked(self, head):
        (self.loop / "state.json").write_text(json.dumps({"checked": {"head": head, "verdict": "green"}, "running": None}))

    def stale(self, minutes):
        return verify_stamps.master_stale(self.main, now=self.moved + minutes * 60)

    def test_a_head_40_minutes_old_without_a_verdict_and_no_loop_gets_the_line(self):
        self.assertEqual(self.stale(40), f"tools/test/verify: master {self.head[:9]} has had no full-set verdict for 40 min and no loop runs: "
                                         "tools/test/verify --master starts one")

    def test_a_stale_state_file_names_an_older_head(self):
        self.checked(self.head)
        newer = self.commit("two")
        self.moved = verify_stamps.master_moved_at(self.main)
        self.assertIn(f"master {newer[:9]} has had no full-set verdict", self.stale(40))

    def test_a_head_with_a_verdict_gets_no_line(self):
        self.checked(self.head)
        self.assertIsNone(self.stale(40))

    def test_a_head_younger_than_30_minutes_gets_no_line(self):
        self.assertIsNone(self.stale(10))

    def test_a_running_loop_gets_no_line(self):
        with (self.loop / "lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            self.assertIsNone(self.stale(40))
        self.assertIsNotNone(self.stale(40))


class SubmitTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.out = Path(self.dir.name) / "submit"

    def request(self, paths=("client/ui/screens/A.kt", "docs/x.md")):
        return verify_stamps.submit_request(self.out, "a" * 40, "b" * 40, "ui-private", "/wt/a", "c" * 40, paths)

    def test_a_request_names_the_commit_the_paths_the_scope_and_the_files_to_follow(self):
        request_id = self.request()
        request = json.loads((self.out / f"{request_id}.json").read_text())
        self.assertEqual((request["sha"], request["tree"], request["base"]), ("a" * 40, "b" * 40, "c" * 40))
        self.assertEqual((request["scope"], request["root"], request["paths"]), ("ui-private", "/wt/a", ["client/ui/screens/A.kt", "docs/x.md"]))
        self.assertEqual((request["log"], request["result"]), (f"{request_id}.log", f"{request_id}.result.json"))
        self.assertTrue(request["time"].endswith("+00:00"))

    def test_a_request_leaves_no_temporary_file_and_two_requests_do_not_collide(self):
        first = verify_stamps.submit_request(self.out, "a" * 40, "b" * 40, "docs", "/wt", "c" * 40, ["x"], now=datetime.datetime(2026, 1, 1, tzinfo=datetime.timezone.utc))
        second = verify_stamps.submit_request(self.out, "d" * 40, "b" * 40, "docs", "/wt", "c" * 40, ["x"], now=datetime.datetime(2026, 1, 1, tzinfo=datetime.timezone.utc))
        self.assertNotEqual(first, second)
        self.assertEqual(sorted(p.suffix for p in self.out.iterdir()), [".json", ".json"])

    def result(self, log, exit_code):
        request_id = self.request()
        (self.out / f"{request_id}.log").write_text(log)
        return verify_stamps.submit_result(self.out, request_id, exit_code), request_id

    def test_a_green_run_is_green_with_no_failure_named(self):
        result, _ = self.result(PASSING_LOG, 0)
        self.assertEqual((result["verdict"], result["first_failure"]), ("green", ""))

    def test_a_red_run_names_the_first_failing_class(self):
        result, request_id = self.result(RED_LOG, 1)
        self.assertEqual(result["verdict"], "red")
        self.assertIn("RoomTest", result["first_failure"])
        self.assertEqual(json.loads((self.out / f"{request_id}.result.json").read_text()), result)

    def test_a_reused_red_verdict_still_names_the_failure(self):
        log = "failed: :core:test\nPushedValuesTest > aNewTrackGoesAtOnce: org.junit.ComparisonFailure: expected:<[a]>\n"
        result, _ = self.result(log, 1)
        self.assertEqual(result["first_failure"], ":core:test PushedValuesTest > aNewTrackGoesAtOnce")

    def test_a_broken_wire_is_named_in_the_verdict(self):
        line = "proto-breaking: the wire changed incompatibly; mark the commit subject with !"
        result, _ = self.result(f"{line}\n", 1)
        self.assertEqual(result["first_failure"], line)

    def test_stale_generated_code_is_named_in_the_verdict(self):
        line = "proto-generated: protocol/go/gen is not what its .proto files generate"
        result, _ = self.result(f"{line}\n", 1)
        self.assertEqual(result["first_failure"], line)

    def test_a_red_ratchet_names_the_rule_in_the_verdict(self):
        line = "slow_test_ratchet_red subject=client/ui/screens old=108 new=109 rule=compose_class_count_grew"
        result, _ = self.result(f"{line}\ndev/verify: failed\n", 1)
        self.assertEqual(result["first_failure"], line)

    def test_a_left_out_ratchet_rise_is_named_in_the_red_on_master_verdict(self):
        line = "slow_test_ratchet_left_out subject=TileTextFitTest rule=class_grew_over_20_percent master_seconds=15.5"
        result, _ = self.result(f"{line}\n", 4)
        self.assertEqual((result["verdict"], result["first_failure"]), ("red-on-master", line))

    def test_a_refusal_is_not_named_after_a_rise_held_by_master(self):
        left = "slow_test_ratchet_left_out subject=TileTextFitTest rule=class_grew_over_20_percent master_seconds=15.5"
        red = "slow_test_ratchet_red subject=core:TileRunnerTest old=2.1 new=3.9 rule=class_grew_over_20_percent"
        self.assertEqual(self.result(f"{left}\n{red}\n", 1)[0]["first_failure"], red)
        self.assertEqual(self.result(f"{left}\nfailed: :core:test\n", 1)[0]["first_failure"], ":core:test")

    def test_exit_codes_map_to_verdicts(self):
        verdicts = {code: self.result("", code)[0]["verdict"] for code in (0, 1, 2, 3, 4, 124, 7)}
        self.assertEqual(verdicts, {0: "green", 1: "red", 2: "refused", 3: "stale", 4: "red-on-master", 124: "timeout", 7: "error"})

    def test_a_missing_log_still_gives_a_result(self):
        request_id = self.request()
        self.assertEqual(verify_stamps.submit_result(self.out, request_id, 1)["first_failure"], "")


class WaitSubmitTest(unittest.TestCase):
    SHA = "a1b2c3d4e5f6" + "0" * 28

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.out = Path(self.dir.name) / "submit"
        self.queue = Path(self.dir.name) / "queue"
        self.queue.mkdir()
        env = {"FRESENCE_TRAIN_DIR": str(self.queue), "FRESENCE_WAIT_POLL": "0.05", "FRESENCE_WAIT_SECONDS": "5", "FRESENCE_WAIT_GRACE": "0"}
        patcher = mock.patch.dict(os.environ, env)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.said = []

    def request(self, sha=None, now=None):
        return verify_stamps.submit_request(self.out, sha or self.SHA, "b" * 40, "docs", "/wt", "c" * 40, ["x"], now=now)

    def verdict(self, request_id, exit_code, message="landed", **more):
        (self.out / f"{request_id}.verdict.json").write_text(json.dumps({"id": request_id, "exit": exit_code, "message": message, **more}))

    def wait(self, wanted):
        return verify_stamps.wait_submit(self.out, wanted, say=self.said.append)

    def test_a_present_verdict_is_printed_and_its_exit_is_returned(self):
        request_id = self.request()
        self.verdict(request_id, 1, "red: ui", train="f" * 40)
        self.assertEqual(self.wait(request_id), 1)
        self.assertEqual(self.said[1:], ["exit: 1", "message: red: ui", "train: " + "f" * 40])

    def test_a_verdict_written_while_waiting_ends_the_wait(self):
        request_id = self.request()
        timer = threading.Timer(0.4, self.verdict, (request_id, 0))
        started = time.monotonic()
        with (self.out / f"{request_id}.lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            timer.start()
            self.assertEqual(self.wait(request_id), 0)
        timer.join()
        self.assertGreaterEqual(time.monotonic() - started, 0.3)

    def test_no_verdict_in_time_asks_for_the_same_command_again_with_124(self):
        request_id = self.request()
        with (self.out / f"{request_id}.lock").open("a") as lock, mock.patch.dict(os.environ, {"FRESENCE_WAIT_SECONDS": "0.3"}):
            fcntl.flock(lock, fcntl.LOCK_EX)
            self.assertEqual(self.wait(request_id), 124)
        self.assertEqual(self.said, [f"still waiting: {request_id}, run the same command again"])

    def test_a_request_with_no_process_and_no_queue_entry_is_dead_with_3(self):
        request_id = self.request()
        self.assertEqual(self.wait(request_id), 3)
        self.assertIn("submit again", self.said[0])

    def test_a_live_queue_entry_is_not_a_dead_request(self):
        request_id = self.request()
        (self.queue / "state.json").write_text(json.dumps({"entries": {"1": {"head": self.SHA, "pid": os.getpid()}}}))
        with mock.patch.dict(os.environ, {"FRESENCE_WAIT_SECONDS": "0.3"}):
            self.assertEqual(self.wait(request_id), 124)

    def test_an_entry_of_a_dead_process_does_not_keep_a_request_alive(self):
        request_id = self.request()
        gone = subprocess.run([sys.executable, "-c", "import os; print(os.getpid())"], capture_output=True, text=True).stdout.strip()
        (self.queue / "state.json").write_text(json.dumps({"entries": {"1": {"head": self.SHA, "pid": int(gone)}}}))
        self.assertEqual(self.wait(request_id), 3)

    def test_a_fresh_request_gets_the_grace_before_it_is_called_dead(self):
        request_id = self.request()
        with mock.patch.dict(os.environ, {"FRESENCE_WAIT_GRACE": "60", "FRESENCE_WAIT_SECONDS": "0.3"}):
            self.assertEqual(self.wait(request_id), 124)

    def test_a_sha_prefix_takes_the_newest_request_holding_it(self):
        old = self.request(now=datetime.datetime(2026, 1, 1, tzinfo=datetime.timezone.utc))
        new = self.request(now=datetime.datetime(2026, 1, 2, tzinfo=datetime.timezone.utc))
        self.request(sha="d" * 40)
        self.verdict(old, 1, "old")
        self.verdict(new, 0, "new")
        self.assertEqual(self.wait("a1b2c3"), 0)
        self.assertEqual(self.said[0], f"submit: {new}")
        self.said.clear()
        self.assertEqual(self.wait(self.SHA), 0)
        self.assertEqual(self.said[0], f"submit: {new}")

    def test_an_unknown_id_is_2(self):
        self.request()
        self.assertEqual(self.wait("ffffff"), 2)

    def test_the_command_line_exits_with_the_verdict(self):
        request_id = self.request()
        self.verdict(request_id, 6, "conflict")
        done = subprocess.run([sys.executable, "-I", verify_stamps.__file__, "wait", str(self.out), self.SHA[:9]], capture_output=True, text=True)
        self.assertEqual((done.returncode, "message: conflict" in done.stdout), (6, True))


FAKE_GRADLE = """#!/usr/bin/env bash
echo "$*" >>"$(git rev-parse --git-common-dir)/../gradle-runs"
if [[ -e red.txt ]]; then
  printf '> Task :screens:jvmTest\\nRedTest[jvm] > check[jvm] FAILED\\n    java.lang.AssertionError: boom\\n\\n> Task :screens:jvmTest FAILED\\nBUILD FAILED in 1s\\n'
  exit 1
fi
printf '> Task :screens:jvmTest\\nBUILD SUCCESSFUL in 1s\\n'
"""


FAKE_GRADLE_ON_HOSTS = """#!/usr/bin/env bash
runs="$(git rev-parse --git-common-dir)/../gradle-runs"
host=laptop
grep -qe --continue "$runs" 2>/dev/null || host=pc
echo "$*" >>"$runs"
if [[ -n "${FRESENCE_OFFLOAD_ONLY:-}" ]]; then
  PC_TAKES_THE_BASE || exit 69
  host="$FRESENCE_OFFLOAD_HOST"
fi
printf '0\\t%s\\t1\\t0\\t0\\t0\\t0\\t-\\t0\\n' "$host" >>"$FRESENCE_BUILD_INFO"
if [[ -e red.txt && "$host" == pc ]]; then
  printf '> Task :screens:jvmTest\\nRedTest[jvm] > check[jvm] FAILED\\n    java.lang.AssertionError: boom\\n\\n> Task :screens:jvmTest FAILED\\nBUILD FAILED in 1s\\n'
  exit 1
fi
printf '> Task :screens:jvmTest\\nBUILD SUCCESSFUL in 1s\\n'
"""


class RedAtBaseTest(unittest.TestCase):
    """tools/test/verify on a branch whose test class is red at its merge base with master while the red master record lacks it."""

    def setUp(self):
        self.main = Path(tempfile.mkdtemp())
        for name in ("test/verify", "test/verify_stamps.py", "build/build_digest.py", "test/verify_scope.py", "test/impact_map.py",
                     "test/test_shard.py", "test/snapshot_store.py"):
            target = self.main / "tools" / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text((Path(__file__).parent.parent / name).read_text())
            target.chmod(0o755)
        (self.main / "tools" / "build" / "gradle").write_text(FAKE_GRADLE)
        (self.main / "tools" / "build" / "gradle").chmod(0o755)
        (self.main / ".gitignore").write_text("unsynced/\ngradle-runs\n")
        self.git("init", "-q", "-b", "master")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "tools")

    def git(self, *args):
        return subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-C", str(self.main), *args],
                              check=True, capture_output=True, text=True).stdout.strip()

    def commit(self, name):
        (self.main / name).write_text(name)
        self.git("add", name)
        self.git("commit", "-q", "-m", name)

    def verify(self):
        env = {**os.environ, "FRESENCE_VERIFY_STAMPS": str(self.main / "unsynced/check/stamps")}
        done = subprocess.run(["timeout", "120", "bash", str(self.main / "tools/test/verify"), "--", ":screens:jvmTest"], cwd=self.main, env=env,
                              capture_output=True, text=True)
        return done.returncode, done.stderr

    def gradle_runs(self):
        return (self.main / "gradle-runs").read_text().count("--continue")

    def test_a_class_red_at_the_base_that_the_record_lacks_yet_ends_exit_4(self):
        self.commit("red.txt")
        self.git("switch", "-q", "-c", "lane")
        self.commit("lane.txt")
        status, log = self.verify()
        self.assertEqual(status, 4, log)
        self.assertIn("no new failures, 1 also red on master since", log)
        self.assertIn("1 red at base, not in the record yet", log)
        self.assertEqual(self.gradle_runs(), 2)

    def red_on_the_pc_only(self, pc_takes_the_base=True):
        (self.main / "tools" / "build" / "gradle").write_text(FAKE_GRADLE_ON_HOSTS.replace("PC_TAKES_THE_BASE", "true" if pc_takes_the_base else "false"))
        self.git("commit", "-q", "-am", "hosts")
        self.commit("red.txt")
        self.git("switch", "-q", "-c", "lane")
        self.commit("lane.txt")

    def test_a_class_red_on_one_host_only_is_compared_with_the_base_on_that_host(self):
        self.red_on_the_pc_only()
        status, log = self.verify()
        self.assertEqual(status, 4, log)
        self.assertEqual(self.gradle_runs(), 2)

    def test_the_base_runs_anywhere_when_the_host_of_the_red_takes_no_run(self):
        self.red_on_the_pc_only(pc_takes_the_base=False)
        status, log = self.verify()
        self.assertEqual(status, 1, log)
        self.assertIn("pc did not run the base", log)
        self.assertEqual(self.gradle_runs(), 3)

    def test_a_second_branch_with_the_same_base_answers_from_the_stamp_of_the_run_at_base(self):
        self.commit("red.txt")
        self.git("switch", "-q", "-c", "lane")
        self.commit("lane.txt")
        self.verify()
        self.git("switch", "-q", "-c", "other", "master")
        self.commit("other.txt")
        status, _ = self.verify()
        self.assertEqual((status, self.gradle_runs()), (4, 3))

    def test_a_class_the_record_holds_ends_exit_4_with_its_summary_line(self):
        self.commit("red.txt")
        first_red = self.git("rev-parse", "HEAD")
        record = self.main / "unsynced/check/master/red.json"
        record.parent.mkdir(parents=True)
        record.write_text(json.dumps({"opened": 1.0, "first_red": first_red, "entries": [
            {"check": ":screens:jvmTest RedTest.check", "kind": "test", "line": "RedTest > check: java.lang.AssertionError: boom",
             "first_red": first_red}]}))
        self.git("switch", "-q", "-c", "lane")
        self.commit("lane.txt")
        status, log = self.verify()
        self.assertEqual(status, 4, log)
        self.assertIn("no new failures, 1 also red on master since", log)
        self.assertNotIn("red at base", log)
        self.assertEqual(self.gradle_runs(), 1)

    def test_a_class_that_passes_at_the_base_stays_the_branchs_red(self):
        self.git("switch", "-q", "-c", "lane")
        self.commit("red.txt")
        status, log = self.verify()
        self.assertEqual(status, 1, log)
        self.assertNotIn("no new failures", log)
        self.assertEqual(self.gradle_runs(), 2)


class RevertedBaseTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.repo = self.dir.name
        self.git("init", "-q", "-b", "master")
        self.bad = self.commit("feat: bad")

    def git(self, *args):
        env = {**os.environ, "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t", "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@t"}
        return subprocess.run(["git", "-C", self.repo, *args], capture_output=True, text=True, check=True, env=env).stdout.strip()

    def commit(self, message):
        self.git("commit", "-q", "--allow-empty", "-m", message)
        return self.git("rev-parse", "HEAD")

    def test_a_branch_that_holds_a_commit_master_reverted_is_named(self):
        self.git("switch", "-q", "-c", "lane")
        self.commit("feat: lane work")
        self.git("switch", "-q", "master")
        revert = self.commit(f"revert: feat: bad\n\nReverts: {self.bad}")
        self.assertEqual(verify_stamps.reverted_base(self.repo, "lane"), [(revert, self.bad)])

    def test_a_branch_that_already_has_the_revert_is_clean(self):
        self.commit(f"revert: feat: bad\n\nReverts: {self.bad}")
        self.git("switch", "-q", "-c", "lane")
        self.commit("feat: lane work")
        self.assertEqual(verify_stamps.reverted_base(self.repo, "lane"), [])

    def test_a_revert_of_a_commit_the_branch_does_not_hold_is_clean(self):
        self.git("switch", "-q", "-c", "lane", "HEAD~0")
        self.git("switch", "-q", "master")
        other = self.commit("feat: other")
        self.commit(f"revert: feat: other\n\nReverts: {other}")
        self.assertEqual(verify_stamps.reverted_base(self.repo, "lane"), [])


if __name__ == "__main__":
    unittest.main()
