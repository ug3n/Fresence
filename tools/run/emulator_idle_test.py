#!/usr/bin/env python3
"""Which emulators emulator_idle.py stops, on a fake machine: nothing of the real one is asked or stopped."""
import contextlib
import fcntl
import io
import os
import shutil
import subprocess
import tempfile
import time
import unittest
from pathlib import Path

import emulator_idle as idle

REPO = Path(__file__).resolve().parents[2]
LIMIT = 30 * 60
NOW = time.time()

SS = """ESTAB 0 0 127.0.0.1:48421 127.0.0.1:5599
\t ts sack cubic rto:207 bytes_sent:1543 bytes_acked:1544 bytes_received:1396 segs_out:12 lastsnd:5389 lastrcv:5387 lastack:5300
"""
DUMPSYS = """  mLastWakeTime=0 (189639 ms ago)
  mLastInteractivePowerHintTime=187244 (2395 ms ago)
 mLastUserActivityTime(excludingAttention)=187244
  lastUserActivityTime=187244 (2395 ms ago)
  lastUserActivityTimeNoChangeLights=68563 (121076 ms ago)
"""


class FakeMachine:
    def __init__(self, *emulators):
        self.listed = list(emulators)
        self.bytes, self.quiet, self.input, self.probe_bytes = 1000, 24 * 3600, None, 500
        self.probes, self.stopped = [], []

    def emulators(self):
        return self.listed

    def traffic(self, emulator):
        return idle.Traffic(self.bytes, self.quiet)

    def input_quiet(self, emulator):
        self.probes.append(emulator.port)
        self.bytes += self.probe_bytes
        return self.input

    def settle(self):
        pass

    def stop(self, emulator):
        self.stopped.append(emulator.port)
        return 0


def old_emulator(pid=41, port=5598):
    return idle.Emulator(pid, "fresence-ui", port, NOW - 40 * 3600)


class IdleTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root, True)
        self.locks = self.root / "unsynced/android/locks"
        self.locks.mkdir(parents=True)
        self.emulator = old_emulator()
        self.machine = FakeMachine(self.emulator)

    def run_pass(self, now=NOW, dry_run=False):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            idle.check(self.machine, self.root, LIMIT, dry_run, now)
        return out.getvalue()

    def guard(self, age):
        file = self.locks / "emulator-5598.guard"
        file.touch()
        os.utime(file, (NOW - age, NOW - age))

    def bash_lock(self, then):
        script = f'ROOT=/wt LOCK_TOOL=tools/run/android LOCK_NAME=emulator-5598 LOCK_HELD_ENV=X LOCK_BASE="{self.locks}/emulator-5598"\n. "{REPO}/tools/run/lock.sh"\ntake_lock record\n{then}\n'
        return subprocess.Popen(["bash", "-c", script], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)

    def test_an_emulator_left_running_for_hours_is_stopped(self):
        self.guard(age=5 * 3600)
        out = self.run_pass()
        self.assertEqual(self.machine.stopped, [5598])
        self.assertIn("unused for 300 min", out)

    def test_an_emulator_that_has_just_booted_is_kept(self):
        self.machine.listed = [idle.Emulator(41, "fresence", 5598, NOW - 60)]
        self.run_pass()
        self.assertEqual(self.machine.stopped, [])

    def test_a_long_command_that_holds_the_lock_keeps_it(self):
        holder = self.bash_lock("echo held; read -r _")
        self.addCleanup(holder.wait)
        self.addCleanup(holder.stdin.close)
        self.addCleanup(holder.stdout.close)
        self.assertEqual(holder.stdout.readline(), "held\n")
        self.guard(age=5 * 3600)
        self.run_pass()
        self.assertEqual(self.machine.stopped, [])

    def test_the_end_of_a_command_counts_as_use_not_only_its_start(self):
        guard = self.locks / "emulator-5598.guard"
        run = self.bash_lock(f'touch -d "5 hours ago" "{guard}"')
        run.communicate()
        self.assertLess(time.time() - guard.stat().st_mtime, 60)

    def test_a_recent_dev_android_command_keeps_it(self):
        self.guard(age=600)
        self.run_pass()
        self.assertEqual(self.machine.stopped, [])

    def test_raw_adb_that_never_takes_the_lock_keeps_it(self):
        self.guard(age=5 * 3600)
        self.machine.quiet = 90
        self.run_pass()
        self.assertEqual(self.machine.stopped, [])
        self.assertEqual(self.machine.probes, [], "the guest is asked only once the host signals say idle")

    def test_a_click_in_the_window_that_moves_no_adb_bytes_keeps_it(self):
        self.guard(age=5 * 3600)
        self.machine.input = 120
        self.run_pass()
        self.assertEqual(self.machine.stopped, [])

    def test_its_own_question_to_the_guest_does_not_count_as_use(self):
        self.machine.input = LIMIT - 120
        self.run_pass()
        self.assertEqual(self.machine.stopped, [])
        self.machine.input, self.machine.quiet = LIMIT + 60, 1
        self.run_pass(now=NOW + 180)
        self.assertEqual(self.machine.stopped, [5598])

    def test_bytes_moved_between_two_passes_keep_it(self):
        self.machine.input = LIMIT - 120
        self.run_pass()
        self.machine.bytes, self.machine.quiet = self.machine.bytes + 10, 5
        self.run_pass(now=NOW + 180)
        self.assertEqual(self.machine.stopped, [])

    def test_a_dry_run_creates_nothing_and_hides_its_question_from_a_running_watch(self):
        state = self.root / "unsynced/android/idle/emulator-5598.json"
        self.run_pass(dry_run=True)
        self.assertFalse(state.parent.exists())
        self.machine.input = LIMIT - 120
        self.run_pass()
        self.run_pass(now=NOW + 180, dry_run=True)
        self.machine.input, self.machine.quiet = LIMIT + 60, 1
        self.run_pass(now=NOW + 360)
        self.assertEqual(self.machine.stopped, [5598])

    def test_a_dry_run_names_what_it_would_stop_and_stops_nothing(self):
        out = self.run_pass(dry_run=True)
        self.assertIn("would stop emulator-5598 (fresence-ui, pid 41)", out)
        self.assertEqual(self.machine.stopped, [])

    def test_the_watch_stops_the_idle_one_and_ends_once_none_is_left(self):
        def sleep(seconds):
            self.machine.listed = [] if self.machine.stopped else self.machine.listed

        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(idle.watch(self.machine, self.root, LIMIT, sleep=sleep), 0)
        self.assertEqual(self.machine.stopped, [5598])

    def test_a_second_watch_ends_at_once(self):
        lock = self.root / "unsynced/android/idle/watch.lock"
        lock.parent.mkdir(parents=True)
        with open(lock, "w") as held:
            fcntl.flock(held, fcntl.LOCK_EX)
            self.assertEqual(idle.watch(self.machine, self.root, LIMIT, sleep=self.fail), 0)
        self.assertEqual(self.machine.stopped, [])


class HostTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, True)

    def executable(self, path, text):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)
        path.chmod(0o755)

    def process(self, pid, argv, ticks=500):
        entry = self.tmp / "proc" / str(pid)
        entry.mkdir(parents=True)
        (entry / "cmdline").write_bytes("\0".join(argv).encode() + b"\0")
        (entry / "stat").write_text(f"{pid} (qemu system) " + " ".join(["S", *["0"] * 18, str(ticks), "0"]))

    def test_only_emulators_the_harness_started_are_looked_at(self):
        qemu = "/sdk/emulator/qemu/linux-x86_64/qemu-system-x86_64"
        flags = ["-memory", "2048", "-no-snapshot-load", "-no-snapshot-save", "-no-boot-anim"]
        self.process(10, [qemu, "-avd", "fresence-offline", "-port", "5582", *flags])
        self.process(11, [qemu, "-avd", "fresence", "-port", "5564"])
        self.process(12, [qemu, "-avd", "Pixel_8_API_35", "-port", "5566", *flags])
        self.process(13, ["/usr/bin/rg", "qemu-system", "-avd", "fresence", "-port", "5568", *flags])
        (self.tmp / "proc/stat").write_text("cpu 1 2\nbtime 1000\n")
        found = idle.harness_emulators(self.tmp / "proc")
        self.assertEqual(found, [idle.Emulator(10, "fresence-offline", 5582, 1000 + 500 / os.sysconf("SC_CLK_TCK"))])

    def test_reads_the_adb_socket_and_the_guest_input_time(self):
        self.assertEqual(idle.parse_traffic(SS), idle.Traffic(1543 + 1396, 5.387))
        self.assertIsNone(idle.parse_traffic(""))
        self.assertEqual(idle.parse_input_quiet(DUMPSYS), 2.395)
        self.assertIsNone(idle.parse_input_quiet("error: device offline"))

    def test_stops_through_dev_android_down_which_takes_the_lock_itself(self):
        called = self.tmp / "called"
        self.executable(self.tmp / "tools/run/android", f'#!/bin/sh\necho "$* $DEV_AVD $DEV_EMULATOR_PORT $ANDROID_SERIAL held=${{DEV_ANDROID_LOCKED:-no}}" > "{called}"\nexit 75\n')
        machine = idle.Machine(self.tmp)
        machine.checkout = self.tmp / "removed-worktree"
        os.environ["DEV_ANDROID_LOCKED"] = "1"
        self.addCleanup(os.environ.pop, "DEV_ANDROID_LOCKED", None)
        self.assertEqual(machine.stop(old_emulator()), idle.EX_TEMPFAIL)
        self.assertEqual(called.read_text(), "--no-wait down fresence-ui 5598 emulator-5598 held=no\n")

    def test_dev_android_starts_the_watch_with_the_emulator(self):
        called = self.tmp / "called"
        self.executable(self.tmp / "bin/python3", f'#!/bin/sh\necho "$*" > "{called}.tmp" && mv "{called}.tmp" "{called}"\n')
        self.executable(self.tmp / "bin/emulator", "#!/bin/sh\n")
        script = (f'set -euo pipefail\nROOT=/wt MAIN_ROOT="{self.tmp}" LOG="{self.tmp}/emulator.log" AVD_NAME=fresence EMULATOR_PORT=5564 EMULATOR_FLAGS=(-no-boot-anim)\n'
                  f"""eval "$(sed -n '/^start_emulator() {{/,/^}}/p; /^watch_idle() {{/,/^}}/p' "{REPO}/tools/run/android")"\nstart_emulator\nwait\nfor _ in $(seq 50); do [ -f "{called}" ] && break; sleep 0.1; done\n""")
        subprocess.run(["bash", "-c", script], env={**os.environ, "PATH": f"{self.tmp}/bin:{os.environ['PATH']}"}, check=True, timeout=30)
        self.assertEqual(called.read_text(), f"-I /wt/tools/run/emulator_idle.py --watch --root {self.tmp}\n")


if __name__ == "__main__":
    unittest.main()
