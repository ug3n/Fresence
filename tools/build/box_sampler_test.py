# /// script
# requires-python = ">=3.11"
# ///
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import box_sampler as sampler

ROOT = Path("/home/u/fresence")


class ClassifyTest(unittest.TestCase):
    def test_gradle_processes_split_into_daemon_test_worker_and_other(self):
        daemon = ["java", "-Xmx3g", "org.gradle.launcher.daemon.bootstrap.GradleDaemon", "9.9.0"]
        worker = ["java", "worker.org.gradle.process.internal.worker.GradleWorkerMain", "Gradle Test Executor 4"]
        kotlin = ["java", "org.jetbrains.kotlin.daemon.KotlinCompileDaemon"]
        self.assertEqual(sampler.classify("java", daemon), "gradle_daemon")
        self.assertEqual(sampler.classify("java", worker), "gradle_test_worker")
        self.assertEqual(sampler.classify("java", kotlin), "gradle_other")

    def test_other_tools_get_their_own_category(self):
        self.assertEqual(sampler.classify("claude", ["claude"]), "claude")
        self.assertEqual(sampler.classify("qemu-system-x86", []), "emulator")
        self.assertEqual(sampler.classify("Xvfb", ["Xvfb", ":99"]), "xvfb_desktop")
        self.assertEqual(sampler.classify("compile", []), "go")
        self.assertEqual(sampler.classify("java", ["java", "-jar", "ktlint"]), "lint")
        self.assertEqual(sampler.classify("ffmpeg", []), "ffmpeg")
        self.assertEqual(sampler.classify("helium", []), "browser")
        self.assertEqual(sampler.classify("sleep", ["sleep", "1"]), "other")


class CheckoutTest(unittest.TestCase):
    def test_worktree_pool_and_main_are_named(self):
        self.assertEqual(sampler.checkout_of(f"{ROOT}/.claude/worktrees/agent-1/client/ui/screens", ROOT), "agent-1")
        self.assertEqual(sampler.checkout_of(f"{ROOT}/unsynced/wt/follow-swipe/app", ROOT), "follow-swipe")
        self.assertEqual(sampler.checkout_of(f"{ROOT}/.claude/worktrees/agent-1/unsynced/wt/verify-pool-0/app", ROOT), "verify-pool-0")
        self.assertEqual(sampler.checkout_of(f"{ROOT}/client/ui/screens", ROOT), "main")
        self.assertEqual(sampler.checkout_of("/home/u/.gradle/daemon/9.9.0", ROOT), "-")


class ParseTest(unittest.TestCase):
    def test_stat_with_spaces_and_parentheses_in_the_command_name(self):
        fields = ["S", "1", "1", "1", "0", "0", "0", "0", "0", "0", "0", "70", "30", "0", "0", "20", "0", "1", "0", "555", "100", "25"]
        data = ("42 (my (odd) cmd) " + " ".join(fields)).encode()
        comm, ticks, start, rss = sampler.parse_stat(data)
        self.assertEqual((comm, ticks, start, rss), ("my (odd) cmd", 100, 555, 25 * sampler.PAGE))

    def test_swap_and_pressure(self):
        self.assertEqual(sampler.parse_swap_kb(b"Name:\tx\nVmSwap:\t  2048 kB\nThreads: 1\n"), 2048)
        self.assertEqual(sampler.parse_pressure("some avg10=12.50 avg60=1 avg300=1 total=3\nfull avg10=1.00 avg60=0 avg300=0 total=0"), 12.5)


class ReportTest(unittest.TestCase):
    def sample(self, load, avail, cpu, rss):
        return {"t": 1000, "dt": 10, "load1": load, "mem_avail_mb": avail, "busy": 4, "q": {"slots": {"lane": 1}, "tickets": {"lane-short": 2}},
                "c": {"gradle_test_worker": {"n": 2, "cpu": cpu, "rss_mb": rss, "swap_mb": 0}},
                "k": {"gradle_test_worker|agent-1": {"n": 2, "cpu": cpu, "rss_mb": rss, "swap_mb": 0}}, "top": []}

    def test_core_hours_and_pressure_shares(self):
        samples = [self.sample(30, 4000, 3.0, 2048), self.sample(10, 20000, 1.0, 1024)]
        total, cats, checkouts, hot, weight, queue = sampler.aggregate(samples)
        self.assertEqual(total, 20)
        self.assertAlmostEqual(cats["gradle_test_worker"]["cpu_h"], 4.0 * 10 / 3600)
        self.assertAlmostEqual(checkouts["agent-1"]["gb_h"], 3.0 * 10 / 3600)
        self.assertEqual((weight["load"], weight["mem"], weight["both"]), (10, 10, 10))
        self.assertAlmostEqual(hot["load"]["gradle_test_worker"] / weight["load"], 3.0)
        text = sampler.report(samples)
        self.assertIn("load1 > 24: 50%", text)
        self.assertIn("gradle_test_worker", text)

    def test_a_gap_between_samples_counts_at_most_the_gap_limit(self):
        sample = self.sample(1, 20000, 1.0, 1)
        sample["dt"] = 3600
        self.assertEqual(sampler.span(sample), sampler.GAP_S)


class RotateTest(unittest.TestCase):
    def test_lines_older_than_the_window_are_dropped(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "s.jsonl"
            now = 10 * 86400
            path.write_text("".join(json.dumps({"t": t}, separators=(",", ":")) + "\n" for t in (100, now - 86400, now)))
            sampler.rotate(path, days=7, now=now)
            self.assertEqual([json.loads(line)["t"] for line in path.read_text().splitlines()], [now - 86400, now])


class QueueTest(unittest.TestCase):
    def test_unheld_files_are_not_counted(self):
        with tempfile.TemporaryDirectory() as directory:
            (Path(directory) / "slot-0").write_text("lane 4\n")
            (Path(directory) / "ticket.0.1.short").write_text("")
            self.assertEqual(sampler.queue_state(Path(directory)), {"slots": {}, "tickets": {}, "hosts": 0})


if __name__ == "__main__":
    unittest.main()
