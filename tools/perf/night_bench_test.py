import json
import os
import tempfile
import unittest
from pathlib import Path

import night_bench

SAME = "perf_verdict same label=x base=y steps=5"
SLOWER = "perf_verdict step=drag metric=p90 was=18 now=25\nperf_verdict worse label=x base=y steps=5"


class NightBenchTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.tree = self.root / night_bench.TREE
        self.commands, self.verdicts, self.devices, self.moved = [], [], "PHONE1\tdevice", True
        for root in (self.root, self.tree):
            (root / night_bench.TRACES).mkdir(parents=True)

    def run_command(self, command, env=None):
        self.commands.append(command)
        if command[0] == "adb":
            return 0, f"List of devices attached\n{self.devices}\n"
        if command[0] == "git":
            return int(self.moved) if "diff" in command else 0, ""
        if command[0] == "gh":
            return 0, "https://example.test/issues/7\n"
        self.assertEqual(env, {"ANDROID_SERIAL": "PHONE1"})
        if command[2] == "build":
            return 0, f"building\n{self.apk(command[-1])}\n"
        if "--against" not in command:
            return 0, "the table\n"
        verdict = self.verdicts.pop(0)
        return int(night_bench.WORSE in verdict), f"the table\n{verdict}\n"

    def apk(self, name):
        apk = self.tree / f"{name}.apk"
        apk.write_text("")
        return apk

    def choose_phone(self):
        (self.root / night_bench.PHONE).write_text("PHONE1\n")

    def last_night(self):
        self.choose_phone()
        (self.tree / night_bench.BASE).write_text(json.dumps({"head": "aaa1111", "apk": str(self.apk("night-old")), "label": "night-old"}))

    def night(self):
        return night_bench.NightBench(self.root, "bbb2222", "git@example.test:a/b.git", run=self.run_command, day="2026-12-28").night()

    def benches(self):
        return [command[5:] for command in self.commands if command[2:3] == ["bench"]]

    def base(self):
        return json.loads((self.tree / night_bench.BASE).read_text())["head"]

    def test_a_phone_nobody_chose_is_left_alone(self):
        self.assertEqual(self.night(), "skipped=no_phone")
        self.assertEqual(self.commands, [["adb", "devices"]])

    def test_another_phone_attached_is_left_alone(self):
        self.choose_phone()
        self.devices = "OTHER\tdevice"
        self.assertEqual(self.night(), "skipped=no_phone")

    def test_commits_that_do_not_reach_the_app_are_not_benched(self):
        self.last_night()
        self.moved = False
        self.assertEqual(self.night(), "skipped=no_change base=aaa1111")

    def test_the_first_night_only_leaves_a_base(self):
        self.choose_phone()
        self.assertEqual(self.night(), "result=first_base head=bbb2222")
        self.assertEqual(self.base(), "bbb2222")

    def test_a_night_as_fast_as_the_last_becomes_the_base(self):
        self.last_night()
        self.verdicts = [SAME]
        self.assertEqual(self.night(), "result=same head=bbb2222")
        self.assertEqual(self.base(), "bbb2222")

    def test_a_slower_step_that_does_not_repeat_opens_no_issue(self):
        self.last_night()
        self.verdicts = [SLOWER, SAME]
        self.assertEqual(self.night(), "result=not_confirmed head=bbb2222")
        self.assertFalse([command for command in self.commands if command[0] == "gh"])

    def test_a_step_slower_twice_opens_one_issue_with_the_range_and_the_verdict(self):
        self.last_night()
        self.verdicts = [SLOWER, SLOWER]
        self.assertEqual(self.night(), "result=worse issue=https://example.test/issues/7 head=bbb2222")
        self.assertEqual([bench[0] for bench in self.benches()], ["--against", "night-2026-12-28-base", "--against"])
        command = self.commands[-1]
        self.assertEqual(command[command.index("--title") + 1], "Phone bench: drag slower at bbb2222")
        body = command[command.index("--body") + 1]
        self.assertIn("aaa1111..bbb2222", body)
        self.assertIn("step=drag metric=p90 was=18 now=25", body)
        self.assertEqual(self.base(), "bbb2222")

    def test_traces_older_than_a_week_go_and_the_base_and_foreign_traces_stay(self):
        self.last_night()
        self.verdicts = [SAME]
        traces = [self.tree / night_bench.TRACES / name for name in ("night-2026-12-01-drag", "night-2026-12-28-drag", "mine-drag")]
        for trace in traces:
            trace.write_text("")
            os.utime(trace, (0, 0))
        self.night()
        self.assertEqual([trace.exists() for trace in traces], [False, True, True])

    def test_a_phone_that_goes_away_in_a_bench_is_no_verdict_and_keeps_the_base(self):
        self.last_night()
        answer = self.run_command
        self.run_command = lambda command, env=None: (1, "error: no device") if command[2:3] == ["bench"] else answer(command, env)
        with self.assertRaises(RuntimeError):
            self.night()
        self.assertEqual(self.base(), "aaa1111")


if __name__ == "__main__":
    unittest.main()
