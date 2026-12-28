# /// script
# requires-python = ">=3.11"
# ///
import fcntl
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from datetime import datetime, timedelta
from unittest import mock


script = Path(__file__).resolve().parent.joinpath("gradle").read_text()
offload_script = Path(__file__).resolve().parent.joinpath("offload.sh").read_text()
functions = "\n".join(
    [re.search(rf"^{name}\(\) \{{\n.*?^\}}", script, re.M | re.S)[0]
     for name in ("offloadable", "heavy_here", "heavy_starts_here", "heavy_places", "acquire", "kind_peak_gb", "min_available_gb",
                  "kind_busy_here", "write_holder", "note_lock_holder", "heavy_ramped", "take_heavy", "acquire_with_memory", "waiting_for_memory",
                  "heavy_kind", "filtered_record_run", "filtered_outside_verify", "own_slots", "first_in_line", "ticket_blocked", "heavy_slots", "host_memory_gb", "host_has_go", "needs_go", "test_env_ready_command", "host_has_test_env", "host_has_rust", "needs_cargo", "host_slot_fits", "host_refusal", "acquire_offload_slot",
                  "snapshot_run", "snapshot_only_run", "probe_tree_clean", "snapshot_hosts", "record_host", "golden_record_run", "long_excludes", "tilefit_goldens", "pull_goldens", "host_goldens_export", "host_verify_log", "offload_hosts", "offload_first", "local_slot_free", "local_start_ready",
                  "take_ticket", "wait_reason", "wait_detail", "dominant_wait_reason", "dominant_wait_detail", "queue", "peak_stop", "record_run", "result_xml", "slow_advisory", "arm_run_limit", "disarm_run_limit", "on_exit",
                  "run_clock", "idle_start", "idle_stop", "kill_tree", "host_run_alive_script",
                  "size_mb", "tests_as_property", "runs_headless", "memory_cap", "cap_scope", "daemon_homes", "scope_oom_killed", "check_memory_cap", "keep_task_times", "run", "finish",
                  "tree_hash", "reuse_eligible", "reuse_key", "reuse_lookup", "reuse_store", "store_finish",
                  "pull_results", "impact_log_dir", "host_impact_digest", "pull_impact", "host_script", "offload_timing", "run_offloaded", "offload_runs", "leave_host", "infra_cause", "hung_classes", "infra_retry", "last_attempt", "offload_reachable", "offload_down_seconds", "offload_failed_retry", "opportunistic_up", "opportunistic_down", "opportunistic_refresh", "opportunistic_reachable", "mark_offload_lost", "mark_offload_failed", "hush_on", "off_hosts", "hush_host", "hush_command", "local_slots_idle", "hush_reap", "stop_client", "cancel_build", "hush_yield", "hush_watch", "hush_unwatch", "gate_note", "gate_active", "lane_run", "lane_checkout", "own_tree_claim", "stable_init_script", "lane_builds", "lane_cap_reached", "stop_daemons", "host_stop_orphans",
                  "candidate_hosts", "box_quiet", "tree_compiled", "host_waiting", "offload_host_side", "stop_lru_daemon", "daemon_scopes",
                  "scope_last_used", "lru_daemon_scope", "warm_sets_fit", "trim_warm_sets", "daemon_idle_flag",
                  "history_peaks", "peak_table", "measured_peak_gb", "derived_slot_cap", "reserved_gb", "free_gb", "admit_here",
                  "daemon_last_used", "scope_has_client", "idle_daemon_scopes", "host_short_slots",
                  "recording_run", "args_with_list_files", "resume_args", "background_run", "lane_waiting_here", "background_yields", "ticket_overdue", "mark_heavy_live", "unmark_heavy_live", "heavy_quiet", "recording_waits_for_quiet", "default_run_seconds", "record_cooling_down", "ticket_waiting_in", "run_waiting", "record_preempted", "record_yield", "record_requeue", "attempt_reported", "stop_host_run",
                  "spread_filters", "spread_child_args", "spread_plan", "spread_run")]
    + ['ROOT="${ROOT:-/nonexistent}" OFFLOAD_MAIN="${OFFLOAD_MAIN:-/nonexistent}" RUN_ROOT="${RUN_ROOT:-/nonexistent}"']
    + ['HUSH="${LOCKS:-/nonexistent}/hush" yielded=false record_yielded=false record_yields=0 record_window=false record_since="" host_run_open=false OFF_HOSTS="${OFF_HOSTS:-/nonexistent}" RECORDING="${RECORDING:-}" hush_watch_pid="" can_offload=false']
    + re.findall(r'^\[\[ .* "\$ROOT/client.*\]\] \|\| (APP=client .*)$', script, re.M)
    + ["HARNESS_APP=client"]
    + re.findall(r"^(?:SPREAD_[A-Z_]+=.*|spread_pids=\(\))$", script, re.M)
    + re.findall(r"^HUSH_(?:POLL|REAP)_SECONDS=.*$", script, re.M)
    + re.findall(r"^WAIT_REASONS=.*$", script, re.M)
    + re.findall(r"^(?:MEMINFO|LOADAVG|GATE_MIN_MEM_GB|GATE_MAX_LOAD_PER_CORE|GATE_MAX_LANE_BUILDS|SHORT_LOCAL_MAX_LOAD_PER_CORE)=.*$", script, re.M)
    + re.findall(r"^OFFLOAD_(?:DOWN_RETRY|DOWN_BANNER|UP_TRUST|PROBE_RETRY|NO_PLACE_NOTE|OPPORTUNISTIC_[A-Z_]+|FAILED_RETRY|FAILED_RETRY_MAX)_SECONDS=.*$", script, re.M)
    + [re.search(r"^OFFLOAD_OPPORTUNISTIC_MARK=.*$", offload_script, re.M)[0],
       re.search(r"^OFFLOAD_RUST_TARGETS=.*$", offload_script, re.M)[0],
       re.search(r"^host_opportunistic\(\) \{\n.*?^\}", offload_script, re.M | re.S)[0],
       re.search(r"^rust_ready_command\(\) \{\n.*?^\}", offload_script, re.M | re.S)[0]]
    + re.findall(r"^offload_refusals=\(\)$", script, re.M)
    + re.findall(r"^OFFLOAD_UNSENT=.*$", offload_script, re.M)
    + re.findall(r"^(?:WARM_SET_GB|WARM_RESERVE_GB|LOW_MEMORY_HOST_GB|LOW_MEMORY_DAEMON_IDLE_MS)=.*$", script, re.M)
    + re.findall(r"^(?:ATTEMPT_MARK|INFRA_CAUSES|CODE_FAILURES|RETRY_NEVER_STATUSES|infra_retried)=.*$", script, re.M)
    + re.findall(r"^OWN_TREE_BUSY=.*$", script, re.M)
    + re.findall(r"^(?:REUSE_HOURS|REUSE_LOST_CAUSES|store_task)=.*$", script, re.M)
    + re.findall(r"^(?:[A-Z]+_PEAK_GB|HEAVY_MARGIN_GB|HEAVY_RAMP_SECONDS|OFFLOAD_TWO_HEAVY_MIN_GB|HEAVY_YIELD_SECONDS|OFFLOAD_FIRST_EXTRA_GB"
                 r"|HEAVY_OFFLOAD_AFTER_SECONDS|BACKGROUND_YIELD_SECONDS|INFRA_AVOID_SECONDS|OFFLOAD_ONLY_WAIT_SECONDS|OFFLOAD_NO_HOST|PEAK_HISTORY_ROWS|PEAK_MIN_SAMPLES|PEAK_TABLE_TTL_SECONDS"
                 r"|SLOT_CORES_PER_BUILD|SLOT_CAP_MAX|SLOT_CAP_FALLBACK|IDLE_DAEMON_MIN_SECONDS|RECORD_[A-Z_]+)=.*$", script, re.M)
)
GATE_FUNCTION = re.search(r"^gate_local_refused\(\) \{\n.*?^\}", script, re.M | re.S)[0]
prelude = functions + "\nSLOTS=2 RUN_LOG_DAYS=3 PEER_LOCKS=()\navailable_gb() { echo 16; }\ngate_local_refused() { return 1; }\n" + \
    'run_clock() { echo "$SECONDS 0"; }\nidle_start() { :; }\nOFFLOAD_SSH_CONFIG=/nonexistent\n'
PEAK_GB = {name.lower(): int(gb) for name, gb in re.findall(r"^([A-Z]+)_PEAK_GB=(\d+)", script, re.M)}
MARGIN_GB = int(re.search(r"^HEAVY_MARGIN_GB=(\d+)", script, re.M)[1])
EXTRA_GB = int(re.search(r"^OFFLOAD_FIRST_EXTRA_GB=(\d+)", script, re.M)[1])
TOOLS = Path(__file__).resolve().parent
INIT_HARNESS = Path(tempfile.mkdtemp())
(INIT_HARNESS / "tools/test").mkdir(parents=True)
(INIT_HARNESS / "tools/test/skip-tests.init.gradle").write_text(TOOLS.parent.joinpath("test/skip-tests.init.gradle").read_text())
sys.path.insert(0, str(TOOLS))
sys.path.insert(0, str(TOOLS.parent / "test"))
sys.path.insert(0, str(TOOLS.parent / "merge"))
import build_digest  # noqa: E402
import gradle_peak  # noqa: E402
import harness  # noqa: E402


def copy_tool(name, root):
    source = next(TOOLS.parent.glob(f"*/{name}"))
    target = root / "tools" / source.parent.name / name
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy(source, target)


def install_gradle(tree, text):
    target = tree / "tools/build/gradle"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(text)
    target.chmod(0o755)
    link = tree / "dev/gradle"
    link.parent.mkdir(exist_ok=True)
    if not link.is_symlink():
        link.symlink_to("../tools/build/gradle")


def need_gb(kind):
    return PEAK_GB[kind] + MARGIN_GB


def environ_without_fresence():
    return {k: v for k, v in os.environ.items() if not k.startswith("FRESENCE_")}


def write_load(directory, per_core):
    (directory / "loadavg").write_text(f"{per_core * os.cpu_count():.2f} 1.00 1.00 1/500 12345\n")


def run_bash(code, env, *args, check=True):
    return subprocess.run(["bash", "-euc", prelude + code, "test", *args], env=env, text=True, capture_output=True, check=check,
                          timeout=30)


class HeavyGateTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.locks = Path(self.tmp.name)
        self.env = environ_without_fresence()
        self.env.update(LOCKS=self.tmp.name, PRIMARY_OFFLOAD_HOST="other-host", ROOT="/repo",
                        SNAPSHOT_PROBE="", LOOP="", SNAPSHOT_HOSTS=str(self.locks / "snapshot-hosts"),
                        FRESENCE_LOADAVG=str(self.locks / "loadavg"))
        write_load(self.locks, 0.5)

    def load(self, per_core):
        write_load(self.locks, per_core)

    def bash(self, code, *args, heavy=True, kind="testset"):
        return run_bash(f'heavy={int(heavy)} kind="{kind if heavy else ""}"\n' + code, self.env, *args).stdout.strip()

    def hold_heavy(self, kind="testset"):
        """What a running heavy build holds: the shared heavy lock, and the test set lock for a test set."""
        lock = open(self.locks / "heavy-local", "w")
        self.addCleanup(lock.close)
        fcntl.flock(lock, fcntl.LOCK_SH)
        if kind in ("testset", "testpart"):
            alone = open(self.locks / "heavy-testset", "w")
            self.addCleanup(alone.close)
            fcntl.flock(alone, fcntl.LOCK_EX if kind == "testset" else fcntl.LOCK_SH)

    def clear_ramp(self):
        (self.locks / "heavy-started").unlink(missing_ok=True)

    def slots_free(self):
        return self.bash('flock -n "$LOCKS/slot-0" true && flock -n "$LOCKS/slot-1" true && echo free')

    def test_first_heavy_takes_the_lock_and_a_slot(self):
        self.assertEqual(self.bash('acquire_with_memory && heavy_here && ! flock -n "$LOCKS/slot-0" true && echo held'), "held")

    def test_busy_checkout_leaves_slots_for_another_checkout(self):
        with open(self.locks / "taken", "w") as build:
            fcntl.flock(build, fcntl.LOCK_EX)
            out = self.bash('BUILD_LOCK="$LOCKS/taken"; acquire_with_memory || echo blocked; '
                            'flock -n "$LOCKS/slot-0" true && echo free; '
                            'BUILD_LOCK="$LOCKS/other"; acquire_with_memory && ! flock -n "$BUILD_LOCK" true && echo taken',
                            heavy=0, kind="")
            self.assertEqual(out, "blocked\nfree\ntaken")

    def test_second_test_set_is_refused_and_holds_no_slot(self):
        self.hold_heavy()
        self.assertEqual(self.bash('acquire_with_memory || echo refused; flock -n "$LOCKS/slot-0" true && flock -n "$LOCKS/slot-1" true && echo free'),
                         "refused\nfree")
        self.assertEqual(self.slots_free(), "free")

    def test_parts_of_a_test_set_start_beside_each_other(self):
        self.hold_heavy("testpart")
        self.clear_ramp()
        self.assertEqual(self.bash('acquire_with_memory && echo got', kind="testpart"), "got")

    def test_a_part_waits_for_a_whole_test_set(self):
        self.hold_heavy()
        self.assertEqual(self.bash('acquire_with_memory || echo refused', kind="testpart"), "refused")

    def test_a_whole_test_set_waits_for_a_part(self):
        self.hold_heavy("testpart")
        self.assertEqual(self.bash('acquire_with_memory || echo refused'), "refused")

    def test_a_part_names_its_kind_and_the_parts_task_is_a_whole_set(self):
        for expected, args in (
                ("testpart", [":screens:jvmTestCard"]), ("testpart", [":screens:jvmTestGuards", ":screens:jvmTestRoom"]),
                ("testset", [":screens:jvmTestParts"]), ("testset", [":screens:jvmTestCard", ":screens:jvmTestParts"]),
                ("", [":screens:jvmTestCard", "--tests", "*Tile*"])):
            with self.subTest(args=args):
                self.assertEqual(self.bash('heavy_kind "$@"', *args), expected)

    def test_a_lint_starts_beside_a_running_test_set(self):
        self.hold_heavy()
        self.assertEqual(self.bash('acquire_with_memory && echo got', kind="lint"), "got")

    def test_every_kind_but_the_test_set_starts_beside_a_running_test_set(self):
        for kind in ("snapshot", "assemble", "lint"):
            with self.subTest(kind=kind):
                self.clear_ramp()
                self.assertEqual(self.bash('acquire_with_memory && echo got', kind=kind), "got")

    def test_a_test_set_starts_beside_a_running_lint(self):
        self.hold_heavy("lint")
        self.assertEqual(self.bash('acquire_with_memory && echo got'), "got")

    def test_a_short_run_passes_a_running_test_set(self):
        self.hold_heavy()
        self.assertEqual(self.bash("acquire_with_memory && echo got", heavy=False), "got")

    def test_a_heavy_run_right_behind_another_waits_out_the_ramp(self):
        self.assertEqual(self.bash('acquire_with_memory && echo got', kind="lint"), "got")
        self.assertEqual(self.bash('acquire_with_memory || echo refused', kind="assemble"), "refused")
        old = time.time() - 120
        os.utime(self.locks / "heavy-started", (old, old))
        self.assertEqual(self.bash('acquire_with_memory && echo got', kind="assemble"), "got")

    def test_a_refused_heavy_run_leaves_no_ramp_stamp(self):
        self.hold_heavy()
        self.bash('acquire_with_memory || true')
        self.assertFalse((self.locks / "heavy-started").exists())

    def test_heavy_is_refused_without_a_free_slot_and_releases_the_lock(self):
        self.assertEqual(
            self.bash('exec 7>"$LOCKS/slot-0"; flock 7; exec 8>"$LOCKS/slot-1"; flock 8; '
                      'acquire_with_memory || echo refused; ! heavy_here && echo lock free'),
            "refused\nlock free")

    def take_host_slot(self, host, memory_gb, kind="snapshot"):
        stubs = (f'offload_first() {{ true; }}; offload_hosts() {{ echo {host}; }}; offload_reachable() {{ true; }}; '
                 f'needs_go() {{ false; }}; on_host() {{ echo {memory_gb}; }}; args=()\n')
        return self.bash(stubs + f'exec 5>"$LOCKS/offload-{host}-0"; flock 5\n'
                         'if acquire_offload_slot; then echo "$OFFLOAD_HOST took a slot"; else echo refused; fi', kind=kind)

    def hold_slots(self, *slots):
        for slot in slots:
            lock = open(self.locks / f"slot-{slot}", "w")
            self.addCleanup(lock.close)
            fcntl.flock(lock, fcntl.LOCK_EX)

    def queue(self, heavy, gb=16, extra="", kind="testset"):
        stubs = (f'available_gb() {{ echo {gb}; }}; offload_hosts() {{ echo pc; }}; offload_reachable() {{ true; }}; '
                 'needs_go() { false; }; on_host() { echo 32; }; args=(); can_offload=true; URGENT=""; MAX_QUEUE_WAIT_SECONDS=5\n'
                 'slot_waited=0 memory_waited=0; ')
        out = self.bash(stubs + extra + '\nqueue; echo "offload=$offload host=${OFFLOAD_HOST:-}"; '
                        'flock -n "$LOCKS/offload-pc-0" true && flock -n "$LOCKS/offload-pc-1" true && echo host-free || echo host-taken', heavy=heavy, kind=kind)
        return out.splitlines()

    def wait_with_offload_off(self, why):
        self.hold_slots(0, 1)
        code = (f'offload_hosts() {{ echo pc; }}; args=(); can_offload=false; URGENT=""; MAX_QUEUE_WAIT_SECONDS=3; OFFLOAD_OFF_NOTE_SECONDS=1\n'
                f'slot_waited=0 memory_waited=0 OFFLOAD_MAIN=/repo offload_off_why="{why}"; queue')
        return run_bash('heavy=0 kind=""\n' + code, self.env, check=False).stderr

    def test_a_run_kept_here_by_offload_off_says_so_while_it_waits(self):
        self.assertIn("waiting here because FRESENCE_OFFLOAD_OFF is set", self.wait_with_offload_off("FRESENCE_OFFLOAD_OFF is set"))

    def test_a_run_that_could_offload_has_no_offload_off_note(self):
        self.assertNotIn("waiting here because", self.wait_with_offload_off(""))

    def test_a_short_run_builds_here_when_a_local_slot_is_free(self):
        self.assertEqual(self.queue(False), ["offload=false host=", "host-free"])

    def test_save_check_does_not_queue_or_use_the_last_slot(self):
        self.hold_slots(1)
        code = ('heavy=0 kind="" FRESENCE_SAVE_JOB=1 URGENT="" args=(); '
                'SLOTS=$(own_slots :screens:jvmTest --tests SomeTest); '
                'sleep() { exit 55; }; queue')
        done = run_bash(code, self.env, check=False)
        self.assertEqual(done.returncode, 3, done.stderr)
        self.assertIn("no spare slot", done.stderr)
        self.assertFalse(list(self.locks.glob("ticket.*")))

    def test_save_check_uses_an_idle_box_and_yields_to_the_next_waiter(self):
        self.assertEqual(self.bash('FRESENCE_SAVE_JOB=1; SLOTS=$(own_slots :screens:jvmTest --tests SomeTest); acquire && echo started'), "started")
        self.hold_ticket("ticket.1.1.short")
        old = time.time() - 5
        os.utime(self.locks / "ticket.1.1.short", (old, old))
        self.assertEqual(self.bash('FRESENCE_SAVE_JOB=1; trap "echo yielded; exit 0" USR2; hush_watch; wait "$hush_watch_pid"'), "yielded")

    def test_an_explicit_run_of_a_busy_checkout_can_still_offload(self):
        with open(self.locks / "busy", "w") as build:
            fcntl.flock(build, fcntl.LOCK_EX)
            self.assertEqual(self.queue(False, extra='BUILD_LOCK="$LOCKS/busy"')[0], "offload=true host=pc")

    def test_a_ticket_for_a_busy_checkout_does_not_block_another_lane(self):
        self.hold_ticket("ticket.1.1.short", f"\n{self.locks}/busy\n")
        with open(self.locks / "busy", "w") as build:
            fcntl.flock(build, fcntl.LOCK_EX)
            self.assertEqual(self.queue(False, extra='BUILD_LOCK="$LOCKS/free"')[0], "offload=false host=")

    def test_a_short_run_goes_to_the_host_when_both_local_slots_are_held(self):
        self.hold_slots(0, 1)
        self.assertEqual(self.queue(False), ["offload=true host=pc", "host-taken"])

    def test_a_short_run_takes_the_one_slot_left(self):
        self.hold_slots(0)
        self.assertEqual(self.queue(False), ["offload=false host=", "host-free"])

    def test_a_short_run_goes_to_the_host_under_the_memory_floor_with_a_free_slot(self):
        self.assertEqual(self.queue(False, gb=3), ["offload=true host=pc", "host-taken"])

    def test_a_short_run_behind_a_waiter_goes_to_the_host(self):
        self.hold_ticket("ticket.1.1.short")
        self.assertEqual(self.queue(False), ["offload=true host=pc", "host-taken"])

    def test_a_probe_still_forces_the_host_with_a_free_slot(self):
        self.assertEqual(self.queue(False, extra='SNAPSHOT_PROBE=pc'), ["offload=true host=pc", "host-taken"])

    def test_a_queue_set_environment_does_not_move_a_heavy_run_to_the_host(self):
        with mock.patch.dict(os.environ, {"FRESENCE_OFFLOAD_FIRST": "1", "FRESENCE_GRADLE_LOOP": "1", "FRESENCE_VERIFY_PARENT": "cycle"}):
            self.setUp()
        self.assertEqual(self.queue(True), ["offload=false host=", "host-free"])

    def test_a_heavy_run_with_room_still_waits_for_a_local_slot_before_the_host(self):
        self.assertEqual(self.queue(True), ["offload=false host=", "host-free"])

    def test_a_heavy_run_goes_to_the_host_first_under_its_peak_plus_the_offload_margin(self):
        for kind in PEAK_GB:
            with self.subTest(kind=kind):
                below = need_gb(kind) + EXTRA_GB - 1
                self.assertEqual(self.queue(True, gb=below, kind=kind), ["offload=true host=pc", "host-taken"])
                self.assertEqual(self.queue(True, gb=below + 1, kind=kind), ["offload=false host=", "host-free"])
                self.clear_ramp()

    def hush(self):
        (self.locks / "hush").touch()

    def test_under_hush_a_short_run_goes_to_the_host_past_free_local_slots(self):
        self.hush()
        self.assertEqual(self.queue(False), ["offload=true host=pc", "host-taken"])

    def test_under_hush_a_heavy_run_goes_to_the_host_without_waiting_for_a_local_slot(self):
        self.hush()
        self.assertEqual(self.queue(True), ["offload=true host=pc", "host-taken"])

    def test_under_hush_a_run_that_cannot_leave_waits_says_why_and_takes_no_local_slot(self):
        self.hush()
        code = ('offload_hosts() { echo pc; }; args=(); can_offload=false; URGENT=""; MAX_QUEUE_WAIT_SECONDS=2; OFFLOAD_OFF_NOTE_SECONDS=60\n'
                'slot_waited=0 memory_waited=0 keep_reason="task arg=:androidApp:assembleRelease" offload_off_why=""; queue')
        done = run_bash('heavy=0 kind=""\n' + code, self.env, check=False)
        self.assertEqual(done.returncode, 3)
        self.assertIn("hush is on and this run cannot go to a host (task arg=:androidApp:assembleRelease)", done.stderr)
        self.assertIn("giving up: hush is on", done.stderr)
        self.assertEqual(self.slots_free(), "free")

    def test_a_run_waiting_under_hush_builds_here_once_hush_is_off(self):
        self.hush()
        threading.Timer(1.5, (self.locks / "hush").unlink).start()
        self.assertEqual(self.queue(False, extra="can_offload=false OFFLOAD_OFF_NOTE_SECONDS=60 offload_off_why="),["offload=false host=", "host-free"])

    def test_a_test_set_beside_another_test_set_still_goes_to_the_host_first(self):
        self.hold_heavy()
        self.assertEqual(self.queue(True), ["offload=true host=pc", "host-taken"])

    def test_a_lint_beside_a_test_set_builds_here_when_there_is_room(self):
        self.hold_heavy()
        self.assertEqual(self.queue(True, kind="lint"), ["offload=false host=", "host-free"])

    def test_an_extra_shard_goes_to_the_host_and_leaves_the_place_here_to_the_batch(self):
        self.assertEqual(self.queue(True, extra='export FRESENCE_OFFLOAD_FIRST=1'), ["offload=true host=pc", "host-taken"])

    LANE = "ROOT=/repo/.claude/worktrees/lane"
    POOL = "ROOT=/repo/unsynced/wt/verify-pool-1"

    def test_a_pool_run_takes_neither_a_host_nor_the_local_slot_while_a_lane_waits(self):
        self.hold_ticket("ticket.5.5.lane-short")
        out = self.queue(False, extra=f"{self.POOL}; sleep() {{ echo waited; command sleep 1; }}; BACKGROUND_YIELD_SECONDS=2; OFFLOAD_OFF_NOTE_SECONDS=60 offload_off_why=")
        self.assertIn("waited", out)
        self.assertEqual(out[-2:], ["offload=false host=", "host-free"])

    def test_a_pool_run_waits_for_a_landing_presubmit_too(self):
        self.hold_ticket("ticket.0.5.heavy")
        self.assertEqual(self.bash(f'{self.POOL}; background_yields && echo yields', heavy=False), "yields")

    def test_the_presubmit_of_a_landing_is_not_in_the_background(self):
        code = f'{self.POOL}; URGENT=1; background_run || echo front; LOOP=1; background_run && echo back'
        self.assertEqual(self.bash(code, heavy=False).split(), ["front", "back"])

    def test_a_host_takes_the_word_of_the_box_that_queued_the_run(self):
        code = (f'{self.POOL}; FRESENCE_GRADLE_BACKGROUND=0; background_run || echo front; '
                'ROOT=/repo; FRESENCE_GRADLE_BACKGROUND=1; background_run && echo back')
        self.assertEqual(self.bash(code, heavy=False).split(), ["front", "back"])

    def test_a_host_run_starts_its_cap_with_the_wait_it_already_had(self):
        self.hold_ticket("ticket.5.5.lane-short")
        code = (f'exec 7>&-; URGENT=""; {self.POOL}; FRESENCE_GRADLE_BACKGROUND_WAITED=$BACKGROUND_YIELD_SECONDS; '
                'take_ticket 0; background_yields || echo builds')
        self.assertEqual(self.bash(code, heavy=False), "builds")

    def test_a_pool_run_builds_here_with_no_lane_waiting(self):
        self.assertEqual(self.bash(f'{self.POOL}; background_yields || echo builds', heavy=False), "builds")

    def overdue_ticket(self, name):
        self.hold_ticket(name)
        old = time.time() - 3600
        os.utime(self.locks / name, (old, old))
        return self.locks / name

    def test_a_pool_run_stops_yielding_after_the_cap(self):
        self.hold_ticket("ticket.5.5.lane-short")
        own = self.overdue_ticket("ticket.0.2.bg-short")
        self.assertEqual(self.bash(f'{self.POOL}; ticket="{own}"; background_yields || echo builds', heavy=False), "builds")

    def test_a_lane_run_waits_its_turn_behind_a_pool_run_past_the_cap(self):
        self.overdue_ticket("ticket.0.1.bg-short")
        own = self.locks / "ticket.5.5.lane-short"
        own.touch()
        self.assertEqual(self.bash(f'{self.LANE}; URGENT=""; ticket="{own}"; first_in_line || echo behind', heavy=False), "behind")

    def test_a_recording_waits_for_a_quiet_box(self):
        recording = 'RECORDING=1; recording_waits_for_quiet && echo waits || echo starts'
        self.assertEqual(self.bash(recording), "starts")
        self.bash('mark_heavy_live; unmark_heavy_live')
        self.assertEqual(self.bash(recording), "waits")
        old = time.time() - 700
        os.utime(self.locks / "heavy-last", (old, old))
        self.assertEqual(self.bash(recording), "starts")
        (self.locks / "heavy-live" / str(os.getpid())).touch()
        self.assertEqual(self.bash(recording), "waits")
        self.assertEqual(self.bash(f'FRESENCE_GRADLE_BACKGROUND=1; {recording}'), "starts")

    def test_a_killed_heavy_run_does_not_keep_the_box_busy(self):
        (self.locks / "heavy-live").mkdir()
        (self.locks / "heavy-live" / "999999999").touch()
        self.assertEqual(self.bash('heavy_quiet && echo quiet'), "quiet")

    def test_a_short_run_and_a_recording_do_not_count_as_a_busy_box(self):
        self.bash('mark_heavy_live; unmark_heavy_live', heavy=False)
        self.bash('RECORDING=1; mark_heavy_live; unmark_heavy_live')
        self.assertFalse((self.locks / "heavy-last").exists())

    def wait_for_a_whole_check(self, polls, limit=15):
        def count():
            return len(polls.read_text().splitlines()) if polls.exists() else 0
        # The check that runs now may have looked at the tickets already, the one after it has not.
        enough, deadline = count() + 2, time.time() + limit
        while count() < enough and time.time() < deadline:
            time.sleep(0.05)

    def test_in_a_queue_the_lane_that_came_after_the_loop_builds_first(self):
        order, polls = self.locks / "order", self.locks / "polls"
        env = dict(self.env, ORDER=str(order))

        def start(who, setup):
            code = (f'heavy=0 kind=""; {setup}; SLOTS=1; args=(); can_offload=false; MAX_QUEUE_WAIT_SECONDS=20; slot_waited=0 memory_waited=0 OFFLOAD_OFF_NOTE_SECONDS=60 offload_off_why=\n'
                    f'queue; echo {who} >>"$ORDER"')
            proc = subprocess.Popen(["bash", "-euc", prelude.replace("SLOTS=2 ", "") + code, "test"], env=env,
                                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            self.addCleanup(proc.kill)
            deadline = time.time() + 10
            while not list(self.locks.glob(f"ticket.*.{proc.pid}.*")) and time.time() < deadline:
                time.sleep(0.05)
            return proc

        with open(self.locks / "slot-0", "w") as slot:
            fcntl.flock(slot, fcntl.LOCK_EX)
            loop = start("loop", f'LOOP=1 URGENT=""; sleep() {{ echo >>"{polls}"; command sleep "$1"; }}')
            lane = start("lane", f'LOOP="" URGENT=""; {self.LANE}')
            self.wait_for_a_whole_check(polls)
        self.assertEqual((lane.wait(timeout=25), loop.wait(timeout=25)), (0, 0))
        self.assertEqual(order.read_text().split(), ["lane", "loop"])

    def test_the_yield_is_off_with_the_switch(self):
        self.hold_ticket("ticket.5.5.lane-short")
        self.env["FRESENCE_BACKGROUND_YIELD"] = "0"
        self.assertEqual(self.bash(f'{self.POOL}; background_yields || echo builds', heavy=False), "builds")

    def test_a_lane_waiter_that_the_checkout_lock_blocks_does_not_hold_a_pool_run_back(self):
        self.hold_ticket("ticket.5.5.lane-short", f"\n{self.locks}/busy\n")
        with open(self.locks / "busy", "w") as build:
            fcntl.flock(build, fcntl.LOCK_EX)
            self.assertEqual(self.bash(f'{self.POOL}; background_yields || echo builds', heavy=False), "builds")

    def test_a_lane_run_passes_the_waiting_ticket_of_a_pool_run(self):
        self.hold_ticket("ticket.0.1.bg-short")
        own = self.locks / "ticket.5.5.lane-short"
        own.touch()
        self.assertEqual(self.bash(f'{self.LANE}; URGENT=""; ticket="{own}"; first_in_line && echo first', heavy=False), "first")

    def test_a_pool_run_still_waits_behind_the_ticket_of_an_earlier_pool_run(self):
        self.hold_ticket("ticket.0.1.bg-short")
        own = self.locks / "ticket.0.2.bg-short"
        own.touch()
        self.assertEqual(self.bash(f'{self.POOL}; ticket="{own}"; first_in_line || echo behind', heavy=False), "behind")

    def test_a_ticket_is_named_after_the_kind_of_its_run(self):
        names = self.bash('exec 7>&-; URGENT=""; key() { take_ticket 0; basename "$ticket"; }; '
                          f'{self.LANE}; key; {self.POOL}; key; LOOP=1; key', heavy=False).splitlines()
        self.assertEqual([n.split(".", 3)[3] for n in names], ["lane-short", "bg-short", "loop-bg-short"])

    def hold_host(self):
        for slot in (0, 1):
            lock = open(self.locks / f"offload-pc-{slot}", "w")
            self.addCleanup(lock.close)
            fcntl.flock(lock, fcntl.LOCK_EX)

    def test_a_short_lane_run_builds_here_on_a_quiet_box_with_a_local_slot_free(self):
        self.assertEqual(self.queue(False, extra=self.LANE), ["offload=false host=", "host-free"])

    def test_a_short_lane_run_of_a_module_the_tree_never_compiled_goes_to_a_free_host(self):
        root = self.locks / ".claude/worktrees/lane"
        (root / "unsynced/app/build/card/kotlin").mkdir(parents=True)
        extra = f"ROOT={root}; args=(:screens:jvmTest --tests '*AvatarTest*')"
        self.assertEqual(self.queue(False, extra=extra), ["offload=true host=pc", "host-taken"])
        (root / "unsynced/app/build/screens/kotlin").mkdir(parents=True)
        self.assertEqual(self.queue(False, extra=extra), ["offload=false host=", "host-free"])

    def test_a_short_lane_run_goes_to_a_free_host_on_a_busy_box_with_a_local_slot_free(self):
        self.load(1.5)
        self.assertEqual(self.queue(False, extra=self.LANE), ["offload=true host=pc", "host-taken"])
        self.assertEqual(self.slots_free(), "free")

    def test_a_lane_run_in_an_unsynced_wt_checkout_goes_to_a_free_host(self):
        self.load(1.5)
        self.assertEqual(self.queue(False, extra="ROOT=/repo/unsynced/wt/lane-a"), ["offload=true host=pc", "host-taken"])

    def test_a_short_run_tries_the_primary_host_before_a_joined_pc_and_a_heavy_one_after(self):
        code = 'joined_hosts() { echo pc; }; PRIMARY_OFFLOAD_HOST=laptop; candidate_hosts | paste -sd" "'
        self.assertEqual(self.bash(code, heavy=False), "laptop pc")
        self.assertEqual(self.bash(code, heavy=True), "pc laptop")

    def test_a_heavy_lane_run_goes_to_a_free_host_with_room_here(self):
        self.assertEqual(self.queue(True, extra=self.LANE), ["offload=true host=pc", "host-taken"])

    def test_a_lane_run_builds_here_when_no_host_is_free(self):
        self.hold_host()
        out = self.queue(False, extra=self.LANE)
        self.assertEqual(out[0].split()[0], "offload=false")

    def test_a_lane_run_that_cannot_leave_builds_here(self):
        self.assertEqual(self.queue(False, extra=self.LANE + " can_offload=false"), ["offload=false host=", "host-free"])

    def test_a_main_tree_run_stays_local_first(self):
        self.assertEqual(self.queue(False), ["offload=false host=", "host-free"])

    def test_a_landing_queue_or_pool_checkout_stays_local_first(self):
        for root in ("/repo/unsynced/wt/train-1", "/repo/unsynced/wt/train", "/repo/unsynced/wt/verify-pool-2"):
            with self.subTest(root=root):
                self.assertEqual(self.queue(False, extra=f"ROOT={root}"), ["offload=false host=", "host-free"])

    def test_an_urgent_run_of_a_lane_checkout_stays_local_first(self):
        self.assertEqual(self.queue(False, extra=self.LANE + " FRESENCE_GRADLE_URGENT=1; URGENT=1"), ["offload=false host=", "host-free"])

    def test_a_rerun_of_filtered_tests_is_offloadable(self):
        for args in ((":card:jvmTest", "--tests", "*SlotFitTest*", "--rerun"), (":core:test", "--rerun", "--tests", "*RoomTest*")):
            with self.subTest(args=args):
                self.bash('offloadable "$@"', *args)

    def places(self, gb=16):
        return self.bash(f'available_gb() {{ echo {gb}; }}; offloadable() {{ true; }}; offload_hosts() {{ echo pc; }}; '
                         'offload_reachable() { true; }; needs_go() { false; }; on_host() { echo 32; }; args=()\nheavy_places')

    def test_this_box_and_each_free_host_are_places_for_a_test_set(self):
        self.assertEqual(self.places(), "1 1")
        self.assertEqual(self.places(gb=need_gb("testset") + EXTRA_GB), "1 1")
        self.assertEqual(self.places(gb=need_gb("testset") + EXTRA_GB - 1), "0 1")

    def test_a_side_batch_goes_to_the_host_even_with_this_box_free(self):
        self.assertEqual(self.queue(True, kind="snapshot", extra='export FRESENCE_OFFLOAD_ONLY=1'),
                         ["offload=true host=pc", "host-taken"])
        self.assertEqual(self.slots_free(), "free")

    def test_a_side_batch_without_a_host_slot_gives_up_without_building_here(self):
        for slot in (0, 1):
            lock = open(self.locks / f"offload-pc-{slot}", "w")
            self.addCleanup(lock.close)
            fcntl.flock(lock, fcntl.LOCK_EX)
        code = ('available_gb() { echo 16; }; offload_hosts() { echo pc; }; offload_reachable() { true; }; needs_go() { false; }; '
                'needs_ffmpeg() { false; }; '
                'on_host() { echo 32; }; args=(); can_offload=true; URGENT=""; MAX_QUEUE_WAIT_SECONDS=60; OFFLOAD_ONLY_WAIT_SECONDS=1\n'
                'OFFLOAD_OFF_NOTE_SECONDS=60 offload_off_why=""; '
                'slot_waited=0 memory_waited=0; export FRESENCE_OFFLOAD_ONLY=1; queue; echo built')
        done = run_bash('heavy=1 kind=snapshot\n' + code, self.env, check=False)
        self.assertEqual(done.returncode, int(re.search(r"^OFFLOAD_NO_HOST=(\d+)", script, re.M)[1]))
        self.assertNotIn("built", done.stdout)
        self.assertIn("no offload host took the run", done.stderr)
        self.assertEqual(self.slots_free(), "free")
        self.assertEqual(list(self.locks.glob("ticket.*")), [])

    def snapshot_queue(self, loop, *args):
        self.snapshot_env(["pc"])
        code = (f'LOOP="{loop}"; args=("$@"); offload_hosts() {{ echo pc; }}; offload_reachable() {{ true; }}; needs_go() {{ false; }}; '
                'needs_ffmpeg() { false; }; on_host() { echo 32; }; available_gb() { echo 16; }; URGENT=""; MAX_QUEUE_WAIT_SECONDS=2 HEAVY_OFFLOAD_AFTER_SECONDS=0\n'
                'OFFLOAD_OFF_NOTE_SECONDS=60 offload_off_why="" slot_waited=0 memory_waited=0 can_offload=false\n'
                'offloadable "$@" && can_offload=true; echo "kept=$keep_reason"; queue; echo "offload=$offload"')
        return run_bash('heavy=1 kind=snapshot\n' + code, self.env, *args, check=False)

    def test_a_loop_snapshot_run_with_both_slots_busy_takes_the_free_snapshot_host(self):
        self.hold_slots(0, 1)
        for args in ([":desktopApp:recordRoborazziJvm", "-x", ":desktopApp:captureSnapshots", "--tests", "*.StickerSnapshotTest"],
                     [":desktopApp:recordRoborazziJvm", "-x", ":desktopApp:captureSnapshots"],
                     [":desktopApp:verifyRoborazziJvm"]):
            with self.subTest(args=args):
                done = self.snapshot_queue("1", *args)
                self.assertEqual((done.returncode, done.stdout.split()), (0, ["kept=", "offload=true"]), done.stderr)

    def test_a_lane_snapshot_run_with_both_slots_busy_takes_the_free_snapshot_host(self):
        self.hold_slots(0, 1)
        done = self.snapshot_queue("", ":desktopApp:verifyRoborazziJvm", "--tests", "*.StickerSnapshotTest")
        self.assertEqual((done.returncode, done.stdout.split()), (0, ["kept=", "offload=true"]), done.stderr)

    def test_snapshot_places_count_only_listed_hosts(self):
        (self.locks / "snapshot-hosts").write_text("pc\n")
        self.env["ROOT"] = "/repo/unsynced/wt/verify-pool-0"
        stubs = ('joined_hosts() { echo pc; echo laptop; }; offload_reachable() { true; }; on_host() { echo 32; }; '
                 'hostname() { echo box; }\n')
        self.assertEqual(self.bash(stubs + 'args=(:desktopApp:verifyRoborazziJvm); heavy_places').split()[1], "2")
        self.assertEqual(self.bash(stubs + 'args=(); heavy_places').split()[1], "3")

    def test_shards_do_not_queue_on_one_host_slot_beside_a_test_set_here(self):
        self.hold_heavy()
        lock = open(self.locks / "offload-pc-1", "w")
        self.addCleanup(lock.close)
        fcntl.flock(lock, fcntl.LOCK_EX)
        self.assertEqual(self.places(), "0 1")

    def test_a_places_query_from_a_queue_set_is_answered_not_built_on_a_host(self):
        rewrite = script[script.index("\nreuse=true\n"):script.index("\nSLOTS=")]
        dispatch = re.search(r'^args=\("\$@"\)\nif \[\[ "\$\{1:-\}" == --heavy-places \]\]; then\n.*?^fi$', script, re.M | re.S)[0]
        code = rewrite + '\nrun_log="$(mktemp)"; heavy_places() { echo "1 2"; }\n' + dispatch + '\necho "built $*"'
        for parent, loop in (("", ""), ("verify-1", ""), ("", "1")):
            with self.subTest(parent=parent, loop=loop):
                env = {**self.env, "FRESENCE_BUILD_PARENT": parent, "FRESENCE_GRADLE_LOOP": loop}
                done = subprocess.run(["bash", "-euc", code, "test", "--heavy-places"], env=env, text=True, capture_output=True, timeout=30)
                self.assertEqual((done.returncode, done.stdout), (0, "1 2\n"), done.stderr)

    def server_test_refusal(self, go, test_env, tree=TOOLS.parents[1]):
        code = (f'ROOT={tree} OFFLOAD_HOST=pc OFFLOAD_GO_PATH=/go; args=(:core:test); heavy=0; offload_reachable() {{ true; }}; install_go_in_background() {{ :; }}\n'
                f'on_host() {{ case "$1" in *test-servers*) {test_env} ;; *) {go} ;; esac; }}; needs_cargo() {{ false; }}; needs_ffmpeg() {{ false; }}\n'
                'host_refusal 0')
        return self.bash(code)

    def age_test_env_mark(self, seconds):
        [mark] = self.locks.glob("offload-testenv-pc-*")
        os.utime(mark, (time.time() - seconds,) * 2)

    def test_server_tests_go_only_to_a_host_with_go_and_a_test_env_and_say_which_is_missing(self):
        for go, test_env, expected in (("true", "echo docker", ""), ("false", "echo docker", "no_go"), ("true", "false", "no_test_env")):
            with self.subTest(go=go, test_env=test_env):
                for mark in (*self.locks.glob("offload-go-pc"), *self.locks.glob("offload-testenv-pc-*")):
                    mark.unlink()
                self.assertEqual(self.server_test_refusal(go, test_env), expected)

    def test_a_host_that_got_its_test_env_is_not_skipped_for_the_rest_of_the_day(self):
        self.assertEqual(self.server_test_refusal("true", "false"), "no_test_env")
        self.age_test_env_mark(300)
        self.assertEqual(self.server_test_refusal("true", "echo servers"), "no_test_env")
        self.age_test_env_mark(660)
        self.assertEqual(self.server_test_refusal("true", "echo servers"), "")
        self.age_test_env_mark(3600)
        self.assertEqual(self.server_test_refusal("true", "false"), "")

    def test_a_branch_without_test_env_sql_does_not_send_server_tests_to_running_servers(self):
        old = self.locks / "old-tree"
        (old / "server/testenv").mkdir(parents=True)
        (old / "server/testenv/test-env").write_text("# Usage: server/testenv/test-env [drop <id>]\n")
        for backend, expected in (("echo servers", "no_test_env"), ("echo docker", "")):
            with self.subTest(backend=backend):
                for mark in self.locks.glob("offload-testenv-pc-*"):
                    mark.unlink()
                self.assertEqual(self.server_test_refusal("true", backend, tree=old), expected)

    def test_a_host_running_its_own_postgres_and_garage_is_ready_without_docker(self):
        servers = self.locks / "test-servers"
        servers.write_text("PG_PORT=1\nGARAGE_ADMIN_PORT=2\n")
        probe = self.bash("test_env_ready_command").replace("/etc/fresence-offload/test-servers", str(servers))
        stubs = "docker() { false; }; pg_isready() { true; }; curl() { true; }\n"
        for stub, expected in (("", "servers\nready"), ("curl() { false; }", "not"), (f"rm {servers}", "not")):
            with self.subTest(stub=stub):
                code = f"{stubs}{stub}\nif {{ {probe}; }}; then echo ready; else echo not; fi"
                self.assertEqual(self.bash(code), expected)

    def running_servers(self):
        tools = self.locks / "bin"
        tools.mkdir()
        calls = self.locks / "calls"
        for name in ("docker", "psql", "pg_isready", "curl", "go"):
            (tools / name).write_text(f'#!/bin/sh\necho {name} "$@" >>{calls}\n')
            (tools / name).chmod(0o755)
        root = self.locks / "tree"
        (root / "server/testenv").mkdir(parents=True)
        (root / "unsynced/dev").mkdir(parents=True)
        test_env = root / "server/testenv/test-env"
        shutil.copy(TOOLS.parents[1] / "server/testenv/test-env", test_env)
        shutil.copy(tools / "go", root / "unsynced/dev/test-s3")
        (root / "servers").write_text("PG_PORT=1111\nGARAGE_S3_PORT=2222\nGARAGE_ADMIN_PORT=3333\n")
        env = {**os.environ, "PATH": f"{tools}:{os.environ['PATH']}", "XDG_RUNTIME_DIR": str(self.locks),
               "FRESENCE_TEST_SERVERS": str(root / "servers")}

        def run(*args):
            done = subprocess.run([test_env, *args], env=env, text=True, capture_output=True, timeout=30)
            self.assertEqual(done.returncode, 0, done.stderr)
            return done

        return run, calls

    def test_test_env_starts_no_container_when_the_servers_already_run(self):
        run, calls = self.running_servers()
        done = run()
        settings = dict(line.split("=", 1) for line in done.stdout.splitlines())
        self.assertRegex(settings["FRESENCE_DSN"], r"^postgres://postgres:test@127\.0\.0\.1:1111/kt_[0-9a-f]+\?")
        self.assertEqual(settings["FRESENCE_S3_ENDPOINT"], "http://127.0.0.1:2222")
        ran = calls.read_text()
        self.assertNotIn("docker", ran)
        self.assertIn("CREATE DATABASE kt_", ran)
        self.assertIn("127.0.0.1:3333/health", ran)

    def test_scenario_sql_reaches_running_servers_without_docker(self):
        run, calls = self.running_servers()
        run("sql", "0a1b", "SELECT 1")
        self.assertEqual(calls.read_text(), "psql -d kt_0a1b -v ON_ERROR_STOP=1 -Atqc SELECT 1 -h 127.0.0.1 -p 1111 -U postgres\n")
        for source in TOOLS.parents[1].joinpath("client/engine/core/src").rglob("*.kt"):
            self.assertNotIn('"docker"', source.read_text(), source)

    def test_shared_network_servers_use_the_images_keys_and_flags_of_test_env(self):
        setup = TOOLS.joinpath("offload.d/host-setup.sh").read_text()
        test_env = TOOLS.parents[1].joinpath("server/testenv/test-env").read_text()
        for name in ("PG_IMAGE", "GARAGE_IMAGE", "GARAGE_ACCESS_KEY", "GARAGE_SECRET_KEY"):
            with self.subTest(name=name):
                self.assertIn(re.search(rf"^{name}=(.*)$", test_env, re.M)[1], setup)
        for flag in re.findall(r"-c \w+=\w+", test_env):
            self.assertIn(flag, setup)
        path = re.search(r"\$\{FRESENCE_TEST_SERVERS:-([^}]+)\}", test_env)[1]
        self.assertIn(f"test_servers={path}\n", setup)
        self.assertIn(f"f={path};", script)

    def test_core_tests_go_only_to_a_host_with_cargo_and_a_linker(self):
        for cargo, expected in (("echo cargo 1.99.1", "takes"), ("false", "refused")):
            with self.subTest(cargo=cargo):
                for mark in self.locks.glob("offload-rust-pc-*"):
                    mark.unlink()
                code = (f'OFFLOAD_HOST=pc OFFLOAD_RUST_PATH=/cargo; install_rust_in_background() {{ :; }}; on_host() {{ case "$1" in *cargo*) {cargo} ;; esac; }}\n'
                        'if host_has_rust; then echo takes; else echo refused; fi')
                self.assertEqual(self.bash(code), expected)

    def test_a_batch_compiling_desktop_tests_needs_cargo_because_the_jar_packs_the_mls_libs(self):
        batch = [":model:jvmTest", ":core:compileKotlin", ":desktopApp:compileKotlin", ":desktopApp:compileTestKotlin", ":desktopApp:compileSnapshotKotlin"]
        self.assertEqual(self.bash('if needs_cargo "$@"; then echo yes; else echo no; fi', *batch), "yes")

    def test_only_cargo_dependent_tasks_need_cargo(self):
        for args, expected in (([":core:test"], "yes"), ([":desktopRender:compileKotlin"], "yes"), ([":desktopApp:test"], "yes"), ([":desktopApp:verifyRoborazziJvm"], "yes"),
                               ([":desktopApp:compileKotlin"], "no"), ([":core:compileKotlin", ":androidApp:compileGithubDebugKotlin"], "no")):
            with self.subTest(args=args):
                self.assertEqual(self.bash('if needs_cargo "$@"; then echo yes; else echo no; fi', *args), expected)

    def pool_run_takes_host_slot(self, root, *args):
        self.env["ROOT"] = root
        code = ('OFFLOAD_HOST=pc OFFLOAD_GO_PATH=/go OFFLOAD_RUST_PATH=/cargo; heavy=1; waited=0; args=("$@")\n'
                'offload_first() { true; }; offload_hosts() { echo pc; }; offload_reachable() { true; }\n'
                'on_host() { case "$1" in *docker*) false ;; *"go version"*) echo go1 ;; *) echo 32 ;; esac; }\n'
                'if acquire_offload_slot; then echo took; else echo refused; fi')
        return self.bash(code, *args)

    def test_a_pool_snapshot_run_offloads_to_a_host_without_docker(self):
        pool = "/repo/unsynced/wt/verify-pool-0"
        for args in ([":desktopApp:verifyRoborazziJvm"], [":desktopApp:recordRoborazziJvm", "--tests", "*Sticker*"],
                     [":desktopApp:compileKotlin", ":desktopApp:verifyRoborazziJvm", "--continue"]):
            with self.subTest(args=args):
                self.assertEqual(self.pool_run_takes_host_slot(pool, *args), "took")

    def test_a_pool_core_test_run_still_needs_docker(self):
        pool = "/repo/unsynced/wt/verify-pool-0"
        for args in ([":core:test"], [":desktopApp:test"], [":desktopApp:verifyRoborazziJvm", ":core:test"],
                     [":desktopApp:verifyRoborazziJvm", ":desktopApp:test"], ["--continue", ":screens:jvmTest", ":core:test", "--tests", "*X*"]):
            with self.subTest(args=args):
                self.assertEqual(self.pool_run_takes_host_slot(pool, *args), "refused")

    def test_a_pool_batch_without_server_tests_offloads_to_a_host_without_docker(self):
        pool = "/repo/unsynced/wt/verify-pool-0"
        for args in ([":screens:jvmTest"], [":desktopApp:compileKotlin"],
                     ["--continue", "-PslowTests=skip", ":design:jvmTest", ":card:jvmTest", ":screens:jvmTest", ":androidApp:compileDebugKotlin"],
                     [":core:testClasses"]):
            with self.subTest(args=args):
                self.assertEqual(self.pool_run_takes_host_slot(pool, *args), "took")

    def test_a_core_test_run_outside_a_pool_still_needs_docker(self):
        self.assertEqual(self.pool_run_takes_host_slot("/repo", ":core:test"), "refused")
        self.assertEqual(self.pool_run_takes_host_slot("/repo", ":screens:jvmTest"), "took")

    def test_a_joined_pc_with_memory_for_two_takes_a_second_heavy_run(self):
        self.assertEqual(self.take_host_slot("joinedpc", 17), "joinedpc took a slot")

    def test_a_second_test_set_is_not_sent_to_a_host_that_builds_one_test_set_at_a_time(self):
        self.assertEqual(self.take_host_slot("joinedpc", 32, kind="testset"), "refused")

    def test_a_joined_pc_short_of_memory_keeps_one_heavy_run(self):
        self.assertEqual(self.take_host_slot("joinedpc", 15), "refused")

    def test_the_primary_laptop_keeps_one_heavy_run(self):
        self.assertEqual(self.take_host_slot("other-host", 31), "refused")

    def test_heavy_is_refused_under_the_memory_floor(self):
        self.assertEqual(self.bash('available_gb() { echo 3; }; acquire_with_memory || echo refused; ! heavy_here && echo lock free'),
                         "refused\nlock free")

    def test_every_kind_needs_room_for_its_measured_peak_and_a_short_run_only_the_floor(self):
        cases = [(need_gb(kind) - 1, kind, "refused\nlock free") for kind in PEAK_GB] + [(need_gb(kind), kind, "got") for kind in PEAK_GB]
        cases += [(5, "", "got"), (3, "", "refused\nlock free")]
        for gb, kind, outcome in cases:
            with self.subTest(gb=gb, kind=kind):
                self.clear_ramp()
                self.assertEqual(
                    self.bash(f'available_gb() {{ echo {gb}; }}; acquire_with_memory && echo got || {{ echo refused; ! heavy_here && echo lock free; }}',
                              heavy=bool(kind), kind=kind),
                    outcome)

    def test_a_heavy_run_waits_for_memory_under_its_peak_only(self):
        gb = need_gb("testset") - 1
        self.assertEqual(self.bash(f'available_gb() {{ echo {gb}; }}; waiting_for_memory && echo waits'), "waits")
        self.assertEqual(self.bash(f'available_gb() {{ echo {gb}; }}; waiting_for_memory && echo waits || true', heavy=False), "")

    def test_a_filtered_roborazzi_run_is_a_snapshot_run(self):
        for task in (":desktopApp:verifyRoborazziJvm", ":desktopApp:recordRoborazziJvm"):
            with self.subTest(task=task):
                self.assertEqual(self.bash('heavy_kind "$@"', task, "--tests", "*Sticker*"), "snapshot")

    def test_a_filtered_run_outside_verify_may_take_the_third_slot(self):
        code = 'filtered_outside_verify "$@" && echo third || echo two'
        for args, parent, expected in (
                ([":desktopApp:recordRoborazziJvm", "--tests", "*Sticker*"], "", "third"),
                ([":screens:jvmTest", "--tests=*Clip*"], "", "third"),
                ([":screens:jvmTest", "--tests", "*Clip*"], "verify-1", "two"),
                ([":desktopApp:recordRoborazziJvm"], "", "two")):
            with self.subTest(args=args, parent=parent):
                self.env["FRESENCE_BUILD_PARENT"] = parent
                self.assertEqual(self.bash(code, *args), expected)

    def test_the_third_slot_is_taken_only_when_both_others_are_held(self):
        held = [open(self.locks / f"slot-{n}", "w") for n in (0, 1)]
        for handle in held:
            self.addCleanup(handle.close)
            fcntl.flock(handle, fcntl.LOCK_EX)
        self.assertEqual(self.bash('acquire && echo got || echo none'), "none")
        self.assertEqual(self.bash('SLOTS=3; acquire && echo got || echo none'), "got")

    def test_a_scoped_run_takes_the_slot_loop_builds_leave_while_they_wait(self):
        loop = 'LOOP=1 URGENT=""; SLOTS=$(own_slots "$@"); '
        held = open(self.locks / "slot-0", "w")
        self.addCleanup(held.close)
        fcntl.flock(held, fcntl.LOCK_EX)
        self.assertEqual(self.bash(loop + 'acquire && echo got || echo waits', ":screens:jvmTest"), "waits")
        self.hold_ticket("ticket.1.1.loop-heavy", "testset")
        self.hold_ticket("ticket.1.2.loop-short")
        own = self.locks / "ticket.2.3.short"
        own.touch()
        scoped = f'LOOP="" URGENT=""; FRESENCE_BUILD_PARENT=verify-1; SLOTS=$(own_slots "$@"); ticket="{own}"; '
        self.assertEqual(self.bash(scoped + 'first_in_line && acquire && echo got', ":screens:jvmTest", "--tests", "*Room*", heavy=False), "got")

    def test_a_loop_waiter_still_waits_behind_another_loop_waiter(self):
        self.hold_ticket("ticket.1.1.loop-short")
        own = self.locks / "ticket.2.2.loop-short"
        own.touch()
        self.assertEqual(self.bash(f'LOOP=1; ticket="{own}"; first_in_line || echo behind', heavy=False), "behind")

    def test_a_filtered_loop_build_never_takes_the_third_slot(self):
        self.assertEqual(self.bash('LOOP=1 URGENT=1; SLOTS=$(own_slots "$@"); echo "$SLOTS"', ":screens:jvmTest", "--tests", "*Room*"), "1")

    def start_recording(self):
        env = dict(self.env, RECORDING="1")
        recording = subprocess.Popen(
            ["bash", "-euc", prelude + 'heavy=1 kind=testset\navailable_gb() { echo 64; }\n'
             'acquire_with_memory && echo recording || echo refused; read -r _'],
            env=env, text=True, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        self.addCleanup(recording.wait, 30)
        self.addCleanup(recording.stdin.close)
        return recording.stdout.readline().strip()

    def test_a_set_does_not_wait_for_the_heavy_testset_lock_held_by_a_recording(self):
        self.assertEqual(self.start_recording(), "recording")
        self.assertEqual(self.bash('available_gb() { echo 64; }; acquire_with_memory && echo got || echo refused'), "got")

    def test_a_recording_does_not_start_beside_a_running_test_set(self):
        self.hold_heavy()
        self.assertEqual(self.start_recording(), "refused")

    def test_a_second_recording_waits_for_the_first(self):
        self.assertEqual(self.start_recording(), "recording")
        self.assertEqual(self.start_recording(), "refused")

    def test_a_recording_yields_to_a_set_that_builds_or_a_run_that_waits(self):
        preempted = 'record_preempted && echo yields || echo keeps'
        self.assertEqual(self.bash(preempted), "keeps")
        self.hold_ticket("ticket.1.1.record-heavy", "testset")
        self.assertEqual(self.bash(preempted), "keeps")
        self.hold_ticket("ticket.2.2.short")
        self.assertEqual(self.bash(preempted), "keeps")
        old = time.time() - 10
        os.utime(self.locks / "ticket.2.2.short", (old, old))
        self.assertEqual(self.bash(preempted), "yields")
        (self.locks / "ticket.2.2.short").unlink()
        self.hold_heavy()
        self.assertEqual(self.bash(preempted), "yields")

    def test_a_recording_past_the_cap_starts_on_a_busy_box_before_the_runs_that_wait(self):
        self.bash('mark_heavy_live; unmark_heavy_live')
        self.hold_ticket("ticket.1.1.lane-short")
        own = self.overdue_ticket("ticket.2.2.record-heavy")
        waiting = f'RECORDING=1; ticket="{own}"; recording_waits_for_quiet && echo waits || echo starts'
        self.assertEqual(self.bash(waiting), "starts")
        (self.locks / "ticket.1.1.lane-short").unlink()
        self.hold_ticket("ticket.3.3.heavy", "testset")
        self.assertEqual(self.bash(f'RECORDING=1; ticket="{own}"; first_in_line && echo first'), "first")

    def test_a_set_waits_behind_a_recording_past_the_cap(self):
        self.overdue_ticket("ticket.1.1.record-heavy")
        own = self.locks / "ticket.2.2.heavy"
        own.write_text("testset")
        self.assertEqual(self.bash(f'ticket="{own}"; first_in_line || echo behind'), "behind")

    def test_a_recording_that_started_past_the_cap_runs_to_its_end(self):
        old = time.time() - 10
        self.hold_ticket("ticket.2.2.short")
        os.utime(self.locks / "ticket.2.2.short", (old, old))
        self.hold_heavy()
        self.assertEqual(self.bash('record_window=true; record_preempted && echo yields || echo keeps'), "keeps")

    def test_a_recording_that_yielded_keeps_the_age_of_its_first_ticket(self):
        code = ('RECORDING=1 URGENT=""; exec 7>&-; record_since=$(($(date +%s) - BACKGROUND_YIELD_SECONDS)); take_ticket 1\n'
                'ticket_overdue "$ticket" && echo overdue')
        self.assertEqual(self.bash(code), "overdue")

    def test_a_recording_yields_to_a_run_that_waits_in_the_lock_directory_of_another_runtime_dir(self):
        peer = self.locks / "peer"
        peer.mkdir()
        waiter = open(peer / "ticket.2.2.short", "w")
        self.addCleanup(waiter.close)
        fcntl.flock(waiter, fcntl.LOCK_EX)
        old = time.time() - 10
        os.utime(peer / "ticket.2.2.short", (old, old))
        preempted = f'PEER_LOCKS=("{peer}"); record_preempted && echo yields || echo keeps'
        self.assertEqual(self.bash('record_preempted && echo yields || echo keeps'), "keeps")
        self.assertEqual(self.bash(preempted), "yields")

    def test_the_peer_lock_directories_are_the_login_runtime_dir_and_tmp(self):
        peers = re.search(r"^PEER_LOCKS=\((.*)\)$", script, re.M)[1]
        self.assertIn('"/run/user/$UID/fresence-gradle"', peers)
        self.assertIn('"/tmp/fresence-gradle"', peers)

    def test_a_set_passes_a_waiting_recording_and_a_recording_waits_behind_a_later_set(self):
        self.hold_ticket("ticket.1.1.record-heavy", "testset")
        own = self.locks / "ticket.2.2.heavy"
        own.write_text("testset")
        self.assertEqual(self.bash(f'ticket="{own}"; first_in_line && echo first'), "first")
        own.unlink()
        self.hold_ticket("ticket.3.3.heavy", "testset")
        self.assertEqual(self.bash(f'RECORDING=1; ticket="{self.locks}/ticket.1.1.record-heavy"; first_in_line || echo behind'), "behind")

    def test_a_recording_is_no_lane_run_and_takes_a_slot_fewer(self):
        self.assertEqual(self.bash('RECORDING=1 LOOP="" URGENT=""; lane_run || echo not-lane; own_slots :screens:jvmTest'), "not-lane\n1")

    def test_a_filtered_render_stays_short(self):
        self.assertEqual(self.bash('heavy_kind "$@"', ":desktopRender:renderExplore", "--tests", "*Sticker*"), "")

    def test_a_run_is_named_by_its_largest_task_and_a_short_run_has_no_kind(self):
        for expected, args in (
                ("testset", [":screens:jvmTest"]), ("testset", [":core:test"]), ("testset", [":androidApp:testDebugUnitTest"]),
                ("testset", [":screens:jvmTest", ":androidApp:assembleDebug", ":screens:lintAndroidMain"]),
                ("testset", [":screens:lintAndroidMain", ":desktopApp:test"]),
                ("snapshot", [":desktopApp:verifyRoborazziJvm"]), ("snapshot", [":desktopApp:recordRoborazziJvm"]),
                ("snapshot", [":desktopRender:renderExplore"]), ("snapshot", [":desktopRender:render"]),
                ("snapshot", [":desktopRender:renderExplore", ":screens:lintAndroidMain"]),
                ("assemble", [":androidApp:assembleDebug"]), ("assemble", [":androidApp:assembleDev"]),
                ("assemble", [":androidApp:assembleDev", "-PfastDev=false"]),
                ("assemble", [":androidApp:assembleDev", ":androidApp:assembleDebug", "-PfastDev=true"]),
                ("assemble", [":androidApp:assembleDebug", ":screens:lintAndroidMain"]),
                ("lint", [":screens:lintAndroidMain"]), ("lint", [":androidApp:lintVitalRelease"]), ("lint", [":webDemo:compileKotlinWasmJs"]),
                ("lint", [":card:lintAndroidMain", "--tests", "*Card*"]),
                ("", [":screens:jvmTest", "--tests", "*Room*"]), ("snapshot", [":desktopApp:recordRoborazziJvm", "--tests", "*Sticker*"]),
                ("snapshot", [":desktopApp:verifyRoborazziJvm", "--tests", "*Sticker*"]),
                ("snapshot", [":screens:jvmTest", "--tests", "*Room*", ":desktopApp:verifyRoborazziJvm"]),
                ("", [":desktopRender:renderExplore", "--tests", "*Sticker*"]), ("", [":androidApp:assembleDev", "-PfastDev=true"]),
                ("", [":desktopApp:compileKotlin"]), ("", [":core:test", "--tests", "*Rooms*"]),
                ("", ["ktlintCheck"]), ("", [":screens:ktlintCheck", ":desktopRender:ktlintMainSourceSetFormat"]),
                ("", [":architecture:test"]), ("testset", [":architecture:test", ":core:test"]), ("lint", [":architecture:test", ":screens:lintAndroidMain"])):
            with self.subTest(args=args):
                self.assertEqual(self.bash('heavy_kind "$@"', *args), expected)

    def start_together(self, kind, count=8):
        code = prelude + f'heavy=1 kind={kind}; if acquire_with_memory; then echo got; else echo refused; fi; read -r'
        runs = [subprocess.Popen(["bash", "-euc", code], env=self.env, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
                for _ in range(count)]
        for run in runs:
            self.addCleanup(run.wait)
            self.addCleanup(run.stdout.close)
            self.addCleanup(run.stdin.close)
        return [run.stdout.readline().strip() for run in runs]

    def test_simultaneous_test_set_starts_never_both_build_here(self):
        answers = self.start_together("testset")
        self.assertEqual(answers.count("got"), 1)
        self.assertEqual(answers.count("refused"), 7)

    def test_simultaneous_heavy_starts_of_any_kind_are_admitted_one_at_a_time(self):
        answers = self.start_together("lint")
        self.assertEqual(answers.count("got"), 1)

    def hold_ticket(self, name, kind=""):
        lock = open(self.locks / name, "w")
        self.addCleanup(lock.close)
        fcntl.flock(lock, fcntl.LOCK_EX)
        lock.write(kind)
        lock.flush()

    def test_short_run_skips_a_heavy_ticket_while_a_heavy_build_runs(self):
        self.hold_ticket("ticket.1.1.heavy")
        own = self.locks / "ticket.2.2.short"
        own.touch()
        self.hold_heavy()
        self.assertEqual(self.bash(f'ticket="{own}"; first_in_line && echo first', heavy=False), "first")

    def test_heavy_ticket_ahead_still_holds_a_short_run_when_nothing_heavy_builds(self):
        self.hold_ticket("ticket.1.1.heavy")
        own = self.locks / "ticket.2.2.short"
        own.touch()
        self.assertEqual(self.bash(f'ticket="{own}"; first_in_line || echo behind', heavy=False), "behind")

    def test_heavy_ticket_ahead_holds_a_heavy_run_while_a_heavy_build_runs(self):
        self.hold_ticket("ticket.1.1.heavy", "lint")
        self.hold_heavy()
        own = self.locks / "ticket.2.2.heavy"
        own.touch()
        self.assertEqual(self.bash(f'ticket="{own}"; first_in_line || echo behind', kind="assemble"), "behind")

    def test_a_test_set_waiting_for_the_running_one_does_not_hold_up_a_lint(self):
        self.hold_ticket("ticket.1.1.heavy", "testset")
        self.hold_heavy()
        own = self.locks / "ticket.2.2.heavy"
        own.touch()
        self.assertEqual(self.bash(f'ticket="{own}"; first_in_line && echo first', kind="lint"), "first")

    def test_a_test_set_ticket_ahead_holds_a_lint_while_no_test_set_builds(self):
        self.hold_ticket("ticket.1.1.heavy", "testset")
        own = self.locks / "ticket.2.2.heavy"
        own.touch()
        self.assertEqual(self.bash(f'ticket="{own}"; first_in_line || echo behind', kind="lint"), "behind")

    def test_a_test_set_waiting_for_the_running_one_leaves_the_next_waiter_its_turn(self):
        self.hold_ticket("ticket.1.1.heavy", "testset")
        self.hold_heavy()
        own = self.locks / "ticket.2.2.heavy"
        own.touch()
        self.assertEqual(self.bash(f'ticket="{own}"; first_in_line && echo first'), "first")
        self.assertEqual(self.bash('acquire_with_memory || echo refused'), "refused")

    def test_only_a_record_run_with_a_tests_filter_skips_the_heavy_yield(self):
        record, verify = ":desktopApp:recordRoborazzi" + "Jvm", ":desktopApp:verifyRoborazziJvm"
        cases = [([record, "--tests", "*Sticker*"], "yes"), ([record], "no"), ([verify, "--tests", "*Sticker*"], "no"),
                 ([":desktopApp:test", "--tests", "*Sticker*"], "no"), ([":screens:jvmTest", record], "no"),
                 ([record, "--tests=*Sticker*"], "no")]
        for args, expected in cases:
            with self.subTest(args=args):
                self.assertEqual(self.bash('filtered_record_run "$@" && echo yes || echo no', *args), expected)

    def test_a_filtered_record_ticket_is_ordered_by_arrival_and_a_heavy_one_yields(self):
        code = 'URGENT=""; yield_seconds=$1; take_ticket 1; key=${ticket#*ticket.}; echo $((${key%%.*} - $(date +%s)))'
        for yielded, low, high in ((0, -2, 1), (120, 118, 121)):
            with self.subTest(yield_seconds=yielded):
                waited = int(self.bash(code, str(yielded), kind="snapshot"))
                self.assertTrue(low <= waited <= high, waited)
                for leftover in self.locks.glob("ticket.*"):
                    leftover.unlink()

    def test_a_heavy_ticket_keeps_the_kind_of_its_run(self):
        code = ('URGENT=""; BUILD_LOCK="$LOCKS/build"; take_ticket 1; cat "$ticket"; '
                'mv "$ticket" "$LOCKS/ticket.9.9.short"; kind=""; take_ticket 0; cat "$ticket"')
        self.assertEqual(self.bash(code, kind="snapshot"), f"snapshot\n{self.locks}/build\n\n{self.locks}/build")

    def test_only_render_video_property_offloads(self):
        for value in ("true", "false"):
            self.bash('offloadable "$@"', ":desktopRender:renderExplore", "--tests", "*CardToggleMockups*", f"-PrenderVideo={value}")
        for prop in ("-PrenderVideo=bad", "-Papprove", "-Dlocal.file=/tmp/x", "--project-prop=approve"):
            with self.subTest(prop=prop):
                self.bash('! offloadable "$@"', ":desktopRender:renderExplore", prop)
        self.bash('! offloadable "$@"', ":desktopApp:verifyRoborazziJvm", "-PrenderVideo=false")

    def test_shard_and_slow_test_properties_offload(self):
        for prop in ("-PtestShard=2/3", "-PslowTests=skip", "-PslowTestsKeep=RoomTest,NoticeTest", "-PnightlyTests=skip",
                     "-PskipTests=RoomSwipeTest,UiViewModelTest", "-Dfresence.skipTests=RoomSwipeTest"):
            with self.subTest(prop=prop):
                self.bash('offloadable "$@"', ":screens:jvmTest", prop)
        self.bash('! offloadable "$@"', ":screens:jvmTest", "-PtestShard=2/3", "-Papprove")

    def test_a_part_of_ui_jvm_test_offloads_like_the_whole_task(self):
        for task in (":screens:jvmTestCard", ":screens:jvmTestRest", ":screens:jvmTestParts"):
            with self.subTest(task=task):
                self.bash('offloadable "$@"', task, "-PslowTests=skip")

    def test_a_recording_that_resumes_a_cut_one_stays_here_and_a_first_recording_offloads(self):
        impact = self.locks / "impact"
        impact.mkdir()
        self.bash('offloadable "$@"', ":screens:jvmTest", f"-PimpactLog={impact}")
        (impact / "done.tsv").write_text("a.FooTest\t1\t0\n")
        self.bash('! offloadable "$@"; echo "$keep_reason"', ":screens:jvmTest", f"-PimpactLog={impact}")

    def test_a_lane_run_of_a_module_with_a_hyphen_or_no_retry_offloads(self):
        for args in ((":design:jvmTest",), (":architecture:test",), (":design:ktlintCheck",), (":core:test", "-PnoRetry", "--rerun")):
            with self.subTest(args=args):
                self.bash('offloadable "$@"', *args)
        for args in ((":model:jvmJar",), (":desktopApp:createDistributable",)):
            with self.subTest(args=args):
                self.bash('! offloadable "$@"', *args)

    def test_a_lane_worktree_runs_the_gradle_script_of_the_main_checkout(self):
        main = Path(self.tmp.name) / "main"
        lane = main / ".claude/worktrees/lane"
        main.mkdir()
        subprocess.run(["git", "init", "-q", str(main)], check=True)
        subprocess.run(["git", "-C", str(main), "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "i"], check=True)
        subprocess.run(["git", "-C", str(main), "worktree", "add", "-q", "--detach", str(lane)], check=True)
        head = script[:script.index("\nhere=")]
        install_gradle(lane, head + '\necho "lane copy"\n')
        install_gradle(main, head + '\necho "ran tree=$ROOT harness=$HARNESS"\n')
        done = subprocess.run([str(lane / "tools/build/gradle")], cwd=lane, capture_output=True, text=True, check=True)
        self.assertEqual(done.stdout.strip(), f"ran tree={lane.resolve()} harness={main.resolve()}")
        install_gradle(lane, (main / "tools/build/gradle").read_text())
        done = subprocess.run([str(lane / "tools/build/gradle")], cwd=lane, capture_output=True, text=True, check=True)
        self.assertEqual(done.stdout.strip(), f"ran tree={lane.resolve()} harness={lane.resolve()}")
        install_gradle(lane, head + '\necho "lane copy"\n')
        export = Path(self.tmp.name) / "export"
        export.mkdir()
        env = {**os.environ, "FRESENCE_GRADLE_TREE": str(export), "FRESENCE_GRADLE_HARNESS": str(lane)}
        done = subprocess.run([str(lane / "tools/build/gradle")], cwd=export, env=env, capture_output=True, text=True, check=True)
        self.assertEqual(done.stdout.strip(), f"ran tree={export} harness={main.resolve()}")

    def test_a_fix_of_the_script_reaches_a_session_worktree_and_not_the_landing_checkouts(self):
        main = Path(self.tmp.name) / "main"
        main.mkdir()
        subprocess.run(["git", "init", "-q", str(main)], check=True)
        subprocess.run(["git", "-C", str(main), "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "i"], check=True)
        head = script[:script.index("\nhere=")]
        install_gradle(main, head + '\necho main\n')
        for name, ran in (("lane", "main"), ("train", "own"), ("verify-pool-0", "own")):
            with self.subTest(name=name):
                tree = main / "unsynced/wt" / name
                subprocess.run(["git", "-C", str(main), "worktree", "add", "-q", "--detach", str(tree)], check=True)
                install_gradle(tree, head + '\necho own\n')
                done = subprocess.run([str(tree / "tools/build/gradle")], cwd=tree, capture_output=True, text=True, check=True)
                self.assertEqual(done.stdout.strip(), ran)

    def test_every_property_dev_verify_adds_offloads(self):
        record_impact_only = {"impactLog"}
        props = set()
        for source in ("tools/test/verify", "tools/test/verify_scope.py"):
            props |= set(re.findall(r"-P([A-Za-z]+)=", (Path(__file__).resolve().parents[2] / source).read_text()))
        self.assertIn("nightlyTests", props)
        for prop in sorted(props - record_impact_only):
            with self.subTest(prop=prop):
                self.bash('offloadable "$@"', ":screens:jvmTest", f"-P{prop}=x")

    def test_a_run_kept_here_names_why(self):
        cases = [((":screens:jvmTest", "-Papprove"), "property arg=-Papprove"),
                 ((":androidApp:assembleDev",), "task arg=:androidApp:assembleDev"),
                 ((":desktopApp:verifyRoborazziJvm",), "snapshot_no_host"),
                 ((":screens:jvmTest",), "")]
        for args, reason in cases:
            with self.subTest(args=args):
                self.assertEqual(self.bash('offloadable "$@" || true; echo "[$keep_reason]"', *args), f"[{reason}]")
        self.env.update(PRIMARY_OFFLOAD_HOST="")
        self.assertEqual(self.bash('offloadable "$@" || true; echo "[$keep_reason]"', ":screens:jvmTest", "-Papprove"), "[]")

    def snapshot_env(self, hosts, root="/repo/unsynced/wt/verify-pool-0"):
        marks = self.locks / "snapshot-hosts"
        marks.write_text("".join(f"{host}\n" for host in hosts))
        self.env.update(SNAPSHOT_HOSTS=str(marks), SNAPSHOT_PROBE="", ROOT=root)

    def test_snapshot_runs_stay_here_until_a_host_passed_the_probe(self):
        self.snapshot_env([])
        self.bash('! offloadable "$@"', ":desktopApp:verifyRoborazziJvm")
        self.bash('offloadable "$@"', ":screens:jvmTest", "--tests", "*Roborazzi*")
        self.snapshot_env(["joinedpc"])
        self.bash('offloadable "$@"', ":desktopApp:verifyRoborazziJvm")

    def test_a_snapshot_run_of_any_tree_may_go_to_a_probed_host_and_a_golden_recording_only_without_a_local_property(self):
        self.snapshot_env(["joinedpc"], root="/repo")
        self.bash('offloadable "$@"', ":desktopApp:verifyRoborazziJvm")
        self.bash('offloadable "$@"', ":desktopApp:verifyRoborazziJvm", "--tests", "*Sticker*")
        self.bash('offloadable "$@"', ":desktopApp:recordRoborazziJvm")
        self.bash('offloadable "$@"', ":desktopApp:recordRoborazziJvm", "-x", ":desktopApp:captureSnapshots")
        self.bash('offloadable "$@"', ":desktopApp:recordRoborazziJvm", "--tests", "*Sticker*")
        self.bash('! offloadable "$@"', ":desktopApp:recordRoborazziJvm", "-Papprove")
        self.bash('! offloadable "$@"', ":androidApp:assembleDev")
        self.snapshot_env([], root="/repo")
        self.bash('! offloadable "$@"', ":desktopApp:verifyRoborazziJvm")
        self.bash('! offloadable "$@"', ":desktopApp:recordRoborazziJvm")

    def test_a_golden_recording_goes_to_the_first_listed_snapshot_host_alone(self):
        self.snapshot_env(["other-pc", "joinedpc"])
        joined = 'joined_hosts() { printf "joinedpc\\nother-pc\\n"; }\n'
        for args in ('(":desktopApp:recordRoborazziJvm")', '(":desktopApp:recordRoborazziJvm" "--tests" "*Sticker*")'):
            self.assertEqual(self.bash(joined + f"args={args}; offload_hosts"), "other-pc")
        self.assertEqual(self.bash(joined + 'args=(":desktopApp:verifyRoborazziJvm"); offload_hosts'), "joinedpc\nother-pc")
        self.snapshot_env(["gone-host"])
        self.assertEqual(self.bash(joined + 'args=(":desktopApp:recordRoborazziJvm"); offload_hosts'), "")

    def test_a_record_host_override_pins_one_recording_without_reordering_the_list(self):
        self.snapshot_env(["other-pc", "joinedpc"])
        joined = 'joined_hosts() { printf "joinedpc\\nother-pc\\n"; }\n'
        self.env["FRESENCE_OFFLOAD_RECORD_HOST"] = "joinedpc"
        self.assertEqual(self.bash(joined + 'args=(":desktopApp:recordRoborazziJvm"); offload_hosts'), "joinedpc")
        self.assertEqual(self.bash(joined + 'args=(":desktopApp:verifyRoborazziJvm"); offload_hosts'), "joinedpc\nother-pc")

    def test_snapshot_runs_go_only_to_hosts_that_passed_the_probe(self):
        self.snapshot_env(["joinedpc"])
        joined = 'joined_hosts() { printf "joinedpc\\nother-pc\\n"; }\n'
        self.assertEqual(self.bash(joined + 'args=(":desktopApp:verifyRoborazziJvm"); offload_hosts'), "joinedpc")
        self.assertEqual(self.bash(joined + 'args=(":screens:jvmTest"); offload_hosts'), "joinedpc\nother-pc\nother-host")
        self.snapshot_env([])
        self.assertEqual(self.bash(joined + 'args=(":desktopApp:recordRoborazziJvm"); offload_hosts'), "")

    def test_a_run_pinned_to_a_host_with_offload_only_goes_to_that_host_alone(self):
        joined = 'joined_hosts() { printf "joinedpc\\nother-pc\\n"; }\n'
        self.env["FRESENCE_OFFLOAD_ONLY"] = "1"
        self.env["FRESENCE_OFFLOAD_HOST"] = "primarypc"
        self.env["PRIMARY_OFFLOAD_HOST"] = "primarypc"
        self.assertEqual(self.bash(joined + 'args=(":screens:jvmTest"); offload_hosts'), "primarypc")
        del self.env["FRESENCE_OFFLOAD_ONLY"]
        self.assertEqual(self.bash(joined + 'args=(":screens:jvmTest"); offload_hosts'), "joinedpc\nother-pc\nprimarypc")

    def hush_stubs(self):
        self.env["OFF_HOSTS"] = str(self.locks / "board/offload-off-hosts")
        return 'joined_hosts() { printf "joinedpc\\nother-pc\\n"; }; offload_log() { :; }; DEFAULT_OFFLOAD_HOST=other-host\n'

    def test_a_hushed_host_takes_no_run_until_it_is_unhushed(self):
        stubs = self.hush_stubs()
        hosts = lambda: self.bash(stubs + 'args=(":screens:jvmTest"); offload_hosts')
        self.bash(stubs + "hush_command on joinedpc; hush_command on other-host")
        self.assertEqual(hosts(), "other-pc")
        self.assertEqual(self.bash(stubs + "hush_command status joinedpc; hush_command status other-pc; hush_command status"), "on\noff\noff")
        self.bash(stubs + "hush_command off joinedpc; hush_command off other-host")
        self.assertEqual(hosts(), "joinedpc\nother-pc\nother-host")

    def test_hushing_an_unknown_host_is_refused(self):
        stubs = self.hush_stubs()
        refused = run_bash(stubs + "hush_command on joindpc", self.env, check=False)
        self.assertEqual(refused.returncode, 2)
        self.assertIn("joindpc", refused.stderr)
        self.assertFalse((self.locks / "board/offload-off-hosts").exists())

    def test_a_probe_goes_to_its_host_alone_and_first(self):
        self.snapshot_env([], root="/repo")
        self.env["SNAPSHOT_PROBE"] = "joinedpc"
        joined = 'joined_hosts() { printf "joinedpc\\nother-pc\\n"; }\n'
        self.bash('offloadable "$@" && offload_first', ":desktopApp:verifyRoborazziJvm")
        self.assertEqual(self.bash(joined + 'args=(":desktopApp:verifyRoborazziJvm"); offload_hosts'), "joinedpc")

    def test_a_probe_from_a_tree_with_edits_under_app_is_refused(self):
        repo = self.locks / "repo"
        (repo / "client/apps/desktop").mkdir(parents=True)
        manifest = repo / "client/apps/desktop/snapshots.manifest"
        manifest.write_text("a\n")
        (repo / "notes").write_text("x\n")
        git = ["git", "-C", str(repo), "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false"]
        subprocess.run(["git", "init", "-q", str(repo)], check=True)
        subprocess.run([*git, "add", "-A"], check=True)
        subprocess.run([*git, "commit", "-qm", "base", "--no-verify"], check=True)
        self.env["ROOT"] = str(repo)
        (repo / "notes").write_text("y\n")
        (repo / "c1-append").write_text("z\n")
        self.bash("probe_tree_clean")
        manifest.write_text("b\n")
        refused = run_bash("probe_tree_clean", self.env, check=False)
        self.assertEqual(refused.returncode, 1)
        self.assertIn("client/apps/desktop/snapshots.manifest", refused.stderr)
        manifest.write_text("a\n")
        (repo / "client/apps/desktop/Mockups.kt").write_text("")
        self.assertEqual(run_bash("probe_tree_clean", self.env, check=False).returncode, 1)


class PeakRecordTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)
        self.env = dict(os.environ, ROOT="/repo/wt", OFFLOAD_MAIN="/main", RUN_ROOT=self.tmp.name, RUN_ID="20261121T000000-1")

    def bash(self, code):
        return run_bash(code, self.env).stdout

    def test_a_run_record_ends_with_the_peak_after_the_arguments(self):
        self.bash('slot_waited=1 memory_waited=2 dir_waited=3 ran_on=box heavy=1 args=(:card:lintAndroidMain --continue) peak_mb=4321; '
                  'hostname() { echo box; }; record_run 0 77')
        fields = (self.dir / "unsynced/board/build-runs.tsv").read_text().rstrip("\n").split("\t")
        self.assertEqual(fields[1:], ["gradle", "20261121T000000-1", "-", "1", "2", "3", "77", "local", "1", "0", "wt",
                                      ":card:lintAndroidMain --continue", "4321", "0", "-", "testset_lock", "-", "-", "-", "-"])

    def test_the_peak_is_a_dash_when_nothing_measured_it(self):
        self.bash('slot_waited=0 memory_waited=0 dir_waited=0 ran_on=box heavy=0 args=(:core:test) peak_mb=-; hostname() { echo box; }; record_run 1 5')
        self.assertEqual((self.dir / "unsynced/board/build-runs.tsv").read_text().strip().split("\t")[-8:], ["-", "0", "-", "none", "-", "-", "-", "-"])

    def test_a_run_record_ends_with_the_tree_hash_of_the_checkout(self):
        self.bash('slot_waited=0 memory_waited=0 dir_waited=0 ran_on=box heavy=0 args=(:core:test) peak_mb=-; run_tree=4b825dc642cb; '
                  'hostname() { echo box; }; record_run 0 5')
        fields = (self.dir / "unsynced/board/build-runs.tsv").read_text().rstrip("\n").split("\t")
        self.assertEqual(len(fields), 21)
        self.assertEqual(fields[-1], "4b825dc642cb")

    def test_the_tree_hash_changes_with_an_uncommitted_edit_and_not_with_the_index(self):
        repo = self.dir / "repo"
        repo.mkdir()
        for cmd in (["init", "-q"], ["-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "x"]):
            subprocess.run(["git", "-C", str(repo), *cmd], check=True)
        env = dict(self.env, ROOT=str(repo))
        before = run_bash("tree_hash", env).stdout
        (repo / "a.txt").write_text("one")
        edited = run_bash("tree_hash", env).stdout
        subprocess.run(["git", "-C", str(repo), "add", "a.txt"], check=True)
        self.assertEqual(run_bash("tree_hash", env).stdout, edited)
        self.assertNotEqual(before, edited)

    def own_tree(self, root, holder_alive, extra="", holder_cmd=":core:test --tests *A*"):
        locks = self.dir / "locks"
        locks.mkdir(exist_ok=True)
        holder = subprocess.Popen(["bash", "-c", "exec -a tools/build/gradle sleep 30"], start_new_session=True) if holder_alive else None
        self.addCleanup(lambda: holder and holder.kill())
        (locks / "active-abc").write_text(f"{holder.pid if holder else 999999} {holder_cmd}\n")
        env = dict(self.env, ROOT=root, LOCKS=str(locks), BUILD_LOCK=str(locks / "build-abc"))
        done = run_bash(f'{extra}own_tree_claim :screens:jvmTest', env, check=False)
        self.holder = holder
        return done, (locks / "active-abc").read_text()

    def test_an_agent_run_stops_a_save_check_run_of_its_checkout_and_takes_the_claim(self):
        done, claim = self.own_tree("/repo/.claude/worktrees/lane", True, holder_cmd="save-check :core:test --tests *A*")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn(":screens:jvmTest", claim)
        self.assertNotIn("save-check", claim)
        self.assertIsNotNone(self.holder.wait(timeout=5))

    def test_a_save_check_run_does_not_stop_a_save_check_run_and_is_refused(self):
        done, claim = self.own_tree("/repo/.claude/worktrees/lane", True, "FRESENCE_SAVE_JOB=1 ",
                                    holder_cmd="save-check :core:test --tests *A*")
        self.assertEqual(done.returncode, 67)
        self.assertIsNone(self.holder.poll())

    def test_a_save_check_run_marks_its_claim(self):
        done, claim = self.own_tree("/repo/.claude/worktrees/lane", False, "FRESENCE_SAVE_JOB=1 ")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertTrue(claim.split(" ", 1)[1].startswith("save-check :screens:jvmTest"))

    def test_a_second_run_in_a_lane_checkout_is_refused_at_once_with_its_own_exit_code(self):
        done, claim = self.own_tree("/repo/.claude/worktrees/lane", True)
        self.assertEqual(done.returncode, 67)
        self.assertIn("already has a run", done.stderr)
        self.assertIn(":core:test --tests *A*", claim)

    def test_a_dead_holder_a_main_checkout_and_the_children_of_dev_verify_are_not_refused(self):
        done, claim = self.own_tree("/repo/.claude/worktrees/lane", False)
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn(":screens:jvmTest", claim)
        self.assertEqual(self.own_tree("/repo", True)[0].returncode, 0)
        self.assertEqual(self.own_tree("/repo/.claude/worktrees/lane", True, "FRESENCE_BUILD_PARENT=p ")[0].returncode, 0)

    def test_the_init_script_is_one_fixed_copy_that_follows_its_source(self):
        harness = self.dir / "h"
        (harness / "tools/test").mkdir(parents=True)
        src = harness / "tools/test/skip-tests.init.gradle"
        src.write_text("one")
        fixed = self.dir / "fixed"
        script = f'HARNESS={harness}; FRESENCE_INIT_SCRIPT_DIR={fixed}; stable_init_script'
        first = run_bash(script, self.env).stdout.strip()
        src.write_text("two")
        second = run_bash(script, self.env).stdout.strip()
        self.assertEqual(first, second)
        self.assertEqual(Path(second), fixed / "skip-tests.init.gradle")
        self.assertEqual(Path(second).read_text(), "two")

    def stop(self, writes):
        """peak_stop on a fake watcher that writes `writes` to its out file on SIGTERM."""
        out = self.dir / "peak"
        ready = self.dir / "ready"
        ready.unlink(missing_ok=True)
        watcher = f'trap \'{writes}; kill $!; exit 0\' TERM; touch "{ready}"; sleep 30 & wait'
        code = (f'peak_mb=-; cpu_seconds=-; peak_file="{out}"; bash -c "$1" _ & peak_pid=$!; '
                f'until [[ -e "{ready}" ]]; do sleep 0.01; done; peak_stop; echo "$peak_mb $cpu_seconds"; test -z "$peak_pid" && echo stopped')
        return run_bash(code, self.env, watcher).stdout.split()

    def test_stopping_the_watcher_reads_its_peak(self):
        self.assertEqual(self.stop(f'echo 4321 >"{self.dir / "peak"}"'), ["4321", "-", "stopped"])

    def test_stopping_the_watcher_reads_the_cpu_seconds_after_the_peak(self):
        self.assertEqual(self.stop(f'echo 4321 77 >"{self.dir / "peak"}"'), ["4321", "77", "stopped"])
        self.assertEqual(self.stop(f'echo - 77 >"{self.dir / "peak"}"'), ["-", "77", "stopped"])

    def test_a_watcher_that_wrote_nothing_or_a_dash_leaves_the_dash(self):
        self.assertEqual(self.stop(":"), ["-", "-", "stopped"])
        self.assertEqual(self.stop(f'echo - >"{self.dir / "peak"}"'), ["-", "-", "stopped"])

    def test_the_board_reads_runs_with_and_without_a_peak(self):
        runs = self.dir / "runs.tsv"
        old = "\t".join(["100", "gradle", "id1", "-", "0", "0", "0", "30", "local", "0", "0", "wt", ":core:test"])
        new = "\t".join(["200", "gradle", "id2", "-", "1", "2", "3", "40", "local", "1", "0", "wt", ":card:lintAndroidMain", "4321"])
        retried = "\t".join(["300", "gradle", "id3", "-", "0", "0", "0", "50", "local", "1", "0", "wt", ":core:test", "-", "0", "out_of_memory"])
        reasoned = "\t".join(["400", "gradle", "id4", "-", "9", "0", "0", "60", "local", "1", "0", "wt", ":core:test", "-", "0", "-", "ticket"])
        held = "\t".join(["500", "gradle", "id5", "-", "9", "0", "0", "60", "local", "1", "0", "wt", ":core:test", "-", "0", "-", "testset_lock", "lock=box_testset tree=/t since=1 cmd=:screens:jvmTest"])
        runs.write_text(f"{old}\n{new}\n{retried}\n{reasoned}\n{held}\nbroken\tline\n")
        found = list(harness.recorded_runs(runs))
        self.assertEqual([(run["id"], run["peak_mb"], run["args"], run["retry"]) for run in found],
                         [("id1", "-", ":core:test", "-"), ("id2", "4321", ":card:lintAndroidMain", "-"),
                          ("id3", "-", ":core:test", "out_of_memory"), ("id4", "-", ":core:test", "-"), ("id5", "-", ":core:test", "-")])
        self.assertEqual([run["wait_reason"] for run in found], ["-", "-", "-", "ticket", "testset_lock"])
        self.assertEqual([run["lock_holders"] for run in found][-2:], ["-", "lock=box_testset tree=/t since=1 cmd=:screens:jvmTest"])
        self.assertEqual(found[1]["wait"], 6)


class WaitReasonTest(unittest.TestCase):
    RELEASED = '[[ -e "$LOCKS/released" ]]'
    BLOCKERS = {
        "gate": 'gate_local_refused() { gate_why=(mem_available_gb=1 load1=1); ! ' + RELEASED + '; }',
        "lane_cap": 'gate_local_refused() { gate_why=(lane_builds=3 max=3); ! ' + RELEASED + '; }',
        "hush": 'hush_on() { ! ' + RELEASED + '; }',
        "testset_lock": 'kind_busy_here() { ! ' + RELEASED + '; }',
        "ticket": 'first_in_line() { ' + RELEASED + '; }',
        "slot_cap": 'first_in_line() { true; }; local_slot_free() { ' + RELEASED + '; }',
        "no_host": 'can_offload=true; gate_local_refused() { gate_why=(mem_available_gb=1 load1=1); ! ' + RELEASED + '; }; acquire_offload_slot() { ' + RELEASED + ' && offload=true; }',
        "probe": 'FRESENCE_OFFLOAD_ONLY=pc OFFLOAD_ONLY_WAIT_SECONDS=100; can_offload=true; acquire_offload_slot() { ' + RELEASED + ' && offload=true; }',
    }

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)
        self.env = dict(environ_without_fresence(), LOCKS=self.tmp.name, ROOT="/repo/wt", OFFLOAD_MAIN="/main", RUN_ROOT=self.tmp.name,
                        RUN_ID="20261216T000000-1", PRIMARY_OFFLOAD_HOST="other-host", SNAPSHOT_PROBE="", LOOP="")

    def row_after_waiting(self, reason, before=""):
        code = ('heavy=1 kind=testset ran_on=box args=(:core:test) peak_mb=- slot_waited=0 memory_waited=0 dir_waited=0 URGENT="" can_offload=false\n'
                'OFFLOAD_OFF_NOTE_SECONDS=999 offload_off_why="" MAX_QUEUE_WAIT_SECONDS=100 SLOTS=2\n'
                'available_gb() { echo 16; }; offload_first() { return 1; }; offload_log() { :; }; hostname() { echo box; }\n'
                'run_clock() { local n; n=$(cat "$LOCKS/clock" 2>/dev/null || echo 0); echo $((n + 3)) >"$LOCKS/clock"; echo "$n 0"; }\n'
                'sleep() { [[ ! -e "$LOCKS/tick" ]] || touch "$LOCKS/released"; touch "$LOCKS/tick"; }\n'
                'acquire_with_memory() { ' + self.RELEASED + '; }\n'
                + (self.BLOCKERS[reason] if reason in self.BLOCKERS else "") + "\n" + before + '\nqueue; record_run 0 5\n')
        done = run_bash(code, self.env, check=False)
        self.assertEqual(done.returncode, 0, done.stderr)
        return (self.dir / "unsynced/board/build-runs.tsv").read_text().rstrip("\n").split("\t")

    def test_a_run_that_waited_on_each_reason_records_it_before_the_holders(self):
        for reason in self.BLOCKERS:
            with self.subTest(reason=reason):
                (self.dir / "unsynced/board/build-runs.tsv").unlink(missing_ok=True)
                for leftover in ("released", "tick", "clock"):
                    (self.dir / leftover).unlink(missing_ok=True)
                row = self.row_after_waiting(reason)
                self.assertEqual(row[-5], reason)
                self.assertEqual(row[-4], "-")
                self.assertEqual(len(row), 21)

    def test_a_run_that_waited_on_a_held_lock_records_its_holder_command_tree_and_since(self):
        for label, before in (
            ("own_tree", 'BUILD_LOCK="$LOCKS/build-x"; exec 9>"$BUILD_LOCK"; flock -n 9; (ROOT=/repo/other args=(:screens:jvmTest --tests "*X*"); write_holder "$BUILD_LOCK")'),
            ("box_testset", 'exec 9>"$LOCKS/heavy-testset"; flock -n 9; (ROOT=/repo/other args=(:screens:jvmTest --tests "*X*"); write_holder "$LOCKS/heavy-testset")'),
        ):
            with self.subTest(lock=label):
                (self.dir / "unsynced/board/build-runs.tsv").unlink(missing_ok=True)
                for leftover in ("released", "tick", "clock"):
                    (self.dir / leftover).unlink(missing_ok=True)
                row = self.row_after_waiting("held_" + label, before)
                self.assertEqual(row[-5], "testset_lock")
                self.assertRegex(row[-4], rf"^lock={label} tree=/repo/other since=\d{{10}} cmd=:screens:jvmTest --tests \*X\*$")

    def test_with_both_locks_held_the_own_tree_holder_is_recorded_once_like_the_wait_reason_names_it(self):
        before = ('BUILD_LOCK="$LOCKS/build-x"; exec 9>"$BUILD_LOCK"; flock -n 9; exec 10>"$LOCKS/heavy-testset"; flock -n 10\n'
                  '(ROOT=/a args=(:a); write_holder "$BUILD_LOCK"); (ROOT=/b args=(:b); write_holder "$LOCKS/heavy-testset")\n'
                  'note_lock_holder; note_lock_holder; echo "$lock_holders" >"$LOCKS/holders"')
        row = self.row_after_waiting("held_both", before)
        self.assertEqual(row[-5], "testset_lock")
        self.assertRegex(row[-4], r"^lock=own_tree tree=/a since=\d{10} cmd=:a$")
        self.assertEqual((self.dir / "holders").read_text().strip(), row[-4])

    def test_the_reasons_a_run_can_record_are_the_closed_set(self):
        closed = re.search(r'^WAIT_REASONS="(.*)"$', script, re.M)[1].split()
        self.assertEqual(sorted(closed), sorted([*self.BLOCKERS, "none"]))

    def test_a_run_that_did_not_wait_records_none(self):
        done = run_bash('ran_on=box heavy=0 args=(:core:test) peak_mb=- slot_waited=0 memory_waited=0 dir_waited=0; hostname() { echo box; }; record_run 0 5',
                        self.env)
        self.assertEqual((self.dir / "unsynced/board/build-runs.tsv").read_text().rstrip("\n").split("\t")[-5:], ["none", "-", "-", "-", "-"])
        self.assertEqual(done.returncode, 0)

    def test_the_reason_with_the_most_seconds_is_the_one_recorded(self):
        out = run_bash('declare -A wait_by_reason=([ticket]=40 [gate]=7 [slot_cap]=39); dir_waited=0; dominant_wait_reason', self.env).stdout
        self.assertEqual(out.strip(), "ticket")

    def test_a_long_wait_for_the_build_dir_counts_as_the_test_set_lock(self):
        out = run_bash('declare -A wait_by_reason=([slot_cap]=5); dir_waited=30; dominant_wait_reason', self.env).stdout
        self.assertEqual(out.strip(), "testset_lock")


class PeakWatchTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)
        self.slice = self.dir / "agents.slice"
        self.slice.mkdir()
        self.home = self.dir / "gradle"
        self.fds = []
        self.peaks = {}
        self.checkout = str(self.dir / "wt")
        (self.dir / "wt/client").mkdir(parents=True)
        (self.dir / "wt/client/gradlew").touch()

    def scope(self, name, peak_bytes):
        path = self.slice / name
        path.mkdir()
        path.joinpath("memory.peak").write_text(f"{peak_bytes}\n")
        self.peaks[path] = peak_bytes
        return path

    def daemon_log(self, pid, checkout, ago=0):
        when = datetime.fromtimestamp(time.time() - ago).astimezone().strftime(gradle_peak.TIME_FORMAT)
        log = self.home / "daemon/9.9.0" / f"daemon-{pid}.out.log"
        log.parent.mkdir(parents=True, exist_ok=True)
        with log.open("a") as out:
            out.write(f"{when} [INFO] [org.gradle.launcher.daemon.server.DefaultIncomingConnectionHandler] "
                      f"Received command: Build{{id=2abf5e8b, currentDir={checkout}/client}}.\n")

    def watch(self):
        watched = gradle_peak.watch_scopes(self.slice)
        self.fds += watched.values()
        self.addCleanup(lambda: [os.close(fd) for fd in self.fds])
        for path, peak_bytes in self.peaks.items():
            path.joinpath("memory.peak").write_text(f"{peak_bytes}\n")
        return watched

    def peak(self, watched, homes, since=1e9, checkout=None):
        with mock.patch.object(gradle_peak, "cgroup_of", lambda pid, root=None: homes.get(pid)):
            return gradle_peak.peak_mib(checkout or self.checkout, since, watched, self.slice, self.home)

    def test_a_reused_daemon_counts_by_the_watermark_set_at_the_start_not_by_its_old_peak(self):
        old = self.scope("run-old.scope", 10 << 30)
        self.daemon_log(11, self.checkout)
        watched = self.watch()
        old.joinpath("memory.peak").write_text(f"{5000 << 20}\n")
        self.assertEqual(self.peak(watched, {11: old}, since=1.0), "5000")

    def test_a_daemon_started_by_the_run_counts_from_its_scope_creation(self):
        watched = self.watch()
        fresh = self.scope("run-new.scope", 3000 << 20)
        self.daemon_log(12, self.checkout)
        self.assertEqual(self.peak(watched, {12: fresh}, since=1.0), "3000")

    def test_only_daemons_that_took_a_build_of_this_checkout_since_the_start_count(self):
        other = self.scope("run-other.scope", 9000 << 20)
        mine = self.scope("run-mine.scope", 2000 << 20)
        self.daemon_log(21, "/repo/other")
        self.daemon_log(22, self.checkout)
        self.daemon_log(23, self.checkout, ago=3600)
        old = self.scope("run-older.scope", 8000 << 20)
        watched = self.watch()
        self.assertEqual(self.peak(watched, {21: other, 22: mine, 23: old}, since=time.time() - 600), "2000")

    def test_the_largest_daemon_of_a_run_counts_when_it_took_several_builds(self):
        first = self.scope("run-a.scope", 1000 << 20)
        second = self.scope("run-b.scope", 4000 << 20)
        self.daemon_log(31, self.checkout)
        self.daemon_log(32, self.checkout)
        watched = {}
        self.assertEqual(self.peak(watched, {31: first, 32: second}, since=1.0), "4000")

    def test_a_daemon_outside_the_slice_or_gone_or_unknown_gives_a_dash(self):
        elsewhere = self.dir / "elsewhere"
        elsewhere.mkdir()
        elsewhere.joinpath("memory.peak").write_text("1048576\n")
        self.daemon_log(41, self.checkout)
        self.assertEqual(self.peak({}, {41: elsewhere}, since=1.0), "-")
        self.assertEqual(self.peak({}, {}, since=1.0), "-")
        self.assertEqual(self.peak({}, {99: self.slice}, since=1.0, checkout="/repo/none"), "-")

    def cpu(self, baseline, homes, checkout=None):
        with mock.patch.object(gradle_peak, "cgroup_of", lambda pid, root=None: homes.get(pid)):
            return gradle_peak.cpu_seconds(checkout or self.checkout, 1.0, baseline, self.slice, self.home)

    def spend(self, scope, seconds):
        scope.joinpath("cpu.stat").write_text(f"usage_usec {int(seconds * 1e6)}\nuser_usec 1\nsystem_usec 1\n")

    def test_cpu_seconds_of_a_reused_daemon_scope_count_from_the_start_and_of_a_new_one_from_zero(self):
        old = self.scope("run-old.scope", 1)
        self.spend(old, 100)
        self.daemon_log(51, self.checkout)
        baseline = gradle_peak.cpu_baseline(self.slice)
        self.spend(old, 160)
        self.assertEqual(self.cpu(baseline, {51: old}), "60")
        fresh = self.scope("run-new.scope", 1)
        self.spend(fresh, 30)
        self.daemon_log(52, self.checkout)
        self.assertEqual(self.cpu(baseline, {51: old, 52: fresh}), "90")

    def test_cpu_seconds_are_a_dash_for_a_daemon_outside_the_slice_or_without_cpu_stat(self):
        elsewhere = self.dir / "elsewhere"
        elsewhere.mkdir()
        self.spend(elsewhere, 5)
        bare = self.scope("run-bare.scope", 1)
        self.daemon_log(61, self.checkout)
        self.daemon_log(62, self.checkout)
        self.assertEqual(self.cpu({}, {61: elsewhere, 62: bare}), "-")
        self.assertEqual(self.cpu({}, {}), "-")


class ReuseTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.repo = Path(self.tmp.name) / "repo"
        self.repo.mkdir()
        self.index = Path(self.tmp.name) / "gradle-reuse.tsv"
        self.log = Path(self.tmp.name) / "run.log"
        self.log.write_text("BUILD SUCCESSFUL\n")
        self.env = {k: v for k, v in os.environ.items() if not k.startswith(("FRESENCE_", "ORG_GRADLE_PROJECT_", "GIT_"))}
        self.env.update(ROOT=str(self.repo), OFFLOAD_MAIN="/main", REUSE_INDEX=str(self.index), RUN_ID="20261118T000000-1", run_log=str(self.log),
                        ran_on=subprocess.run(["hostname"], capture_output=True, text=True, check=True).stdout.strip())
        self.git("init", "-q")
        (self.repo / ".gitignore").write_text("ignored/\n")
        (self.repo / "a.kt").write_text("a\n")
        self.git("add", "-A")
        self.git("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "init")

    def git(self, *args):
        return subprocess.run(["git", "-C", str(self.repo), *args], env=self.env, text=True, capture_output=True, check=True).stdout

    def bash(self, code, *args, check=True, **env):
        return run_bash(code, {**self.env, **env}, *args, check=check)

    def tree(self):
        return self.bash("tree_hash").stdout.strip()

    def key(self, *args, tree=None, **env):
        return self.bash('reuse_key "$@"', tree or self.tree(), *args, **env).stdout.strip()

    def eligible(self, *args, **env):
        return self.bash('reuse_eligible "$@"', *args, check=False, **env).returncode == 0

    def test_tree_is_stable_and_follows_edits_and_untracked_files(self):
        before = self.tree()
        self.assertEqual(self.tree(), before)
        (self.repo / "a.kt").write_text("b\n")
        edited = self.tree()
        self.assertNotEqual(edited, before)
        (self.repo / "new.kt").write_text("n\n")
        untracked = self.tree()
        self.assertNotEqual(untracked, edited)
        (self.repo / "new.kt").unlink()
        self.assertEqual(self.tree(), edited)
        (self.repo / "a.kt").write_text("a\n")
        self.assertEqual(self.tree(), before)

    def test_ignored_files_and_the_real_index_do_not_count(self):
        before = self.tree()
        (self.repo / "ignored").mkdir()
        (self.repo / "ignored" / "x").write_text("x\n")
        (self.repo / "a.kt").write_text("b\n")
        staged_before = self.git("status", "--porcelain")
        self.tree()
        self.assertEqual(self.git("status", "--porcelain"), staged_before)
        (self.repo / "a.kt").write_text("a\n")
        self.assertEqual(self.tree(), before)

    def test_key_follows_arguments_tree_and_build_environment(self):
        base = self.key(":core:test")
        self.assertEqual(self.key(":core:test"), base)
        self.assertNotEqual(self.key(":core:test", "--tests", "*A*"), base)
        self.assertNotEqual(self.key(":core:test", tree="0" * 40), base)
        self.assertNotEqual(self.key(":core:test", FRESENCE_RENDER_ALL="1"), base)
        self.assertNotEqual(self.key(":core:test", ORG_GRADLE_PROJECT_x="1"), base)
        for name in ("FRESENCE_OFFLOAD_HOST", "FRESENCE_OFFLOAD_OFF", "FRESENCE_GRADLE_SLOTS", "FRESENCE_GRADLE_MEMORY_MAX", "FRESENCE_BUILD_INFO",
                     "FRESENCE_GRADLE_LOOP"):
            with self.subTest(name=name):
                self.assertEqual(self.key(":core:test", **{name: "x"}), base)
        other = Path(self.tmp.name) / "other"
        other.mkdir()
        self.assertNotEqual(self.key(":core:test", ROOT=str(other)), base)

    def test_check_like_tasks_are_eligible(self):
        for args in ([":core:test"], [":screens:jvmTest", "--tests", "*Room*"], [":androidApp:testDebugUnitTest"], [":screens:lintAndroidMain"],
                     [":screens:jvmTestCard"], [":screens:jvmTestParts"], [":desktopRender:compileKotlin"], ["ktlintCheck"], [":design:jvmTest", "--continue", "-q"],
                     [":core:test", "-x", ":core:compileJava"], [":model:compileKotlinJvm"], [":webDemo:compileKotlinWasmJs"]):
            with self.subTest(args=args):
                self.assertTrue(self.eligible(*args))

    def test_real_lane_arguments_reach_the_cache_only_with_the_internal_flag(self):
        done = ArgumentPrologueTest().run_prologue(":media:jvmTest", "--tests", "ViewerPhaseTest")
        args = done.stdout.splitlines()
        self.assertTrue(self.eligible(*args))
        self.assertFalse(self.eligible(*args, "-Papprove"))
        self.assertFalse(self.eligible(*args, "--no-build-cache"))
        self.assertFalse(self.eligible(*args, "--profile"))
        self.assertFalse(self.eligible(*args, "--dry-run"))
        self.assertFalse(self.eligible(*args, FRESENCE_BUILD_PARENT="p"))
        self.assertNotEqual(self.key(*args), self.key(*args, JAVA_TOOL_OPTIONS="-Dtest=1"))

    def test_other_tasks_and_options_are_never_reused(self):
        for args in ([], ["--version"], [":screens:jvmTest", "--rerun"], [":screens:jvmTest", "--rerun-tasks"], ["clean", ":screens:jvmTest"],
                     [":screens:clean"], [":desktopRender:renderExplore"], [":desktopApp:recordRoborazziJvm"],
                     [":desktopApp:verifyRoborazziJvm"], [":desktopApp:snapshotTest"], [":androidApp:assembleDebug"],
                     [":androidApp:installDebug"], ["ktlintFormat"], [":screens:lintFix"], [":screens:updateLintBaseline"],
                     [":screens:jvmTest", "-Papprove"], [":screens:jvmTest", "-Dx=1"], [":screens:jvmTest", "--refresh-dependencies"],
                     [":screens:jvmTest", ":desktopRender:renderExplore"]):
            with self.subTest(args=args):
                self.assertFalse(self.eligible(*args))

    def test_a_filter_naming_a_render_task_does_not_matter(self):
        self.assertTrue(self.eligible(":screens:jvmTest", "--tests", "*Roborazzi*"))

    def test_a_run_inside_a_parent_or_on_the_offload_host_is_never_reused(self):
        self.assertFalse(self.eligible(":core:test", FRESENCE_BUILD_PARENT="20261118T000000-9"))
        self.assertFalse(self.eligible(":core:test", OFFLOAD_MAIN="/home/u/repo/unsynced/offload"))

    def store(self, status, start_tree=None, **env):
        return self.bash('reusable=true; start_tree="$1"; run_key=k1; reuse_store "$2"', start_tree or self.tree(), str(status), **env)

    def lookup(self, **env):
        out = self.bash('reuse_lookup k1 && echo "$reused_id $reused_status $reused_log"', check=False, **env)
        return out.stdout.strip()

    def test_a_stored_result_answers_failures_too(self):
        self.assertEqual(self.lookup(), "")
        self.store(0)
        self.assertEqual(self.lookup(), f"20261118T000000-1 0 {self.log}")
        self.store(1)
        self.assertEqual(self.lookup(), f"20261118T000000-1 1 {self.log}")

    def test_excluded_statuses_are_not_stored(self):
        for status in (3, 75, 124, 129, 130, 137, 143, 255):
            with self.subTest(status=status):
                self.store(status)
                self.assertEqual(self.lookup(), "")

    def test_a_run_that_lost_its_daemon_or_worker_is_not_stored(self):
        for text in ("Gradle build daemon disappeared unexpectedly\n", "java.io.EOFException\n",
                     "java.nio.file.NoSuchFileException: /ui/test-results/jvmTest/binary/in-progress-results-generic.bin\n",
                     "Could not resolve all artifacts for configuration\n", "Timeout waiting to lock file hash cache\n",
                     "tools/build/gradle: the gradle client on box lost its daemon, stopping it\n", "> Timeout has been exceeded\n"):
            with self.subTest(text=text):
                self.log.write_text(text)
                self.store(1)
                self.assertEqual(self.lookup(), "")

    def test_a_test_failure_that_names_an_eof_in_source_is_stored(self):
        self.log.write_text("java.io.EOFException at Foo.kt:12\n")
        self.store(1)
        self.assertNotEqual(self.lookup(), "")

    def test_a_tree_that_changed_during_the_run_is_not_stored(self):
        start = self.tree()
        (self.repo / "late.kt").write_text("x\n")
        self.store(0, start_tree=start)
        self.assertEqual(self.lookup(), "")

    def test_an_old_entry_and_a_removed_log_do_not_answer(self):
        old = int(time.time()) - 25 * 3600
        self.index.write_text(f"k1\t{old}\tid1\t0\t{self.log}\n")
        self.assertEqual(self.lookup(), "")
        self.index.write_text(f"k1\t{int(time.time())}\tid1\t0\t{self.log}\n")
        self.assertEqual(self.lookup(), f"id1 0 {self.log}")
        self.log.unlink()
        self.assertEqual(self.lookup(), "")

    def test_the_newest_entry_of_a_key_answers_and_old_ones_are_pruned_on_store(self):
        now = int(time.time())
        self.index.write_text(f"k1\t{now - 4 * 86400}\told\t0\t{self.log}\nk1\t{now - 100}\tmid\t1\t{self.log}\n")
        self.assertEqual(self.lookup(), f"mid 1 {self.log}")
        self.store(0)
        self.assertEqual(self.lookup(), f"20261118T000000-1 0 {self.log}")
        self.assertNotIn("\told\t", self.index.read_text())
        self.assertIn("\tmid\t", self.index.read_text())

    def test_no_reuse_flag_is_consumed_before_the_arguments_are_used(self):
        self.assertIn('--no-reuse) reuse=false ;;', script)
        self.assertIn("$reuse && reuse_lookup", script)

    def test_an_ineligible_run_stores_nothing(self):
        self.bash('reusable=false; start_tree=x; run_key=k1; reuse_store 0')
        self.assertFalse(self.index.exists())

    def store_tasks(self, status, log, host=None):
        self.log.write_text(log)
        self.bash('reusable=false; start_tree="$1"; task_keys=(":core:test"$\'\\t\'kc ":desktopApp:test"$\'\\t\'kd); reuse_store "$2"',
                  self.tree(), str(status), **({"ran_on": host} if host else {}))
        return [(row.split("\t")[0], row.split("\t")[3]) for row in self.index.read_text().splitlines()] if self.index.exists() else []

    def test_a_keyed_whole_task_is_stored_with_its_own_outcome(self):
        self.assertEqual(self.store_tasks(0, "> Task :core:test\n> Task :desktopApp:test\nBUILD SUCCESSFUL\n"), [("kc", "0"), ("kd", "0")])
        self.index.unlink()
        self.assertEqual(self.store_tasks(1, "> Task :core:test UP-TO-DATE\n> Task :desktopApp:test FAILED\nBUILD FAILED\n"),
                         [("kc", "0"), ("kd", "1")])
        self.index.unlink()
        self.assertEqual(self.store_tasks(1, "> Task :screens:compileKotlinJvm FAILED\nBUILD FAILED\n"), [])

    def test_a_whole_task_run_on_an_offload_host_is_not_stored_under_the_key_of_this_box_jdk(self):
        self.assertEqual(self.store_tasks(0, "> Task :core:test\nBUILD SUCCESSFUL\n", host="primarypc-elsewhere"), [])
        self.assertEqual(self.store_tasks(0, "> Task :core:test\nBUILD SUCCESSFUL\n", host=self.env["ran_on"] + ",primarypc-elsewhere"), [])

    def test_a_red_answered_from_the_store_digests_like_a_failure_of_its_task(self):
        sys.path.insert(0, str(Path(__file__).parent))
        import build_digest
        run = self.bash('store_task=:screens:jvmTest; store_reds=("MediaNeighbourClipTest[jvm] > aClip FAILED"$\'\\t\'"Condition still not satisfied"); status=0; ran_on=store; store_since=""; store_finish; echo "$status"')
        found, _, failed = build_digest.failures(run.stderr)
        self.assertEqual(run.stdout.strip(), "1")
        self.assertEqual([build_digest.check_name(f) for f in found], [":screens:jvmTest MediaNeighbourClipTest.aClip"])
        self.assertEqual(failed, [":screens:jvmTest"])

    def test_a_red_answered_from_the_store_for_a_part_run_names_the_part_task(self):
        sys.path.insert(0, str(Path(__file__).parent))
        import build_digest
        run = self.bash('store_task=:screens:jvmTestRoom; store_reds=("RoomTest[jvm] > aCase FAILED"$\'\\t\'"boom"); status=0; ran_on=store; store_since=""; store_finish')
        found, _, failed = build_digest.failures(run.stderr)
        self.assertEqual([build_digest.check_name(f) for f in found], [":screens:jvmTestRoom RoomTest.aCase"])
        self.assertEqual(failed, [":screens:jvmTestRoom"])


class RunLimitTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.log = Path(self.tmp.name) / "run.log"
        self.env = dict(os.environ)

    def run_for(self, limit, waited, built):
        """A tools/build/gradle run that waited `waited` s for its slot, then built `built` s, under FRESENCE_GRADLE_RUN_SECONDS=limit."""
        code = (f'RUN_SECONDS={limit} RUN_LIMIT_STATUS=124 run_limit_pid="" run_log="{self.log}"\n'
                'finish() { echo "finish $1"; }\n'
                "trap 'on_exit $?' EXIT\ntrap 'exit 143' TERM\n"
                f'sleep {waited}\narm_run_limit\nsleep {built} >/dev/null 2>&1 & wait $!\nexit 0\n')
        return run_bash(code, self.env, check=False)

    def test_a_long_queue_wait_does_not_count_against_the_run_limit(self):
        done = self.run_for(limit=2, waited=3, built=1)
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn("finish 0", done.stdout)
        time.sleep(2)
        self.assertFalse(self.log.with_name("run.log.limit").exists())

    def test_a_build_past_the_run_limit_is_stopped_and_ends_124(self):
        started = time.monotonic()
        done = self.run_for(limit=1, waited=0, built=20)
        self.assertEqual(done.returncode, 124, done.stderr)
        self.assertIn("finish 124", done.stdout)
        self.assertLess(time.monotonic() - started, 10)
        self.assertIn("stopped at the run limit of 1s", self.log.read_text())
        self.assertFalse(self.log.with_name("run.log.limit").exists())


class RecordRunLimitTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.locks = Path(self.tmp.name)
        self.log = self.locks / "run.log"
        self.env = environ_without_fresence()
        self.env.update(LOCKS=self.tmp.name)

    def default_for(self, recording):
        done = run_bash(f'RECORDING={"1" if recording else ""}\necho "$(default_run_seconds)"', self.env)
        return int(done.stdout.strip())

    def test_a_recording_has_a_time_limit_of_its_own_and_other_runs_keep_three_hours(self):
        self.assertEqual(self.default_for(recording=False), 10800)
        self.assertGreaterEqual(self.default_for(recording=True), 2 * 1312)
        self.assertLessEqual(self.default_for(recording=True), 3600)

    def test_a_recording_cut_at_its_limit_leaves_a_stamp_and_another_run_leaves_none(self):
        for recording, stamped in (("1", True), ("", False)):
            with self.subTest(recording=recording):
                (self.locks / "record-cut").unlink(missing_ok=True)
                code = (f'RECORDING={recording} RECORD_RUN_SECONDS=1\nRUN_SECONDS="$(default_run_seconds)"\n'
                        f'RUN_LIMIT_STATUS=124 run_limit_pid="" run_log="{self.log}"\n'
                        'if [[ -z "$RECORDING" ]]; then RUN_SECONDS=1; fi\n'
                        'finish() { echo "finish $1"; }\ntrap \'on_exit $?\' EXIT\ntrap \'exit 143\' TERM\n'
                        'arm_run_limit\nsleep 20 >/dev/null 2>&1 & wait $!\nexit 0\n')
                done = run_bash(code, self.env, check=False)
                self.assertEqual(done.returncode, 124, done.stderr)
                self.assertEqual((self.locks / "record-cut").exists(), stamped)

    def test_the_limit_of_a_recording_is_one_total_across_its_yields(self):
        code = ('RECORDING=1 RECORD_RUN_SECONDS=3600 RUN_SECONDS=3600\n'
                f'RUN_LIMIT_STATUS=124 run_limit_pid="" run_log="{self.log}"\n'
                'finish() { echo "finish $1"; }\ntrap \'on_exit $?\' EXIT\ntrap \'exit 143\' TERM\n'
                'SECONDS=0; arm_run_limit\nSECONDS=3599; disarm_run_limit\n'
                'arm_run_limit\nsleep 20 >/dev/null 2>&1 & wait $!\nexit 0\n')
        done = run_bash(code, self.env, check=False)
        self.assertEqual(done.returncode, 124, done.stderr)
        self.assertTrue((self.locks / "record-cut").exists())

    def test_a_run_that_is_no_recording_gets_its_full_limit_again_after_a_rearm(self):
        code = ('RECORDING="" RUN_SECONDS=3600\n'
                f'run_limit_pid="" run_log="{self.log}"\n'
                'SECONDS=0; arm_run_limit\nSECONDS=3599; disarm_run_limit\n'
                'arm_run_limit\nsleep_seconds="$(ps -o args= --ppid "$run_limit_pid")"\ndisarm_run_limit\necho "$sleep_seconds"\n')
        self.assertEqual(run_bash(code, self.env).stdout.strip(), "sleep 3600")

    def test_a_recording_waits_out_the_cooldown_after_a_cut_and_not_after_it(self):
        cooling = 'RECORDING=1; record_cooling_down && echo cooling || echo free'
        self.assertEqual(run_bash(cooling, self.env).stdout.strip(), "free")
        stamp = self.locks / "record-cut"
        stamp.touch()
        self.assertEqual(run_bash(cooling, self.env).stdout.strip(), "cooling")
        old = time.time() - 7300
        os.utime(stamp, (old, old))
        self.assertEqual(run_bash(cooling, self.env).stdout.strip(), "free")

    def yield_signal(self, log_text):
        self.log.write_text("earlier attempt\nBUILD FAILED in 1s\n" + log_text)
        code = (f'log="{self.log}" run_from=2 pipeline=$$; stop_client() {{ echo stopped; }}\n'
                'record_yield; echo "yielded=$record_yielded"')
        return run_bash(code, self.env).stdout.split()

    def test_a_yield_signal_after_the_build_reported_its_result_keeps_the_result(self):
        self.assertEqual(self.yield_signal("> Task :screens:jvmTest FAILED\nBUILD FAILED in 30m 38s\n"), ["yielded=false"])
        self.assertEqual(self.yield_signal("> Task :screens:jvmTest\n"), ["stopped", "yielded=true"])

    def test_a_requeued_recording_that_got_a_host_slot_runs_on_the_host_and_not_here(self):
        code = ('log=/dev/null; queue() { offload=true; }; arm_run_limit() { :; }; disarm_run_limit() { :; }; peak_stop() { :; }; peak_start() { echo local; }\n'
                'offload_log() { :; }; offload_flat() { :; }; offload_runs() { echo "host $*"; }; RECORD_MAX_YIELDS=3; record_yielded=true\n'
                'record_requeue :screens:jvmTest --rerun')
        self.assertEqual(run_bash(code, self.env).stdout.splitlines(), ["host :screens:jvmTest --rerun", "local"])
        code = code.replace("offload=true", "offload=false")
        self.assertEqual(run_bash(code, self.env).stdout.splitlines(), ["local"])

    def resumed(self, *args, done=None):
        impact = self.locks / "impact"
        impact.mkdir(exist_ok=True)
        if done is not None:
            (impact / "done.tsv").write_text(done)
        code = f'resume_args "-PimpactLog={impact}" "$@"'
        return run_bash(code, self.env, *args).stdout.splitlines()

    def test_a_recording_requeued_after_a_yield_skips_the_classes_it_finished_and_runs_the_rest(self):
        done = "app.fresence.ui.AaTest\t1.5\t0\napp.fresence.ui.BbTest\t3.0\t1\napp.fresence.ui.AaTest\t1.5\t0\n"
        out = self.resumed(":screens:jvmTest", "--rerun", done=done)
        self.assertEqual(out, [f"-PimpactLog={self.locks}/impact", ":screens:jvmTest", "--rerun",
                               "-Dfresence.skipTests=app.fresence.ui.AaTest,app.fresence.ui.BbTest"])

    def test_the_finished_classes_join_a_skip_list_the_caller_passed(self):
        out = self.resumed(":screens:jvmTest", "-Dfresence.skipTests=Slow", done="a.FooTest\t1\t0\n")
        self.assertEqual(out[-1], "-Dfresence.skipTests=Slow,a.FooTest")
        self.assertEqual(out.count("-Dfresence.skipTests=Slow,a.FooTest"), 1)
        self.assertEqual(len([arg for arg in out if arg.startswith("-Dfresence.skipTests=")]), 1)

    def test_a_first_attempt_with_no_finished_class_and_a_run_that_is_no_recording_keep_their_arguments(self):
        self.assertEqual(self.resumed(":screens:jvmTest")[1:], [":screens:jvmTest"])
        out = run_bash('resume_args :screens:jvmTest -Dfresence.skipTests=A', self.env).stdout.splitlines()
        self.assertEqual(out, [":screens:jvmTest", "-Dfresence.skipTests=A"])

    def pulled(self, status):
        host = self.locks / "host-impact"
        host.mkdir(exist_ok=True)
        (host / "load-1.json").write_text("{}")
        (host / "done.tsv").write_text("a.FooTest\t1\t0\n")
        (host / "load-1.log").write_text("raw")
        into = self.locks / "pulled"
        code = ('rsync() { local keep=() arg; for arg; do [[ "$arg" == --include=* ]] && keep+=("${arg#--include=}"); done\n'
                '  local src="${@: -2:1}" dst="${@: -1}" f p; src="${src#*:}"; mkdir -p "$dst"\n'
                '  for f in "$src"/*; do for p in "${keep[@]}"; do [[ "${f##*/}" == $p ]] && cp "$f" "$dst/"; done; done; true; }\n'
                f'host_ssh() {{ echo ssh; }}; OFFLOAD_HOST=h OFFLOAD_DIR=x run_log={self.locks}/run.log\n'
                'echo "tools/build/gradle: impact_digested count=1" > "$run_log"\n'
                f'pull_impact id "{into}" 1 {status} 2>/dev/null; cat "{into}/done.tsv" 2>/dev/null || true; ls "{into}"')
        code = code.replace('src="${src#*:}"', f'src="{host}"')
        return run_bash(code, self.env).stdout.split()

    def test_a_finished_host_recording_brings_back_its_done_list_with_the_digests(self):
        self.assertEqual(self.pulled(0), ["a.FooTest", "1", "0", "done.tsv", "load-1.json", "results"])

    def test_a_cut_host_recording_brings_back_digests_only(self):
        self.assertEqual(self.pulled(124), ["load-1.json", "results"])

    def test_every_attempt_of_the_run_loop_resumes_from_the_finished_classes(self):
        body = re.search(r"^run\(\) \{\n.*?^\}", script, re.M | re.S)[0]
        self.assertIn('resume_args "$@"', body)

    def test_a_wrapper_that_ends_during_a_host_run_stops_the_hosts_gradle_tree(self):
        marker = self.locks / "stopped"
        code = (f'on_host() {{ echo "$1" >"{marker}"; }}; host_stop_orphans() {{ echo "sweep $1"; }}\n'
                'host_run_open=false; stop_host_run; wait; ' f'[[ ! -e "{marker}" ]] && echo idle\n'
                'host_run_open=true; stop_host_run; wait; echo "open=$host_run_open"')
        out = run_bash(code, self.env).stdout.split()
        self.assertEqual(out[0], "idle")
        self.assertEqual(out[1], "open=false")
        self.assertRegex(marker.read_text(), r"^sweep \d+")


class SlowAdvisoryTest(unittest.TestCase):
    LINE = "slow_test_ratchet_advisory subject=NewTest old=none new=11.0 rule=new_class_over_10_s"

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        tool = self.root / "harness/tools/test/slow_test_ratchet.py"
        tool.parent.mkdir(parents=True)
        tool.write_text('import os, sys\nopen(os.environ["CALLS"], "a").write(" ".join(sys.argv[1:]) + "\\n")\n'
                        'print("noise")\nif os.environ.get("SAY"):\n    print(os.environ["SAY"], file=sys.stderr)\nsys.exit(2)\n')
        self.calls = self.root / "calls"
        self.log = self.root / "run.log"

    def finish(self, status, say=None, xml=True):
        results = self.root / "unsynced/app/build/screens/test-results/jvmTest"
        results.mkdir(parents=True, exist_ok=True)
        code = (f'ROOT="{self.root}" HARNESS="{self.root}/harness" RUN_ROOT="{self.root}" run_log="{self.log}" RUN_ID=lane run_limit_pid=""\n'
                'local_started=1 ran_on="$(hostname)" advisory_since="$(mktemp)"\n'
                'finish() { echo "finish $1"; }\nidle_stop() { :; }\n'
                f'{f": >{results}/TEST-app.fresence.ui.NewTest.xml" if xml else ":"}\n'
                f'touch -d "+1 second" "{results}"/*.xml 2>/dev/null || true\n'
                f'on_exit {status}\n')
        env = dict(os.environ, CALLS=str(self.calls), **({"SAY": say} if say else {}))
        return run_bash(code, env, check=False)

    def test_a_run_that_executed_a_class_prints_the_advisory_of_the_ratchet_and_keeps_the_exit_status(self):
        for status in (0, 1):
            with self.subTest(status=status):
                done = self.finish(status, self.LINE)
                self.assertEqual(done.returncode, status, done.stderr)
                self.assertEqual(done.stderr.count(self.LINE), 1)
                self.assertNotIn("noise", done.stderr)
                self.assertIn(self.LINE, self.log.read_text())
                self.assertIn("--advisory", self.calls.read_text())

    def test_a_run_whose_classes_are_under_the_limit_prints_nothing(self):
        done = self.finish(0, say=None)
        self.assertEqual((done.returncode, done.stderr), (0, ""))
        self.assertIn("--run-build", self.calls.read_text())

    def test_a_run_without_test_results_does_not_start_the_ratchet(self):
        done = self.finish(0, self.LINE, xml=False)
        self.assertEqual((done.returncode, done.stderr), (0, ""))
        self.assertFalse(self.calls.exists())

    def test_the_start_of_the_run_is_marked_before_an_offloaded_run_can_end_it(self):
        self.assertLess(script.index('advisory_since="$(mktemp '), script.index('\noffload_runs "$@"'))

    def test_a_failed_or_cancelled_build_gets_no_advisory(self):
        for status in (2, 75, 124, 130):
            with self.subTest(status=status):
                done = self.finish(status, self.LINE)
                self.assertEqual((done.returncode, done.stderr), (status, ""))


class SuspendTest(unittest.TestCase):
    def test_clocks_measure_sleep_without_counting_active_time(self):
        def sample(active, boot):
            return gradle_peak.clocks(lambda clock: active if clock == time.CLOCK_MONOTONIC else boot)

        start = sample(100.25, 120.25)
        awake = sample(400.25, 420.25)
        resumed = sample(400.25, 25800.25)
        self.assertEqual(awake[1] - start[1], 0)
        self.assertEqual(resumed[1] - start[1], 25380)
        self.assertEqual(resumed[0] - start[0], 300)

    def test_sleep_makes_even_a_passing_or_timed_out_run_a_non_verdict(self):
        with tempfile.TemporaryDirectory() as tmp:
            for status in (0, 1, 124):
                with self.subTest(status=status):
                    log = Path(tmp) / "run.log"
                    runs = Path(tmp) / "unsynced/board/build-runs.tsv"
                    code = (f'ROOT=/missing RUN_ROOT={tmp} OFFLOAD_MAIN={tmp} RUN_ID=test run_log={log}\n'
                            'active_started=100 sleep_started=20\nrun_clock() { echo "400 25400"; }\n'
                            'RUN_SECONDS=300 run_limit_pid="" slot_waited=10 memory_waited=0 dir_waited=0\n'
                            'ran_on=local heavy=0 args=(:core:test) peak_mb=- quiet=false reusable=false\n'
                            'peak_stop() { :; }\n'
                            f"on_exit {status}\n")
                    done = run_bash(code, dict(os.environ), check=False)
                    self.assertEqual(done.returncode, 75, done.stderr)
                    self.assertEqual(done.stderr.count("machine slept 423m during this run, the result is not a verdict, rerun"), 1)
                    self.assertNotIn("failed (exit", done.stderr)
                    run = list(harness.recorded_runs(runs))[-1]
                    self.assertEqual((run["seconds"], run["slept_seconds"], run["status"]), (290, 25380, "75"))
                    self.assertEqual(list(harness.recorded_rows(runs))[-1][1], 300)

    def test_an_idle_inhibitor_holds_no_slot_fds_and_stops_with_the_run(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            inhibitor = root / "systemd-inhibit"
            inhibitor.write_text('#!/bin/bash\nprintf "%s\\n" "$*" >"$CALLS"\n'
                                  'for fd in 5 6 7 8 9; do [[ ! -e /proc/$$/fd/$fd ]] || exit 9; done\n'
                                  'touch "$READY"\nexec sleep 30\n')
            inhibitor.chmod(0o755)
            actual = re.search(r"^idle_start\(\) \{\n.*?^\}", script, re.M | re.S)[0]
            code = actual + '\nidle_pid=""\nexec 9>"$LOCK"\nidle_start\npid=$idle_pid\n' + \
                'for ((i=0; i<100; i++)); do [[ ! -e "$READY" ]] || break; sleep 0.01; done\n' + \
                'test -e "$READY"\nidle_stop\n! kill -0 "$pid" 2>/dev/null\n'
            env = dict(os.environ, PATH=f"{tmp}:{os.environ['PATH']}", CALLS=str(root / "calls"),
                       READY=str(root / "ready"), LOCK=str(root / "lock"))
            run_bash(code, env)
            self.assertIn("--what=idle", (root / "calls").read_text())
            self.assertNotIn("--what=sleep", (root / "calls").read_text())
            self.assertIn("tail --pid=", (root / "calls").read_text())


CLEAN_KTLINT = ('import sys\n'
                'for task in [a for flag, a in zip(sys.argv, sys.argv[1:]) if flag == "--task"]:\n'
                '    print(f"> Task {task}")\n')


class VerifySummaryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name) / "repo"
        self.root.mkdir()
        self.env = {**os.environ, "GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_SYSTEM": "/dev/null",
                    "GIT_AUTHOR_NAME": "test", "GIT_AUTHOR_EMAIL": "test@example.invalid",
                    "GIT_COMMITTER_NAME": "test", "GIT_COMMITTER_EMAIL": "test@example.invalid",
                    "HARNESS_FAKE_LOG": str(Path(self.tmp.name) / "fake.log"),
                    "HARNESS_CALLS": str(Path(self.tmp.name) / "calls")}
        for name in ("VERIFY_COPY", "VERIFY_ROOT", "GIT_INDEX_FILE", "FRESENCE_BUILD_PARENT", "FRESENCE_VERIFY_STAMPS"):
            self.env.pop(name, None)
        self.git("init", "-q", "-b", "master")
        self.git("config", "core.hooksPath", "/dev/null")
        (self.root / "dev").mkdir()
        for name in ("verify", "build_digest.py", "verify_stamps.py", "verify_scope.py", "gradle_peak.py", "snapshot_store.py", "slow_test_ratchet.py", "impact_map.py", "impact_map_test.py", "test_shard.py"):
            copy_tool(name, self.root)
        (self.root / "dev/verify").symlink_to("../tools/test/verify")
        wrapper = self.root / "tools/build/gradle"
        wrapper.write_text('#!/bin/bash\n'
                           'if [[ $1 == --heavy-places ]]; then echo "${HARNESS_HERE:-0} ${HARNESS_SNAPSHOT_PLACES:-0}"; exit 0; fi\n'
                           '[[ -z ${HARNESS_PLACED:-} ]] || echo "first=${FRESENCE_OFFLOAD_FIRST:-} $*" >>"$HARNESS_PLACED"\n'
                           '[[ -z ${HARNESS_TREE_LOG:-} ]] || echo "tree=${FRESENCE_GRADLE_TREE:-unset} harness=${FRESENCE_GRADLE_HARNESS:-unset}" >>"$HARNESS_TREE_LOG"\n'
                           'if [[ -n $FRESENCE_OFFLOAD_ONLY ]]; then\n'
                           '  echo "side $*" >>"$HARNESS_CALLS"; sleep "${HARNESS_SIDE_SECONDS:-0}"; cat "$HARNESS_SIDE_LOG"\n'
                           '  printf "0\\tpc\\t1\\t0\\t0\\t0\\t0\\t-\\t0\\n" >>"$FRESENCE_BUILD_INFO"; exit "$HARNESS_SIDE_STATUS"\n'
                           'fi\n'
                           'echo "$*" >>"$HARNESS_CALLS"\n'
                           'if [[ -n ${HARNESS_LINGER:-} ]]; then\n'
                           '  cat "$HARNESS_FAKE_LOG"; sleep "$HARNESS_LINGER" & trap "kill $!; exit 143" TERM; wait $!\n'
                           '  printf "0\\tlocal\\t1\\t0\\t0\\t0\\t0\\t-\\t0\\n" >>"$FRESENCE_BUILD_INFO"; exit "$HARNESS_STATUS"\n'
                           'fi\n'
                           'sleep "${HARNESS_PLAIN_SECONDS:-0}"\ncat "$HARNESS_FAKE_LOG"\n'
                           'printf "0\\tlocal\\t1\\t0\\t0\\t0\\t0\\t-\\t0\\n" >>"$FRESENCE_BUILD_INFO"\n'
                           'exit "$HARNESS_STATUS"\n')
        wrapper.chmod(0o755)
        (self.root / ".gitignore").write_text("unsynced/\n")
        self.git("add", "-A")
        self.git("commit", "-qm", "fixture")

    def git(self, *args):
        return subprocess.run(["git", *args], cwd=self.root, env=self.env, check=True, capture_output=True, text=True)

    def verify(self, status, text, *args, env=None, all_batches=True):
        Path(self.env["HARNESS_FAKE_LOG"]).write_text(text)
        return subprocess.run([str(self.root / "tools/test/verify"), *(["--all"] if all_batches else []), *args,
                               "--", ":desktopApp:test", ":desktopApp:verifyRoborazziJvm"],
                              cwd=self.root, env={**self.env, "HARNESS_STATUS": str(status), **(env or {})}, capture_output=True, text=True,
                              timeout=20)

    def check_logs(self):
        return sorted((self.root / "unsynced/check/stamps").glob("*.log"))

    def commit_doc(self, name="docs/a.md"):
        (self.root / name).parent.mkdir(exist_ok=True)
        (self.root / name).write_text("text\n")
        self.git("add", name)
        self.git("commit", "-qm", "doc")
        return self.git("rev-parse", "HEAD").stdout.strip()

    def dev_verify(self, *args, env=None):
        return subprocess.run([str(self.root / "tools/test/verify"), *args], cwd=self.root, env={**self.env, **(env or {})},
                              capture_output=True, text=True, timeout=20)

    def requests(self):
        return sorted((self.root / "unsynced/check/submit").glob("*[0-9].json"))

    def queue_set(self, here, hosts):
        placed = Path(self.tmp.name) / "placed"
        Path(self.env["HARNESS_FAKE_LOG"]).write_text("")
        done = self.dev_verify("--", "-PnightlyTests=skip", ":core:test", ":screens:jvmTest",
                               env={"HARNESS_STATUS": "0", "HARNESS_HERE": str(here), "HARNESS_SNAPSHOT_PLACES": str(hosts),
                                    "HARNESS_PLACED": str(placed), "FRESENCE_OFFLOAD_FIRST": "1", "FRESENCE_VERIFY_IMPACT": "0"})
        self.assertEqual(done.returncode, 0, done.stderr)
        return sorted(placed.read_text().splitlines())

    def test_a_lane_that_pins_dev_gradle_to_its_worktree_does_not_pin_the_pool_builds(self):
        tree_log = Path(self.tmp.name) / "tree"
        done = self.verify(0, "BUILD SUCCESSFUL\n", env={"HARNESS_TREE_LOG": str(tree_log), "FRESENCE_GRADLE_TREE": "/lane/worktree",
                                                         "FRESENCE_GRADLE_HARNESS": "/lane/main"})
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(set(tree_log.read_text().splitlines()), {"tree=unset harness=unset"})

    def test_a_queue_set_splits_the_ui_suite_over_this_box_and_every_free_host(self):
        self.assertEqual(self.queue_set(1, 2), [
            "first= --continue -PnightlyTests=skip :core:test :screens:jvmTest -PtestShard=1/3:6,5,5",
            "first=1 --continue -PnightlyTests=skip :screens:jvmTest -PtestShard=2/3:6,5,5",
            "first=1 --continue -PnightlyTests=skip :screens:jvmTest -PtestShard=3/3:6,5,5"])

    def test_a_queue_set_with_no_place_here_keeps_every_shard_off_this_box_first(self):
        self.assertEqual(self.queue_set(0, 2), [
            "first=1 --continue -PnightlyTests=skip :core:test :screens:jvmTest -PtestShard=1/2",
            "first=1 --continue -PnightlyTests=skip :screens:jvmTest -PtestShard=2/2"])

    def test_a_submit_records_the_request_of_the_committed_paths_and_runs_nothing(self):
        sha = self.commit_doc()
        done = self.dev_verify("--submit", "docs/a.md", env={"FRESENCE_SUBMIT_RUN": "0"})
        self.assertEqual(done.returncode, 0, done.stderr)
        [request] = self.requests()
        data = json.loads(request.read_text())
        self.assertEqual((data["sha"], data["scope"], data["paths"]), (sha, "docs", ["docs/a.md"]))
        self.assertIn(data["id"], done.stderr)
        self.assertFalse(Path(self.env["HARNESS_CALLS"]).exists())
        self.assertEqual(list(request.parent.glob("*.result.json")), [])

    def test_a_submit_of_a_path_not_committed_is_refused_and_records_nothing(self):
        self.commit_doc()
        (self.root / "docs/a.md").write_text("edited\n")
        done = self.dev_verify("--submit", "docs/a.md", env={"FRESENCE_SUBMIT_RUN": "0"})
        self.assertEqual(done.returncode, 2, done.stderr)
        self.assertEqual(self.requests(), [])

    def test_a_submit_records_its_scope_without_preparing_a_second_presubmit(self):
        source = "client/ui/screens/src/commonMain/kotlin/Feature.kt"
        (self.root / source).parent.mkdir(parents=True)
        (self.root / source).write_text("class Feature\n")
        self.git("add", source)
        self.git("commit", "-qm", "feature")
        done = self.dev_verify("--submit", source, env={"FRESENCE_SUBMIT_RUN": "0", "HARNESS_STATUS": "0"})
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(json.loads(self.requests()[0].read_text())["paths"], [source])
        self.assertFalse((self.root / "unsynced/wt").exists())

    def test_scoped_runs_from_new_lanes_share_only_idle_pool_trees(self):
        main = self.root
        pool = main / "unsynced/wt"
        pool.mkdir(parents=True)
        with (pool / "verify-pool-0.lock").open("w") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            for lane in ("one", "two"):
                self.root = main.parent / lane
                subprocess.run(["git", "worktree", "add", "--detach", str(self.root)], env=self.env, cwd=main,
                               check=True, capture_output=True)
                done = self.scoped()
                self.assertEqual(done.returncode, 0, done.stderr)
                self.assertIn(f"worktree {pool}/verify-pool-1\n", done.stderr)
                self.assertFalse((self.root / "unsynced/wt").exists())

    def test_the_presubmit_of_a_request_writes_its_result_and_a_moved_head_is_stale(self):
        sha = self.commit_doc()
        self.dev_verify("--submit", "docs/a.md", env={"FRESENCE_SUBMIT_RUN": "0"})
        [request] = self.requests()
        request_id = json.loads(request.read_text())["id"]
        self.assertEqual(self.dev_verify("--submit-run", request_id, sha, "docs/a.md").returncode, 0)
        result = request.with_name(f"{request_id}.result.json")
        self.assertEqual(json.loads(result.read_text())["verdict"], "green")
        self.assertEqual(self.dev_verify("--submit-run", request_id, "0" * 40, "docs/a.md").returncode, 0)
        self.assertEqual(json.loads(result.read_text())["verdict"], "stale")

    def test_the_check_log_ends_with_the_wall_time_of_each_step(self):
        done = self.verify(0, "")
        self.assertEqual(done.returncode, 0, done.stderr)
        last = self.check_logs()[0].read_text().splitlines()[-1]
        self.assertRegex(last, r"^tools/test/verify: phases scope \d+\.\ds, pool \d+\.\ds, copy \d+\.\ds, stamps \d+\.\ds, "
                               r"plain \d+\.\ds \(queued 0s\), roborazzi \d+\.\ds \(queued 0s\), report \d+\.\ds, finish \d+\.\ds$")
        self.assertNotIn("phases", done.stderr)

    def test_a_run_on_an_offload_host_prints_its_phases_for_the_senders_log(self):
        done = self.verify(0, "", "--at", "HEAD", env={"FRESENCE_BUILD_PARENT": "20261126T000000Z-1"})
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertRegex(done.stderr, r"(?m)^tools/test/verify: phases scope .*, plain .*, finish \d+\.\ds$")

    def test_a_reused_verdict_adds_no_phases_to_the_log_it_reuses(self):
        self.assertEqual(self.verify(0, "", all_batches=False).returncode, 0)
        before = self.check_logs()[0].read_text()
        done = self.verify(0, "", all_batches=False)
        self.assertIn("not building again", done.stderr)
        self.assertEqual(self.check_logs()[0].read_text(), before)
        self.assertEqual(len(self.check_logs()), 1)

    def side(self, plain_status, side_status, side_log, plain_log="> Task :desktopApp:test\n", **env):
        Path(self.tmp.name, "side.log").write_text(side_log)
        done = self.verify(plain_status, plain_log, all_batches=False,
                           env={"HARNESS_SNAPSHOT_PLACES": "1", "HARNESS_SIDE_STATUS": str(side_status),
                                "HARNESS_SIDE_LOG": str(Path(self.tmp.name, "side.log")), **env})
        stamp = json.loads(next((self.root / "unsynced/check/stamps").glob("*.json")).read_text())
        return done, stamp, Path(self.env["HARNESS_CALLS"]).read_text().splitlines()

    def test_roborazzi_runs_beside_the_main_batch_on_a_snapshot_host(self):
        done, stamp, calls = self.side(0, 0, "> Task :desktopApp:verifyRoborazziJvm\n")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(sorted(calls), ["--continue :desktopApp:test", "side --continue :desktopApp:verifyRoborazziJvm"])
        self.assertEqual(stamp["results"], {":desktopApp:test": "pass", ":desktopApp:verifyRoborazziJvm": "pass"})
        self.assertRegex(self.check_logs()[0].read_text().splitlines()[-1], r", plain \d+\.\ds, roborazzi-beside \d+\.\ds \(queued 0s\), report ")

    def test_a_red_roborazzi_beside_a_green_main_batch_fails_the_run(self):
        done, stamp, _ = self.side(0, 1, "> Task :desktopApp:verifyRoborazziJvm FAILED\n")
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertEqual(stamp["results"], {":desktopApp:test": "pass", ":desktopApp:verifyRoborazziJvm": "fail"})
        self.assertNotIn("skipped", stamp)

    def test_a_red_main_batch_stops_a_roborazzi_still_running_and_skips_it(self):
        done, stamp, _ = self.side(1, 0, "> Task :desktopApp:verifyRoborazziJvm\n", "> Task :desktopApp:test FAILED\n",
                                   HARNESS_SIDE_SECONDS="10")
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn("roborazzi batch stopped: an earlier batch failed", done.stderr)
        self.assertEqual(stamp["skipped"], [":desktopApp:verifyRoborazziJvm"])
        self.assertEqual(stamp["results"], {":desktopApp:test": "fail"})

    def test_a_red_main_batch_keeps_the_verdict_of_a_roborazzi_already_done(self):
        done, stamp, _ = self.side(1, 0, "> Task :desktopApp:verifyRoborazziJvm\n", "> Task :desktopApp:test FAILED\n",
                                   HARNESS_PLAIN_SECONDS="1")
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertEqual(stamp["results"], {":desktopApp:test": "fail", ":desktopApp:verifyRoborazziJvm": "pass"})
        self.assertNotIn("skipped", stamp)

    def test_roborazzi_no_host_took_runs_after_the_main_batch_here(self):
        done, stamp, calls = self.side(0, 69, "tools/build/gradle: no offload host took the run in 120s\n")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn("no snapshot host took the roborazzi batch", done.stderr)
        self.assertEqual([c for c in calls if not c.startswith("side")],
                         ["--continue :desktopApp:test", "--continue :desktopApp:verifyRoborazziJvm"])
        self.assertEqual(stamp["status"], 0)

    def test_verify_preserves_suspend_as_a_non_verdict_even_with_all_batches_requested(self):
        text = "MediaFlickerTest > scene FAILED\n    java.lang.AssertionError: test_timeout\n> Task :desktopApp:test FAILED\n"
        done = self.verify(75, text)
        self.assertEqual(done.returncode, 75, done.stderr)
        self.assertIn("no verdict (machine slept), rerun", done.stderr)
        self.assertNotIn("failed (exit", done.stderr)
        stamp = json.loads(next((self.root / "unsynced/check/stamps").glob("*.json")).read_text())
        self.assertEqual((stamp["status"], stamp["reusable"], stamp["results"]), (75, False, {}))
        self.assertEqual(len(Path(self.env["HARNESS_CALLS"]).read_text().splitlines()), 1)

    def test_an_offloaded_verify_whose_root_has_no_working_tree_reaches_a_verdict(self):
        (self.root / "tools/build/gradle_peak.py").unlink()
        done = self.verify(0, "", "--at", "HEAD")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertNotIn("can't open file", done.stderr)

    def scoped(self, *args, also=(), red=("RoomSwipeTest", "UiViewModelTest"), log="", env=None, status=0):
        for name in ("impact_map.py", "slow_test_ratchet.py", "test_shard.py"):
            copy_tool(name, self.root)
        (self.root / "tools/test/ktlint_check.py").write_text(CLEAN_KTLINT)
        source = self.root / "client/ui/screens/src/commonMain/kotlin/Feature.kt"
        source.parent.mkdir(parents=True)
        source.write_text("class Feature\n")
        first_red = self.git("rev-parse", "HEAD").stdout.strip()
        record = self.root / "unsynced/check/master/red.json"
        record.parent.mkdir(parents=True)
        record.write_text(json.dumps({"opened": 1.0, "first_red": first_red, "entries": [
            {"check": name if name.startswith(":") else f":screens:jvmTest {name}.case", "kind": "test", "line": "boom", "first_red": first_red} for name in red]}))
        Path(self.env["HARNESS_FAKE_LOG"]).write_text(log)
        return subprocess.run([str(self.root / "tools/test/verify"), *args, "client/ui/screens/src/commonMain/kotlin/Feature.kt", *also],
                              cwd=self.root, env={**self.env, "HARNESS_STATUS": str(status), "FRESENCE_VERIFY_IMPACT": "0", **(env or {})},
                              capture_output=True, text=True, timeout=30)

    DETEKT_RED = "> Task :screens:detekt FAILED\ne: client/ui/screens/Feature.kt:1:1 The function is too complex\n\n"

    def test_a_static_check_that_fails_stops_the_batch_before_its_tests_end(self):
        started = time.monotonic()
        done = self.scoped(log=self.DETEKT_RED + "> Task :screens:jvmTest\n", status=1, env={"HARNESS_LINGER": "25", "FRESENCE_STATIC_RED_GRACE": "1"})
        self.assertLess(time.monotonic() - started, 15, done.stderr)
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn(":screens:detekt failed, the rest of the plain batch was stopped", done.stderr)
        self.assertIn("The function is too complex", done.stderr)
        stamp = json.loads(self.check_logs()[0].with_suffix(".json").read_text())
        self.assertEqual(stamp["results"].get(":screens:detekt"), "fail")
        self.assertNotIn(":screens:jvmTest", stamp["results"])
        self.assertEqual(stamp["status"], 1)

    def test_a_static_check_red_on_master_does_not_stop_the_batch(self):
        started = time.monotonic()
        done = self.scoped(log=self.DETEKT_RED, status=1, red=(":screens:detekt client/ui/screens/Feature.kt",),
                           env={"HARNESS_LINGER": "4", "FRESENCE_STATIC_RED_GRACE": "1"})
        self.assertNotIn("was stopped", done.stderr)
        self.assertGreaterEqual(time.monotonic() - started, 4, done.stderr)

    def test_a_failed_test_task_does_not_stop_the_batch(self):
        started = time.monotonic()
        done = self.scoped(log="> Task :screens:jvmTest FAILED\n", status=1, env={"HARNESS_LINGER": "4", "FRESENCE_STATIC_RED_GRACE": "1"})
        self.assertNotIn("was stopped", done.stderr)
        self.assertGreaterEqual(time.monotonic() - started, 4, done.stderr)

    def test_all_runs_the_batch_to_its_end_after_a_static_check_failed(self):
        started = time.monotonic()
        done = self.scoped("--all", log=self.DETEKT_RED, status=1, env={"HARNESS_LINGER": "4", "FRESENCE_STATIC_RED_GRACE": "1"})
        self.assertNotIn("was stopped", done.stderr)
        self.assertGreaterEqual(time.monotonic() - started, 4, done.stderr)

    def test_a_scoped_run_leaves_out_the_classes_red_on_master_and_says_so(self):
        done = self.scoped()
        self.assertEqual(done.returncode, 0, done.stderr)
        calls = Path(self.env["HARNESS_CALLS"]).read_text()
        self.assertIn("-PskipTests=RoomSwipeTest,UiViewModelTest", calls)
        self.assertIn("2 test classes red on master are left out of this run: RoomSwipeTest UiViewModelTest", done.stderr)
        self.assertRegex(done.stderr, r"left out, red on master: RoomSwipeTest UiViewModelTest; passed in ")

    def test_rejected_compose_class_never_queues_a_scoped_build(self):
        test = "client/ui/screens/src/jvmTest/kotlin/ExtraTest.kt"
        (self.root / test).parent.mkdir(parents=True)
        (self.root / test).write_text("class ExtraTest { @Test fun extra() = runComposeUiTest {} }")
        done = self.scoped(also=[test])
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn("rule=compose_class_count_grew", done.stderr)
        self.assertFalse(Path(self.env["HARNESS_CALLS"]).exists())
        stamp = json.loads(self.check_logs()[0].with_suffix(".json").read_text())
        self.assertIn(":screens:jvmTest", stamp["skipped"])
        self.assertEqual(stamp["results"], {})
        self.assertFalse(stamp["reusable"])  # Amending the Slow-Test trailer leaves the tree unchanged.

    def test_all_still_runs_after_a_compose_class_violation(self):
        test = "client/ui/screens/src/jvmTest/kotlin/ExtraTest.kt"
        (self.root / test).parent.mkdir(parents=True)
        (self.root / test).write_text("class ExtraTest { @Test fun extra() = runComposeUiTest {} }")
        done = self.scoped("--all", also=[test])
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn(":screens:jvmTest", Path(self.env["HARNESS_CALLS"]).read_text())

    def test_all_leaves_out_the_classes_red_on_master_while_no_input_moved(self):
        done = self.scoped("--all")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn("-PskipTests=RoomSwipeTest,UiViewModelTest", Path(self.env["HARNESS_CALLS"]).read_text())
        self.assertIn("2 test classes red on master are left out of this run", done.stderr)

    def test_a_run_that_names_its_tasks_runs_the_classes_red_on_master(self):
        done = self.scoped("--", ":screens:jvmTest")
        self.assertNotIn("skipTests", Path(self.env["HARNESS_CALLS"]).read_text())
        self.assertNotIn("left out", done.stderr)

    def test_a_class_whose_test_file_the_run_changes_is_not_left_out(self):
        test = self.root / "client/ui/screens/src/jvmTest/kotlin/RoomSwipeTest.kt"
        test.parent.mkdir(parents=True)
        test.write_text("class RoomSwipeTest\n")
        done = self.scoped(also=["client/ui/screens/src/jvmTest/kotlin/RoomSwipeTest.kt"])
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn("-PskipTests=UiViewModelTest ", Path(self.env["HARNESS_CALLS"]).read_text() + " ")

    def test_verify_summary_prints_one_command_covering_all_snapshot_diffs(self):
        text = "\n".join(f"{name} > scene FAILED\n    java.lang.AssertionError: Roborazzi: {name}/scene.png is changed.\n"
                         for name in ("StickerTest", "DayStorySnapshotTest")) + "> Task :desktopApp:test FAILED\n"
        done = self.verify(1, text)
        self.assertEqual(done.returncode, 1, done.stderr)
        command = "tools/build/gradle :desktopApp:recordRoborazziJvm --tests '*.DayStorySnapshotTest' --tests '*.StickerTest'"
        self.assertEqual(done.stderr.count(command), 1, done.stderr)
        self.assertIn("then run tools/test/verify once", done.stderr)


class MemoryCapTest(unittest.TestCase):
    """tools/build/gradle run() and finish() with a fake systemd-run, systemctl and gradlew."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.bin, self.work, self.log, self.slice = root / "bin", root / "work", root / "run.log", root / "agents.slice"
        self.bin.mkdir()
        self.work.mkdir()
        self.fake("systemd-run", '[[ -n "$FAKE_NO_SYSTEMD" && "$*" == *" true" ]] && exit 1\n'
                  'echo "$*" >>"$FAKE_CALLS/systemd-run"\n'
                  'while [[ "${1:-}" == -* ]]; do case "$1" in -p) shift 2;; *) shift;; esac; done\nexec "$@"\n')
        self.fake("systemctl", 'echo "$*" >>"$FAKE_CALLS/systemctl"\n[[ "$2" == show ]] && echo "$FAKE_RESULT"\nexit 0\n')
        (self.work / "gradlew").write_text('#!/bin/bash\necho building\necho "$*" >"$FAKE_CALLS/gradlew-args"\nexit "$FAKE_STATUS"\n')
        (self.work / "gradlew").chmod(0o755)

    def fake(self, name, body):
        path = self.bin / name
        path.write_text("#!/bin/bash\n" + body)
        path.chmod(0o755)

    def build(self, status, result="success", no_systemd=False, swap_kb=0, local_flags="()", args=":screens:jvmTest"):
        homes = re.search(r"^daemon_homes\(\) \{\n.*?^\}", script, re.M | re.S)[0].replace(
            "/sys/fs/cgroup/user.slice/user-$UID.slice/user@$UID.service/agents.slice", str(self.slice))
        meminfo = Path(self.tmp.name) / "meminfo"
        meminfo.write_text(f"MemTotal: 33000000 kB\nSwapTotal: {swap_kb} kB\n")
        env = dict(os.environ, PATH=f"{self.bin}:{os.environ['PATH']}", FAKE_CALLS=str(self.work), FAKE_STATUS=str(status),
                   FAKE_RESULT=result, FAKE_NO_SYSTEMD="1" if no_systemd else "")
        code = (f'RUN_ID=T-1 log="{self.log}" run_log="{self.log}" quiet=false ran_on=box slot_waited=0 memory_waited=0 dir_waited=0\n'
                f'MEMORY_MAX=10G MEMORY_SWAP_MAX=2G MEMINFO="{meminfo}" scope_memory_max="" ROOT=/nonexistent HARNESS={INIT_HARNESS} scope_n=0 scope_unit="" oom_killed=0\n'
                'peak_stop() { :; }; record_run() { :; }; reuse_store() { :; }\n'
                f'{homes}\ncap_scope\ncd "{self.work}"\nstatus=0\nlocal_flags={local_flags}\nrun {args}\nfinish "$status"\n')
        done = run_bash(code, env)
        calls = {name: (self.work / name).read_text() if (self.work / name).exists() else ""
                 for name in ("systemd-run", "systemctl")}
        return done.stderr.strip().splitlines(), self.log.read_text().splitlines(), calls

    def test_every_run_gets_the_init_script_so_the_cache_key_is_one(self):
        init = "-I /var/tmp/fresence-gradle-harness/skip-tests.init.gradle"
        self.build(0, args="-Dfresence.skipTests=RoomSwipeTest :screens:jvmTest")
        passed = (self.work / "gradlew-args").read_text().strip()
        listed = re.fullmatch(rf"{init} -Dfresence.skipTests=@(\S+) :screens:jvmTest", passed)
        self.assertEqual(Path(listed[1]).read_text(), "RoomSwipeTest")
        self.build(0)
        self.assertEqual((self.work / "gradlew-args").read_text().strip(), f"{init} :screens:jvmTest")

    def gradlew_args(self):
        return " ".join(build_digest.unfiled((self.work / "gradlew-args").read_text().split()))

    def test_tests_filters_become_a_system_property_per_task(self):
        init = "-I /var/tmp/fresence-gradle-harness/skip-tests.init.gradle"
        self.build(0, args="--continue :screens:jvmTest --tests '*CardPhaseTest*' --tests=*B* :core:test --tests '*C*' -PnoRetry")
        self.assertEqual(self.gradlew_args(),
                         f"{init} --continue :screens:jvmTest :core:test -PnoRetry -Dfresence.tests=:screens:jvmTest=*CardPhaseTest*,*B*;:core:test=*C*")

    def test_a_roborazzi_tests_filter_reaches_the_test_task_the_suite_runs_in(self):
        init = "-I /var/tmp/fresence-gradle-harness/skip-tests.init.gradle"
        self.build(0, args=":desktopApp:recordRoborazziJvm --tests '*RoomsHomeSnapshotTest*'")
        self.assertEqual(self.gradlew_args(),
                         f"{init} :desktopApp:recordRoborazziJvm -Dfresence.tests=:desktopApp:test=*RoomsHomeSnapshotTest*")

    def test_a_tests_filter_without_a_task_before_it_or_with_a_comma_stays_native(self):
        init = "-I /var/tmp/fresence-gradle-harness/skip-tests.init.gradle"
        self.build(0, args="--tests '*A*' :screens:jvmTest")
        self.assertEqual(self.gradlew_args(), f"{init} --tests *A* :screens:jvmTest")
        self.build(0, args="-x :screens:ktlintCheck :screens:jvmTest --tests 'a,b'")
        self.assertEqual(self.gradlew_args(), f"{init} -x :screens:ktlintCheck :screens:jvmTest --tests a,b")

    def test_a_scope_the_kernel_stopped_is_named_in_the_log_and_the_summary(self):
        err, log, calls = self.build(143, result="oom-kill")
        line = next(item for item in err if "memory cap" in item)
        self.assertRegex(line, r"^tools/build/gradle: the build passed its memory cap \(MemoryMax=12G, swap 0 GB total\) "
                               r"and the kernel stopped it \(oom-kill\)$")
        self.assertIn(line, log)
        self.assertLess(err.index(line), len(err) - 1)
        self.assertIn("failed (exit 143, killed at the memory cap) in", err[-1])
        self.assertIn("--unit=fresence-gradle-T-1-1 ", calls["systemd-run"])
        self.assertIn("reset-failed fresence-gradle-T-1-1.scope", calls["systemctl"])

    def test_a_box_without_swap_gives_the_scope_the_swap_allowance_as_ram(self):
        err, _, calls = self.build(143, result="oom-kill")
        self.assertIn("-p MemoryMax=12G -p MemorySwapMax=2G", calls["systemd-run"])
        self.assertIn("(MemoryMax=12G, swap 0 GB total)", next(item for item in err if "memory cap" in item))

    def test_a_broken_x_display_of_the_desktop_does_not_reach_a_test_run(self):
        (self.work / "gradlew").write_text('#!/bin/bash\necho "${DISPLAY-none}" >"$FAKE_CALLS/display"\n')
        with mock.patch.dict(os.environ, DISPLAY=":0"):
            for args, display in ((":screens:jvmTest", "none"), (":core:test", "none"),
                                  (":desktopApp:recordRoborazziJvm", "none"), (":desktopApp:run", ":0")):
                self.build(0, args=args)
                self.assertEqual((self.work / "display").read_text().strip(), display, args)

    def test_a_box_with_swap_keeps_the_ram_cap(self):
        err, _, calls = self.build(143, result="oom-kill", swap_kb=4 * 1048576)
        self.assertIn("-p MemoryMax=10G -p MemorySwapMax=2G", calls["systemd-run"])
        self.assertIn("(MemoryMax=10G, swap 4 GB total)", next(item for item in err if "memory cap" in item))

    def test_sizes_the_cap_cannot_add_stay_as_set(self):
        out = run_bash('MEMINFO="$1"; MEMORY_SWAP_MAX=2G; for max in 512M 1500M 8T 10; do MEMORY_MAX=$max; memory_cap; done',
                       dict(os.environ), self.meminfo(0)).stdout.split()
        self.assertEqual(out, ["2560M", "3548M", "8T", "10"])

    def meminfo(self, swap_kb):
        path = Path(self.tmp.name) / "meminfo-sizes"
        path.write_text(f"SwapTotal: {swap_kb} kB\n")
        return str(path)

    def test_an_ordinary_failure_prints_no_memory_line_and_resets_nothing(self):
        err, log, calls = self.build(1)
        self.assertFalse([item for item in err + log if "memory cap" in item])
        self.assertIn("failed (exit 1) in", err[-1])
        self.assertNotIn("reset-failed", calls["systemctl"])

    def reused_daemon_build(self, daemon_pid, lost_pid, result):
        """A run whose client reports daemon lost_pid as gone while the scope of an earlier run holds daemon_pid and ended with result."""
        scope = self.slice / "fresence-gradle-OLD-1.scope"
        scope.mkdir(parents=True)
        (scope / "cgroup.procs").write_text(f"41\n{daemon_pid}\n")
        self.fake("systemctl", 'echo "$*" >>"$FAKE_CALLS/systemctl"\n'
                  f'[[ "$2" == show ]] && {{ [[ "${{*: -1}}" == {scope.name} ]] && echo {result} || echo success; }}\nexit 0\n')
        (self.work / "gradlew").write_text(f'#!/bin/bash\necho "Daemon pid: {lost_pid}"\n'
                                           'echo "Gradle build daemon disappeared unexpectedly (it may have been killed or may have crashed)"\nexit 1\n')
        return self.build(1)

    def test_a_kill_in_the_scope_of_the_run_whose_daemon_was_reused_is_named_as_an_oom_kill(self):
        err, log, calls = self.reused_daemon_build(2698591, 2698591, "oom-kill")
        line = next(item for item in err if "memory cap" in item)
        self.assertRegex(line, r"^tools/build/gradle: the build passed its memory cap \(MemoryMax=12G, swap 0 GB total, "
                               r"in fresence-gradle-OLD-1\.scope of the earlier run whose daemon it reused\) and the kernel stopped it \(oom-kill\)$")
        self.assertIn(line, log)
        self.assertIn("failed (exit 1, killed at the memory cap) in", err[-1])
        self.assertIn("reset-failed fresence-gradle-OLD-1.scope", calls["systemctl"])

    def test_a_daemon_lost_without_a_kill_in_its_scope_is_not_named_as_one(self):
        for name, (daemon, lost, result) in {"scope-not-killed": (7, 7, "success"), "another-daemon": (7, 8, "oom-kill")}.items():
            with self.subTest(name):
                shutil.rmtree(self.slice, ignore_errors=True)
                self.log.unlink(missing_ok=True)
                err, log, calls = self.reused_daemon_build(daemon, lost, result)
                self.assertFalse([item for item in err + log if "memory cap" in item])
                self.assertNotIn("reset-failed", calls["systemctl"])

    def test_a_failed_run_that_never_built_here_still_prints_its_summary(self):
        code = (f'set -u; RUN_ID=T-1 run_log="{self.log}" quiet=false ran_on=joinedpc slot_waited=0 memory_waited=0 dir_waited=0 ROOT=/nonexistent HARNESS=/nonexistent\n'
                'peak_stop() { :; }; record_run() { :; }; reuse_store() { :; }\nfinish 1\n')
        self.log.write_text("")
        err = run_bash(code, dict(os.environ)).stderr.strip().splitlines()
        self.assertFalse([item for item in err if "unbound variable" in item], err)
        self.assertIn("tools/build/gradle: failed (exit 1) in", err[-1])

    def test_a_local_run_after_a_lost_offload_goes_offline(self):
        self.build(0, local_flags="(--offline)")
        self.assertEqual(self.gradlew_args(), "--offline -I /var/tmp/fresence-gradle-harness/skip-tests.init.gradle :screens:jvmTest")

    def test_a_local_run_with_no_lost_offload_stays_online(self):
        self.build(0)
        self.assertEqual(self.gradlew_args(), "-I /var/tmp/fresence-gradle-harness/skip-tests.init.gradle :screens:jvmTest")

    def test_the_offload_loop_makes_the_local_fallback_offline(self):
        loop = re.search(r"^offload_runs\(\) \{\n.*?^\}", script, re.M | re.S)[0]
        self.assertRegex(loop, r"local_flags=\(--offline\)\n\s+mark_offload_lost")

    def test_a_passing_build_asks_nobody(self):
        _, _, calls = self.build(0)
        self.assertEqual(calls["systemctl"], "")

    def test_without_systemd_run_the_build_runs_bare_and_nothing_is_checked(self):
        err, _, calls = self.build(143, result="oom-kill", no_systemd=True)
        self.assertEqual(calls["systemctl"], "")
        self.assertIn("failed (exit 143) in", err[-1])


class ProbeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.locks = Path(self.tmp.name)

    BANNER = "Connection timed out during banner exchange\nConnection to UNKNOWN port 65535 timed out\n"

    def probes(self, host_up, repeats=3, down_age=None, first_fails=False, down_text="old\n"):
        if down_age is not None:
            marker = self.locks / "offload-down-pc"
            marker.write_text(down_text)
            os.utime(marker, (time.time() - down_age, time.time() - down_age))
        answer = "true" if host_up else "echo refused >&2; false"
        if first_fails:
            answer = 'if [[ $(wc -l <"$LOCKS/probes") -le 1 ]]; then echo banner timeout >&2; false; else true; fi'
        code = (f'on_host() {{ echo probe >>"$LOCKS/probes"; {answer}; }}\n'
                'offload_log() { :; }; offload_flat() { echo "$1"; }\nOFFLOAD_HOST=pc\n'
                f'for _ in $(seq {repeats}); do offload_reachable || true; done')
        run_bash(code, dict(os.environ, LOCKS=self.tmp.name))
        probes = self.locks / "probes"
        return probes.read_text().count("probe") if probes.exists() else 0

    def test_a_host_that_failed_the_probe_is_not_probed_again_in_a_burst(self):
        self.assertEqual(self.probes(host_up=False), 2)

    def test_one_banner_timeout_does_not_mark_a_host_down_for_ten_minutes(self):
        self.assertEqual(self.probes(host_up=True, repeats=1, first_fails=True), 2)
        self.assertFalse((self.locks / "offload-down-pc").exists())

    def test_a_host_failing_both_probes_is_marked_down(self):
        self.probes(host_up=False, repeats=1)
        self.assertIn("refused", (self.locks / "offload-down-pc").read_text())

    def test_a_host_down_for_less_than_ten_minutes_is_not_probed(self):
        self.assertEqual(self.probes(host_up=True, repeats=1, down_age=500), 0)

    def test_a_host_down_for_more_than_ten_minutes_is_probed_again(self):
        self.assertEqual(self.probes(host_up=True, repeats=1, down_age=700), 1)

    def test_a_banner_timeout_is_probed_again_after_a_minute_not_ten(self):
        self.assertEqual(self.probes(host_up=True, repeats=1, down_age=70, down_text=self.BANNER), 1)

    def test_a_banner_timeout_is_not_probed_again_within_half_a_minute(self):
        self.assertEqual(self.probes(host_up=True, repeats=1, down_age=20, down_text=self.BANNER), 0)

    def test_a_refused_connection_stays_parked_for_ten_minutes(self):
        self.assertEqual(self.probes(host_up=True, repeats=1, down_age=300, down_text="Connection refused\n"), 0)

    def test_a_key_rejection_stays_parked_for_ten_minutes(self):
        self.assertEqual(self.probes(host_up=True, repeats=1, down_age=300, down_text=self.BANNER + "Permission denied (publickey).\n"), 0)
    def test_a_host_that_answered_is_probed_once_for_a_burst_of_dispatches(self):
        self.assertEqual(self.probes(host_up=True), 1)


class OpportunisticHostTest(unittest.TestCase):
    """A host marked "# opportunistic" in the ssh config is a PC its user switches off: a lane never waits on it."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.locks = Path(self.tmp.name, "locks")
        self.locks.mkdir()
        self.config = Path(self.tmp.name, "config")
        self.config.write_text("Host joinedpc\n  # opportunistic\n  HostName 192.168.1.9\nHost laptop\n  HostName 192.168.1.10\n")
        self.events = Path(self.tmp.name, "events")

    def bash(self, code, host="joinedpc"):
        script = (f'OFFLOAD_SSH_CONFIG="{self.config}" LOCKS="{self.locks}" OFFLOAD_HOST={host} OFFLOAD_UP_TRUST_SECONDS=30\n'
                  f'offload_log() {{ echo "$*" >>"{self.events}"; }}; offload_flat() {{ echo "$1"; }}\n' + code)
        started = time.monotonic()
        result = run_bash(script, environ_without_fresence(), check=False)
        return result, time.monotonic() - started

    def settled(self, name, present=True):
        marker = self.locks / name
        deadline = time.monotonic() + 5
        while marker.exists() != present and time.monotonic() < deadline:
            time.sleep(0.05)
        return marker.exists() == present

    def logged(self):
        return self.events.read_text() if self.events.exists() else ""

    def test_a_down_host_costs_a_lane_no_probe_wait(self):
        result, seconds = self.bash('on_host() { sleep 3; echo "banner exchange" >&2; return 255; }\nfor _ in 1 2 3; do offload_reachable || echo refused; done')
        self.assertEqual(result.stdout.split(), ["refused"] * 3)
        self.assertLess(seconds, 1.5)

    def test_the_background_probe_marks_a_dead_host_down_once_without_a_failure_event(self):
        self.bash('on_host() { echo "Connection timed out during banner exchange" >&2; return 255; }\noffload_reachable || true')
        self.assertTrue(self.settled("offload-down-joinedpc"))
        self.bash('on_host() { return 255; }\nOFFLOAD_OPPORTUNISTIC_PROBE_GAP_SECONDS=0; offload_reachable || true')
        time.sleep(0.5)
        self.assertEqual(self.logged().count("offload_opportunistic_down host=joinedpc"), 1)
        self.assertNotIn("offload_host_down", self.logged())
        self.assertFalse((self.locks / "offload-failed-joinedpc").exists())

    def test_a_host_that_woke_is_taken_after_one_background_probe_and_the_down_streak_ends(self):
        (self.locks / "offload-down-joinedpc").write_text("Connection timed out during banner exchange\n")
        self.bash('on_host() { return 0; }\noffload_reachable || true')
        self.assertTrue(self.settled("offload-down-joinedpc", present=False))
        result, _ = self.bash("offload_reachable && echo reachable")
        self.assertEqual(result.stdout.strip(), "reachable")
        self.assertIn("offload_opportunistic_up host=joinedpc", self.logged())

    def test_the_probe_is_not_repeated_inside_its_gap(self):
        self.bash('on_host() { echo probe >>"$LOCKS/probes"; return 255; }\nfor _ in 1 2 3 4; do offload_reachable || true; done')
        self.assertTrue(self.settled("offload-down-joinedpc"))
        self.assertEqual((self.locks / "probes").read_text().count("probe"), 1)

    def test_the_probe_does_not_keep_the_slot_lock_of_the_caller(self):
        slot = self.locks / "slot"
        result, _ = self.bash('on_host() { : >"$LOCKS/probing"; for _ in $(seq 400); do [[ -e "$LOCKS/release" ]] && break; sleep 0.05; done; return 255; }\n'
                              f'exec 9>"{slot}"; flock -n 9; offload_reachable || true; exec 9>&-\n'
                              'for _ in $(seq 100); do [[ -e "$LOCKS/probing" ]] && break; sleep 0.05; done\n'
                              f'flock -n "{slot}" true && echo free; : >"$LOCKS/release"')
        self.assertEqual(result.stdout.strip(), "free")

    def test_a_host_without_the_mark_is_still_probed_by_the_lane(self):
        self.bash('on_host() { echo probe >>"$LOCKS/probes"; return 255; }\noffload_reachable || true', host="laptop")
        self.assertEqual((self.locks / "probes").read_text().count("probe"), 2)

    def test_a_run_lost_because_the_pc_went_off_is_not_a_failed_host(self):
        result, _ = self.bash('on_host() { return 255; }\nrun_log=/dev/null\nmark_offload_lost "the push or ssh to it failed"')
        self.assertFalse((self.locks / "offload-failed-joinedpc").exists())
        self.assertTrue((self.locks / "offload-down-joinedpc").exists())
        self.assertIn("joinedpc is gone", result.stderr)
        self.assertNotIn("offload_run_lost", self.logged())

    def test_a_run_lost_on_a_pc_that_answers_still_counts_as_a_failure(self):
        self.bash('on_host() { return 0; }\nrun_log=/dev/null\nmark_offload_lost "no output for 300 s before the first task"')
        self.assertTrue((self.locks / "offload-failed-joinedpc").exists())
        self.assertIn("offload_run_lost host=joinedpc", self.logged())

    def test_a_silent_run_on_a_pc_that_went_off_moves_on_at_once(self):
        code = ('timeout() { sleep 0.2; }; push_tree() { echo c0ffee; }; snapshot_run() { return 1; }; host_script() { :; }; pull_results() { :; }\n'
                'on_host() { [[ "$1" == true ]] && return 255; sleep 20; }\n'
                'OFFLOAD_UNREACHED=70 OFFLOAD_START_STALL_SECONDS=100 OFFLOAD_STALL_SECONDS=100 OFFLOAD_OPPORTUNISTIC_SILENCE_SECONDS=1\n'
                'quiet=false run_log="$LOCKS/run.log" offload_failure=""; : >"$run_log"\n'
                'status=0; run_offloaded :core:test || status=$?\n'
                'echo "status=$status failure=$offload_failure gone=$offload_gone"')
        result, seconds = self.bash(code)
        self.assertEqual(result.stdout.splitlines()[-1], "status=70 failure=the host stopped answering gone=true")
        self.assertLess(seconds, 8)


class InfraRetryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.log = Path(self.tmp.name, "run.log")

    def retry(self, text, status=1, main="/main", twice=False, host="", killed="oom_killed=0"):
        self.log.write_text(text)
        code = (f'run_log="{self.log}" OFFLOAD_MAIN="{main}" SNAPSHOT_PROBE="" {killed} offload={"true" if host else "false"} OFFLOAD_HOST={host or "x"}\n'
                'offload_log() { echo "event=$*" >&2; }\n'
                f'infra_retry {status} && echo retry || echo none\n' + ('infra_retry 1 && echo retry || echo none\n' if twice else '') +
                'echo "avoid=$infra_avoid_host" >&2\necho "cause=$infra_retried"')
        result = run_bash(code, dict(os.environ))
        self.events = [line for line in result.stderr.splitlines() if line.startswith("event=")]
        self.avoided = next(line[6:] for line in result.stderr.splitlines() if line.startswith("avoid="))
        return result.stdout.split()

    def test_a_machine_failure_such_as_a_lock_timeout_runs_once_more_with_the_cause_marked_in_the_log(self):
        for line, cause in (("Gradle build daemon disappeared unexpectedly (it may have been killed or may have crashed)", "daemon_disappeared"),
                            ("Process 'Gradle Test Executor 4' finished with non-zero exit value 1", "test_executor_died"),
                            ("java.lang.OutOfMemoryError: Java heap space", "out_of_memory"),
                            ("Timeout waiting to lock journal cache (/g/caches/journal-1). It is currently in use by another process.",
                             "lock_timeout"),
                            ("> Failed to load cache entry 3bd3 for task ':design:compileKotlinJvm': Could not load from local cache: "
                             "Timeout waiting to lock Build cache (/g/caches/build-cache-1).", "lock_timeout"),
                            ("Timeout waiting to lock daemon addresses registry. It is currently in use by another process.",
                             "lock_timeout")):
            with self.subTest(cause=cause):
                self.assertEqual(self.retry(f"> Task :screens:jvmTest FAILED\n{line}\n"), ["retry", f"cause={cause}"])
                self.assertIn(f"tools/build/gradle: attempt 2, infrastructure retry after {cause}", self.log.read_text())

    def test_a_compile_error_or_a_failed_test_is_not_retried_even_beside_a_crash(self):
        crash = "Process 'Gradle Test Executor 4' finished with non-zero exit value 1\n"
        for failure in ("e: file:///a/Room.kt:3:5 Unresolved reference: x\n", "app.fresence.RoomTest > opens FAILED\n"):
            with self.subTest(failure=failure):
                self.assertEqual(self.retry(failure + crash), ["none", "cause="])

    def test_only_the_last_attempt_is_read(self):
        text = "OutOfMemoryError\ndev/gradle: attempt 2 without X.kt\napp.fresence.RoomTest > opens FAILED\n"
        self.assertEqual(self.retry(text), ["none", "cause="])

    def test_a_reused_daemon_killed_for_memory_is_retried_under_that_name_and_the_runs_own_kill_is_not(self):
        text = ("Gradle build daemon disappeared unexpectedly\n"
                "tools/build/gradle: the build passed its memory cap (MemoryMax=10G, swap 4 GB total) and the kernel stopped it (oom-kill)\n")
        self.assertEqual(self.retry(text, killed="oom_killed=1 oom_reused=1"), ["retry", "cause=oom_kill"])
        self.assertEqual(self.retry(text, killed="oom_killed=1 oom_reused=0"), ["none", "cause="])

    def test_a_run_is_retried_once(self):
        self.assertEqual(self.retry("Gradle build daemon disappeared\n", twice=True), ["retry", "none", "cause=daemon_disappeared"])

    def test_a_killed_run_and_the_host_side_do_not_retry(self):
        self.assertEqual(self.retry("OutOfMemoryError\n", status=143), ["none", "cause="])
        self.assertEqual(self.retry("OutOfMemoryError\n", main="/home/u/unsynced/offload"), ["none", "cause="])

    def test_a_retried_run_is_never_reused_as_a_verdict(self):
        pattern = re.search(r"^REUSE_LOST_CAUSES='(.*)'$", script, re.M)[1]
        self.assertRegex("tools/build/gradle: attempt 2, infrastructure retry after out_of_memory", pattern)

    def test_a_process_that_did_not_start_is_retried_and_never_reused_as_a_verdict(self):
        log = "> Task :core:buildFresenceNext FAILED\n> A problem occurred starting process 'command 'go''\n"
        self.assertEqual(self.retry(log), ["retry", "cause=process_not_started"])
        pattern = re.search(r"^REUSE_LOST_CAUSES='(.*)'$", script, re.M)[1]
        self.assertRegex(log, f"(?m){pattern}")

    def test_a_crashed_test_worker_is_retried_but_an_exception_a_test_prints_is_not(self):
        self.assertEqual(self.retry("> Task :core:test FAILED\njava.io.EOFException\n"), ["retry", "cause=test_worker_eof"])
        self.assertEqual(self.retry("> Task :core:test FAILED\nEOFException at Codec.kt:12\njava.io.EOFException at Codec.kt:12\n"),
                         ["none", "cause="])

    def test_no_signal_or_limit_exit_is_retried_whatever_the_log_says(self):
        for status in (75, 124, 129, 130, 143):
            with self.subTest(status=status):
                self.assertEqual(self.retry("Gradle build daemon disappeared\n", status=status), ["none", "cause="])
                self.assertEqual(self.events, [])

    def test_a_clean_failure_without_a_machine_cause_is_not_retried(self):
        self.assertEqual(self.retry("> Task :core:test FAILED\nBUILD FAILED\n"), ["none", "cause="])
        self.assertEqual(self.retry("", status=255), ["none", "cause="])

    def test_the_retry_is_logged_with_the_host_it_died_on_and_avoids_that_host(self):
        self.assertEqual(self.retry("Gradle build daemon disappeared\n", host="joinedpc"), ["retry", "cause=daemon_disappeared"])
        self.assertEqual(self.avoided, "joinedpc")
        self.assertEqual(len(self.events), 1)
        self.assertRegex(self.events[0], r"^event=gradle_infra_retry host=joinedpc cause=daemon_disappeared status=1$")

    WATCHDOG = ("> Task :screens:jvmTest\n\ntest_timeout test=\"app.fresence.ui.editor.EditorCatalogDragTest.aTileDrops\" limit_seconds=300\n"
                "thread name=\"main\" state=RUNNABLE\n\tat java.base/java.lang.Thread.run(Thread.java:1)\n"
                "Process 'Gradle Test Executor 4' finished with non-zero exit value 1\n")

    def test_a_watchdog_killed_test_run_is_not_retried_whole(self):
        self.assertEqual(self.retry(self.WATCHDOG, host="joinedpc"), ["none", "cause="])
        self.assertEqual(self.avoided, "")
        self.assertEqual(len(self.events), 1)
        self.assertRegex(self.events[0], r"^event=gradle_infra_retry_skipped host=joinedpc cause=test_hang classes=app\.fresence\.ui\.editor\.EditorCatalogDragTest status=1$")
        self.assertNotIn("infrastructure retry", self.log.read_text())

    def test_a_run_that_is_not_retried_after_a_watchdog_kill_names_the_hung_class(self):
        self.log.write_text(self.WATCHDOG)
        result = run_bash(f'run_log="{self.log}" OFFLOAD_MAIN=/main SNAPSHOT_PROBE="" oom_killed=0 offload=false\n'
                          'offload_log() { :; }\ninfra_retry 1 || true', dict(os.environ))
        self.assertIn("not retried, the test watchdog killed a hung test in app.fresence.ui.editor.EditorCatalogDragTest", result.stderr)

    def test_an_executor_death_beside_an_older_attempt_with_a_watchdog_kill_still_retries(self):
        text = self.WATCHDOG + "tools/build/gradle: attempt 2 without X.kt\nProcess 'Gradle Test Executor 5' finished with non-zero exit value 137\n"
        self.assertEqual(self.retry(text), ["retry", "cause=test_executor_died"])

    def test_a_run_that_died_here_is_logged_as_local_and_avoids_no_host(self):
        self.assertEqual(self.retry("Gradle build daemon disappeared\n"), ["retry", "cause=daemon_disappeared"])
        self.assertEqual(self.avoided, "")
        self.assertIn("host=local", self.events[0])


class InfraRetryPlacementTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def take(self, avoid, waited, hosts="joinedpc primarypc"):
        code = (f'offload_first() {{ true; }}; offload_hosts() {{ echo {hosts} | tr " " "\\n"; }}; offload_reachable() {{ true; }}; '
                'needs_go() { false; }; needs_ffmpeg() { false; }; heavy_slots() { echo 0; }; host_slot_fits() { true; }; '
                f'LOCKS="{self.tmp.name}" heavy=1 args=() infra_avoid_host={avoid} waited={waited}\n'
                'if acquire_offload_slot; then echo "$OFFLOAD_HOST"; else echo refused; fi')
        return run_bash(code, environ_without_fresence()).stdout.strip()

    def test_the_retry_takes_another_host_while_one_is_free(self):
        self.assertEqual(self.take("joinedpc", 0), "primarypc")

    def test_the_avoided_host_stays_skipped_only_for_a_short_wait(self):
        self.assertEqual(self.take("joinedpc", 0, hosts="joinedpc"), "refused")
        self.assertEqual(self.take("joinedpc", 60, hosts="joinedpc"), "joinedpc")

    def test_without_an_avoided_host_the_first_host_is_taken(self):
        self.assertEqual(self.take('""', 0), "joinedpc")


class LocalSendFailureTest(unittest.TestCase):
    """A failure on this box, before anything reaches a host, is never the host's."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.repo = Path(self.tmp.name) / "repo"
        subprocess.run(["git", "init", "-q", str(self.repo)], check=True)
        for args in (["config", "user.name", "t"], ["config", "user.email", "t@t"], ["config", "commit.gpgsign", "false"],
                     ["commit", "-q", "--allow-empty", "--no-verify", "-m", "i"]):
            subprocess.run(["git", "-C", str(self.repo), *args], check=True)
        self.env = {**environ_without_fresence(), "ROOT": str(self.repo), "DESKTOP_DIR": "client/apps/desktop"}

    def status(self, function, source, call):
        body = re.search(rf"^{function}\(\) \{{\n.*?^\}}", source, re.M | re.S)[0]
        unsent = re.search(r"^OFFLOAD_UNSENT=.*$", offload_script, re.M)[0]
        code = f'{unsent}\nOFFLOAD_UNREACHED=255\n{body}\nrc=0; {call} >/dev/null || rc=$?; echo "$rc"'
        return subprocess.run(["bash", "-uc", code], env=self.env, text=True, capture_output=True, check=True).stdout.split()

    def test_a_tree_git_cannot_snapshot_is_not_pushed(self):
        unreadable = self.repo / "unreadable"
        unreadable.write_text("x")
        unreadable.chmod(0)
        snapshot = re.search(r"^snapshot_tree\(\) \{\n.*?^\}", offload_script, re.M | re.S)[0]
        self.assertEqual(self.status("push_tree", offload_script, f"{snapshot}\npush_commit() {{ echo pushed >&2; }}; push_tree refs/offload/x"), ["254"])

    def test_a_snapshot_blob_this_box_lacks_is_not_synced(self):
        (self.repo / "client/apps/desktop").mkdir(parents=True)
        (self.repo / "client/apps/desktop/snapshots.manifest").write_text("abcdef shot\n")
        for args in (["add", "-A"], ["commit", "-q", "--no-verify", "-m", "m"]):
            subprocess.run(["git", "-C", str(self.repo), *args], check=True)
        self.env["FRESENCE_SNAPSHOT_STORE"] = str(Path(self.tmp.name) / "store")
        stubs = 'rsync() { return 23; }; host_ssh() { :; }; offload_log() { :; }; offload_flat() { echo "$1"; }\nOFFLOAD_HOST=pc OFFLOAD_DIR=d OFFLOAD_MAIN=/nonexistent'
        self.assertEqual(self.status("sync_snapshot_blobs", script, f"{stubs}\nsync_snapshot_blobs HEAD"), ["254"])

    def test_an_unsent_run_builds_here_and_marks_no_host(self):
        code = ('SNAPSHOT_PROBE="" offload=true can_offload=true OFFLOAD_HOST=pc local_flags=()\n'
                'run_offloaded() { return "$OFFLOAD_UNSENT"; }\n'
                'mark_offload_lost() { echo "marked" >&2; }; offload_log() { :; }\n'
                'leave_host() { echo "left can_offload=$can_offload" >&2; offload=false; }\n'
                'offload_runs :core:test; echo "flags=${local_flags[*]}"\n')
        result = run_bash(code, dict(os.environ), check=False)
        self.assertEqual(result.stderr.splitlines(), ["tools/build/gradle: this box could not send the run to pc", "left can_offload=false"])
        self.assertEqual(result.stdout.strip(), "flags=")


class InfraRetryLoopTest(unittest.TestCase):
    def loop(self, statuses, retry_ok=True):
        code = ('OFFLOAD_UNREACHED=255 SNAPSHOT_PROBE="" offload_failure="lost" offload=true OFFLOAD_HOST=joinedpc run_log=/dev/null local_flags=() '
                f'seq_left=({" ".join(map(str, statuses))}) infra_left=1\n'
                'run_offloaded() { status=${seq_left[0]}; seq_left=("${seq_left[@]:1}"); echo "ran $OFFLOAD_HOST" >&2; return "$status"; }\n'
                f'infra_retry() {{ {"((infra_left-- > 0))" if retry_ok else "false"}; }}\n'
                'leave_host() { echo "left $OFFLOAD_HOST" >&2; OFFLOAD_HOST=primarypc; }\n'
                'record_snapshot_probe() { :; }; mark_offload_lost() { :; }\n'
                'rc=0; (offload_runs :core:test) || rc=$?; echo "exit=$rc"\n')
        result = run_bash(code, dict(os.environ), check=False)
        return result.stderr.split("\n")[:-1], result.stdout.strip()

    def test_a_run_that_died_of_the_machine_runs_again_from_another_host_slot_once(self):
        stderr, out = self.loop([1, 1])
        self.assertEqual(stderr, ["ran joinedpc", "left joinedpc", "ran primarypc"])
        self.assertEqual(out, "exit=1")

    def test_a_failure_that_is_not_the_machines_ends_at_once(self):
        stderr, out = self.loop([1], retry_ok=False)
        self.assertEqual(stderr, ["ran joinedpc"])
        self.assertEqual(out, "exit=1")

    def test_a_lost_host_moves_the_run_on_without_asking_the_infra_check(self):
        stderr, out = self.loop([255, 0], retry_ok=False)
        self.assertEqual(stderr, ["ran joinedpc", "left joinedpc", "ran primarypc"])
        self.assertEqual(out, "exit=0")

    def test_a_passing_run_is_not_retried(self):
        stderr, out = self.loop([0])
        self.assertEqual(stderr, ["ran joinedpc"])
        self.assertEqual(out, "exit=0")


class HostStopOrphansTest(unittest.TestCase):
    def kept(self, *running):
        listing = "\\n".join(running)
        code = (f'pgrep() {{ printf "{listing}\\n" | grep -E -- "${{@: -1}}" | cut -d" " -f1 | paste -sd" "; }}\n'
                'host_stop_orphans 1 | grep -oE \'" [0-9 ]* "\' | head -1')
        return run_bash(code, dict(os.environ)).stdout.split('"')[1].split()

    def test_a_lane_run_through_the_harness_copy_keeps_its_host_build(self):
        kept = self.kept("41 bash /var/tmp/fresence-gradle-harness/7b5b82eedbde :core:test",
                         "42 bash tools/build/gradle :screens:jvmTest", "43 vim notes")
        self.assertEqual(kept, ["41", "42"])

    def test_the_calling_run_is_not_kept(self):
        self.assertEqual(self.kept("1 bash tools/build/gradle :core:test", "42 bash tools/build/gradle :screens:jvmTest"), ["42"])


class PullResultsTest(unittest.TestCase):
    def test_host_results_never_land_in_the_gradle_build_dir(self):
        with tempfile.TemporaryDirectory() as tmp:
            code = ('host_ssh() { echo ssh; }; rsync() { echo "$@" >"$TMP/rsync"; mkdir -p "${!#}"; }\n'
                    'OFFLOAD_HOST=pc OFFLOAD_DIR=/h pull_results 7-1')
            run_bash(code, dict(os.environ, ROOT=tmp, TMP=tmp))
            call = Path(tmp, "rsync").read_text()
            self.assertTrue(call.strip().endswith(f"pc:/h/unsynced/out/7-1/build/ {tmp}/unsynced/offload-out/7-1/"), call)
            self.assertFalse(Path(tmp, "unsynced/app/build").exists())

    def test_a_pulled_dir_older_than_ten_hours_is_removed(self):
        with tempfile.TemporaryDirectory() as tmp:
            old = Path(tmp, "unsynced/offload-out/1-1")
            old.mkdir(parents=True)
            os.utime(old, (1, 1))
            run_bash('host_ssh() { echo ssh; }; rsync() { :; }; OFFLOAD_HOST=pc OFFLOAD_DIR=/h pull_results 7-1', dict(os.environ, ROOT=tmp))
            self.assertFalse(old.exists())


class HostCacheUrlTest(unittest.TestCase):
    FUNCTIONS = "\n".join(re.search(rf"^{name}\(\) \{{\n.*?^\}}", script, re.M | re.S)[0] for name in ("route_src", "host_cache_env"))

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.config = Path(self.tmp.name) / "offload-ssh-config"
        self.config.write_text("Host joinedpc\n  HostName 192.168.1.9\n  Port 2222\n")

    def env_line(self, host, route='echo "192.168.1.9 dev wlan0 src 192.168.1.8 uid 1000"', **env):
        code = (self.FUNCTIONS + f'\nOFFLOAD_SSH_CONFIG="{self.config}" OFFLOAD_HOST={host}\n'
                "joined_hosts() { awk '/^Host /{print $2}' \"$OFFLOAD_SSH_CONFIG\"; }\n"
                f'ip() {{ [[ "$*" == "-4 route get 192.168.1.9" ]] && {route}; }}\n'
                'echo "[$(host_cache_env)]"')
        base = {k: v for k, v in os.environ.items() if k != "FRESENCE_BUILD_CACHE"}
        return subprocess.run(["bash", "-euc", code], env=base | env, text=True, capture_output=True, check=True, timeout=30).stdout.strip()

    def test_a_joined_host_gets_the_cache_url_at_this_box_address_on_the_route_toward_it(self):
        self.assertEqual(self.env_line("joinedpc"), "[FRESENCE_BUILD_CACHE=http://192.168.1.8:5071/cache/ ]")

    def test_a_tailscale_host_keeps_the_default_cache_url(self):
        self.assertEqual(self.env_line("primarypc"), "[]")

    def test_no_route_toward_the_host_keeps_the_default_cache_url(self):
        self.assertEqual(self.env_line("joinedpc", route="false"), "[]")
        self.assertEqual(self.env_line("joinedpc", route='echo "unreachable 192.168.1.9"'), "[]")

    def test_an_explicit_cache_url_is_not_replaced(self):
        self.assertEqual(self.env_line("joinedpc", FRESENCE_BUILD_CACHE=""), "[]")


class OffloadSilenceTest(unittest.TestCase):
    SLOT_LINE = "tools/build/gradle: 2 builds already running or under 9 GB available, waiting for a slot"

    def run_on_host(self, host_output):
        with tempfile.TemporaryDirectory() as tmp:
            Path(tmp, "run.log").write_text("")
            code = ('timeout() { sleep 0.2; }; offload_log() { :; }; offload_flat() { echo "$1"; }; push_tree() { echo c0ffee; }\n'
                    'snapshot_run() { return 1; }; host_script() { :; }; pull_results() { :; }\n'
                    f'on_host() {{ [[ "$1" == true ]] && return 0; {host_output}; }}\n'
                    'OFFLOAD_UNREACHED=70 OFFLOAD_START_STALL_SECONDS=1 OFFLOAD_STALL_SECONDS=1 OFFLOAD_HOST=joinedpc\n'
                    'quiet=false run_log="$TMP/run.log" LOCKS="$TMP/locks" offload_failure=""\n'
                    'status=0; run_offloaded :core:test || status=$?\n'
                    'echo "status=$status failure=$offload_failure"\n')
            result = run_bash(code, dict(os.environ, TMP=tmp, ROOT=tmp))
            return result.stdout.strip(), result.stderr

    def test_a_remote_run_waiting_for_a_slot_is_not_stopped_or_marked_skipped(self):
        out, err = self.run_on_host(f'echo "{self.SLOT_LINE}"; sleep 4; echo "> Task :core:test"')
        self.assertEqual(out.splitlines()[-1].split()[0], "status=0")
        self.assertNotIn("printed nothing", err)

    def test_a_remote_run_waiting_for_another_test_set_or_the_build_dir_is_not_stopped_or_marked_skipped(self):
        for line in ("tools/build/gradle: another test set is building here, waiting for it (other runs still take free slots)",
                     "tools/build/gradle: another desktopApp test run uses this build dir, waiting"):
            with self.subTest(line=line):
                out, err = self.run_on_host(f'echo "{line}"; sleep 4; echo "> Task :core:test"')
                self.assertEqual(out.splitlines()[-1].split()[0], "status=0")
                self.assertNotIn("printed nothing", err)

    def test_a_remote_run_that_prints_nothing_is_stopped_after_the_limit(self):
        out, err = self.run_on_host("sleep 8")
        self.assertEqual(out.splitlines()[-1], "status=70 failure=no output for 1 s before the first task, or no gradle process on the host")
        self.assertIn("joinedpc printed nothing for 1 s and does not answer or runs no gradle process, stopping the run there", err)


class ImpactRecordingOffloadTest(unittest.TestCase):
    """An impact recording goes to a free offload host and its class-load logs come back to the local impact dir."""

    setUp = HeavyGateTest.setUp
    bash = HeavyGateTest.bash
    queue = HeavyGateTest.queue

    LOG_LINE = "[0.1s][info][class,load] app.fresence.ui.FooTest source: __JVM_LookupDefineClass__"
    JUNIT = '<testsuite><testcase classname="app.fresence.ui.FooTest" name="t" time="1.5"/></testsuite>'

    def host(self):
        base = Path(self.tmp.name) / "box"
        home = base / "home"
        repo = home / "off"
        (repo / "tools/build/offload.d").mkdir(parents=True)
        (repo / "tools/test").mkdir(parents=True)
        (base / "bin").mkdir()
        (base / "bin/sudo").write_text("#!/bin/sh\nexit 1\n")
        (base / "bin/sudo").chmod(0o755)
        (repo / "tools/test/verify").write_text(
            '#!/bin/bash\nout="" impact=""\nwhile (($#)); do case "$1" in --out) out="$2"; shift ;; -PimpactLog=*) impact="${1#-PimpactLog=}" ;; esac; shift; done\n'
            'case "$impact" in /*) ;; *) echo "impact dir is not absolute: $impact" >&2; exit 2 ;; esac\n'
            f'echo "{self.LOG_LINE}" >"$impact/load-77.log"\n'
            f'mkdir -p "$out/build/screens/test-results/jvmTest"\necho \'{self.JUNIT}\' >"$out/build/screens/test-results/jvmTest/TEST-x.xml"\n')
        for name in ("watch.sh", "stats.sh", "host-setup.sh"):
            (repo / "tools/build/offload.d" / name).write_text("exit 0\n")
        for tool in TOOLS.parent.glob("*/*.py"):
            copy_tool(tool.name, repo)
        git = ["git", "-c", "user.name=t", "-c", "user.email=t@t"]
        subprocess.run(["git", "init", "-q", str(repo)], check=True)
        subprocess.run([*git, "-C", str(repo), "add", "-A"], check=True)
        subprocess.run([*git, "-C", str(repo), "commit", "-qm", "host"], check=True)
        return base, subprocess.run(["git", "-C", str(repo), "rev-parse", "HEAD"], text=True, capture_output=True, check=True).stdout.strip()

    def offload_recording(self, base, commit, local_logs, tasks=(":screens:jvmTest", "--rerun")):
        local = base / "local"
        local.mkdir(exist_ok=True)
        Path(base / "run.log").write_text("")
        code = (f'offload_log() {{ :; }}; offload_flat() {{ echo "$1"; }}; push_tree() {{ echo {commit}; }}; snapshot_run() {{ return 1; }}; host_stop_orphans() {{ :; }}\n'
                'host_cache_env() { :; }; peak_table() { :; }; host_ssh() { echo ssh; }\n'
                'on_host() { [[ "$1" == true ]] && return 0; cd "$BOX/home" && HOME="$BOX/home" PATH="$BOX/bin:$PATH" bash -c "$1"; }\n'
                'rsync() { local keep=() a; while (($#)); do [[ "$1" == -e ]] && { shift 2; continue; }; a="$1"; '
                '[[ "$a" == pc:* ]] && a="$BOX/home/${a#pc:}"; keep+=("$a"); shift; done; command rsync "${keep[@]}"; }\n'
                'timeout() { sleep 0.2; }\n'
                'OFFLOAD_UNREACHED=70 OFFLOAD_START_STALL_SECONDS=20 OFFLOAD_STALL_SECONDS=20 OFFLOAD_HOST=pc OFFLOAD_DIR=off OFFLOAD_GO_PATH=/nowhere OFFLOAD_RUST_PATH=/nowhere\n'
                'RUN_ID=r1 MEMORY_MAX=10G record_export=false quiet=false run_log="$BOX/run.log" LOCKS="$BOX/locks" offload_failure=""\n'
                'status=0; run_offloaded "-PimpactLog=$IMPACT" "$@" || status=$?\n'
                'echo "status=$status failure=$offload_failure"\n')
        done = run_bash(code, dict(self.env, BOX=str(base), ROOT=str(local), IMPACT=str(local_logs)), *tasks)
        return done.stdout.strip().splitlines()[-1], done.stderr + (base / "run.log").read_text()

    def test_a_host_setup_rerun_is_not_lost_to_the_setup_of_another_tree(self):
        base, _ = self.host()
        (base / "bin/sudo").write_text('#!/bin/sh\nshift\nexec "$@"\n')
        repo, ran = base / "home/off", base / "ran"
        (repo / "tools/build/offload.d/host-setup.sh").write_text(f"echo mine >>{ran}\n")
        git = ["git", "-c", "user.name=t", "-c", "user.email=t@t", "-C", str(repo)]
        subprocess.run([*git, "commit", "-qam", "setup"], check=True)
        commit = subprocess.run([*git, "rev-parse", "HEAD"], text=True, capture_output=True, check=True).stdout.strip()
        share = base / "home/.local/share/fresence-offload"
        share.mkdir(parents=True)
        with open(share / "setup.lock", "w") as running:
            fcntl.flock(running, fcntl.LOCK_EX)
            self.offload_recording(base, commit, Path(self.tmp.name) / "impact-local/ui")
            (share / "host-setup.sh").write_text(f"echo theirs >>{ran}\n")
            self.assertFalse(ran.exists())
        deadline = time.time() + 10
        while time.time() < deadline and not ran.exists():
            time.sleep(0.05)
        self.assertEqual(ran.read_text() if ran.exists() else "", "mine\n")

    def test_a_recording_runs_on_a_free_offload_host_and_its_class_load_logs_come_back_to_the_local_impact_dir(self):
        base, commit = self.host()
        logs = Path(self.tmp.name) / "impact-local/ui"
        logs.mkdir(parents=True)
        (logs / "load-5.log").write_text("stale\n")
        out, err = self.offload_recording(base, commit, logs)
        self.assertTrue(out.startswith("status=0 "), err)
        self.assertEqual(sorted(p.name for p in logs.iterdir()), ["load-77.json", "results"])
        self.assertEqual(json.loads((logs / "load-77.json").read_text()), {"names": ["app.fresence.ui.FooTest"], "keys": []})
        root = Path(self.tmp.name) / "map-root"
        (root / "client").mkdir(parents=True)
        subprocess.run(["git", "init", "-q", str(root)], check=True)
        done = subprocess.run(["python3", "-I", str(TOOLS.parent / "test" / "impact_map.py"), "record", "--logs", str(logs), "--xml", str(logs / "results/screens/test-results/jvmTest"),
                               "--commit", "abc", "--root", str(root), "--out-dir", str(root / "maps")], text=True, capture_output=True)
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(list(json.loads((root / "maps/ui-jvmTest-abc.json").read_text())["classes"]), ["app.fresence.ui.FooTest"])

    def test_a_recording_whose_logs_could_not_be_digested_on_the_host_runs_here(self):
        base, commit = self.host()
        (base / "home/off/tools/test/impact_map.py").write_text("raise SystemExit(1)\n")
        subprocess.run(["git", "-C", str(base / "home/off"), "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qam", "broken"], check=True)
        commit = subprocess.run(["git", "-C", str(base / "home/off"), "rev-parse", "HEAD"], text=True, capture_output=True, check=True).stdout.strip()
        logs = Path(self.tmp.name) / "impact-local/ui"
        logs.mkdir(parents=True)
        out, _ = self.offload_recording(base, commit, logs)
        self.assertEqual(out, "status=70 failure=the host could not digest the class-load logs")
        self.assertEqual(list(logs.iterdir()), [])

    def test_a_recording_is_offloadable_with_an_absolute_log_dir_only(self):
        self.bash('offloadable "$@"', "-PimpactLog=/var/tmp/impact-x/ui", ":screens:jvmTest", "--rerun")
        self.bash('! offloadable "$@"', "-PimpactLog=relative", ":screens:jvmTest")

    def test_a_recording_goes_to_a_free_host_before_this_box(self):
        self.assertEqual(self.queue(True, extra="RECORDING=1"), ["offload=true host=pc", "host-taken"])

    def test_a_recording_with_no_free_host_still_builds_here(self):
        self.assertEqual(self.queue(True, extra='RECORDING=1; offload_hosts() { :; }'), ["offload=false host=", "host-free"])

    def test_dev_verify_no_longer_keeps_a_recording_off_the_hosts(self):
        text = (TOOLS.parent / "test" / "verify").read_text()
        call = next(line for line in text.splitlines() if "-PimpactLog=" in line and 'gradle_in "$ROOT"' in line)
        self.assertNotIn("FRESENCE_OFFLOAD_OFF", call)


class GoldenPullTest(unittest.TestCase):
    """A golden recording on a host brings back the images it wrote, or the run goes on here."""

    def run_record(self, host_output, *tasks, **env):
        with tempfile.TemporaryDirectory() as tmp:
            Path(tmp, "run.log").write_text("")
            code = ('timeout() { sleep 0.2; }; offload_log() { :; }; offload_flat() { echo "$1"; }; push_tree() { echo c0ffee; }\n'
                    'sync_snapshot_blobs() { :; }; host_script() { echo "$@" >"$TMP/host-args"; }; pull_results() { :; }\n'
                    'host_ssh() { echo ssh; }; rsync() { echo "rsync $*" >>"$TMP/journal"; }\n'
                    f'on_host() {{ [[ "$1" == true ]] && return 0; {host_output}; }}\n'
                    'OFFLOAD_UNREACHED=70 OFFLOAD_START_STALL_SECONDS=5 OFFLOAD_STALL_SECONDS=5 OFFLOAD_HOST=joinedpc OFFLOAD_DIR=/h HARNESS=/harness\n'
                    'quiet=false run_log="$TMP/run.log" LOCKS="$TMP/locks" offload_failure=""\n'
                    'python3() { shift 2; echo "capture $*" >>"$TMP/journal"; }\n'
                    'status=0; run_offloaded "$@" || status=$?\n'
                    'echo "status=$status failure=$offload_failure"\n')
            result = run_bash(code, dict(environ_without_fresence(), TMP=tmp, ROOT=tmp, **env), *tasks)
            journal = Path(tmp, "journal")
            host_args = Path(tmp, "host-args")
            return (result.stdout.strip().splitlines()[-1], journal.read_text() if journal.exists() else "",
                    host_args.read_text() if host_args.exists() else "")

    def test_a_golden_recording_without_a_capture_pulls_the_images_and_stores_them_here(self):
        out, journal, host_args = self.run_record('echo "tools/build/gradle: goldens_exported count=3"',
                                                  ":desktopApp:recordRoborazziJvm", "--tests", "*Sticker*")
        self.assertEqual(out.split()[0], "status=0")
        self.assertIn("--exclude-task=:desktopApp:captureSnapshots", host_args)
        self.assertNotIn(" -x ", host_args)
        self.assertRegex(journal, r"rsync -r --mkpath -e ssh joinedpc:/h/unsynced/out/\d+-\d+/snapshots/ .*/unsynced/app/snapshots/")
        self.assertIn("capture", journal)

    def test_a_loop_golden_recording_is_pulled_and_not_stored_here(self):
        out, journal, host_args = self.run_record('echo "tools/build/gradle: goldens_exported count=764"',
                                                  ":desktopApp:recordRoborazziJvm", "-x", ":desktopApp:captureSnapshots")
        self.assertEqual(out.split()[0], "status=0")
        self.assertIn("--exclude-task=:desktopApp:captureSnapshots", host_args)
        self.assertNotIn(" -x ", host_args)
        self.assertIn("unsynced/app/snapshots/", journal)
        self.assertNotIn("capture", journal)

    def test_a_golden_recording_whose_images_did_not_come_back_runs_here(self):
        out, journal, _ = self.run_record('echo "tools/build/gradle: goldens_exported count=failed"', ":desktopApp:recordRoborazziJvm")
        self.assertEqual(out, "status=70 failure=the host could not export the goldens it rendered")
        self.assertNotIn("rsync", journal)

    def test_a_snapshot_comparison_pulls_nothing(self):
        out, journal, host_args = self.run_record("true", ":desktopApp:verifyRoborazziJvm")
        self.assertEqual(out.split()[0], "status=0")
        self.assertEqual(journal, "")
        self.assertNotIn("captureSnapshots", host_args)

    def test_the_host_exports_only_the_goldens_a_run_wrote(self):
        with tempfile.TemporaryDirectory() as tmp:
            host = Path(tmp)
            pool = host / "pool" / "verify-pool-0"
            images = pool / "unsynced/app/snapshots"
            (images / "A").mkdir(parents=True)
            old, new, start = images / "A/old.png", images / "A/new.png", pool / "unsynced/gradle.start"
            old.write_bytes(b"old")
            start.write_text("")
            new.write_bytes(b"new")
            os.utime(old, (1, 1))
            os.utime(start, (100, 100))
            os.utime(new, (200, 200))
            (host / "state").mkdir()
            (host / "state/verify-7-1.log").write_text(f"x\ndev/verify: worktree {pool}\n")
            script = run_bash('host_goldens_export "$1"', dict(os.environ), "7-1").stdout
            done = subprocess.run(["bash", "-euc", f'state="{host}/state"\n{script}'], cwd=host, text=True, capture_output=True, timeout=30)
            self.assertIn("tools/build/gradle: goldens_exported count=1", done.stdout, done.stderr)
            self.assertEqual(sorted(p.name for p in (host / "unsynced/out/7-1/snapshots").rglob("*.png")), ["new.png"])
            self.assertFalse((host / "state/verify-7-1.log").exists())

    def test_a_recording_that_failed_before_its_first_golden_does_not_lose_the_host(self):
        with tempfile.TemporaryDirectory() as tmp:
            host = Path(tmp)
            pool = host / "pool" / "verify-pool-0"
            pool.mkdir(parents=True)
            (host / "state").mkdir()
            (host / "state/verify-7-3.log").write_text(f"tools/test/verify: worktree {pool}\n")
            script = run_bash('host_goldens_export "$1"', dict(os.environ), "7-3").stdout
            done = subprocess.run(["bash", "-euc", f'state="{host}/state"\n{script}'], cwd=host, text=True, capture_output=True, timeout=30)
            self.assertIn("tools/build/gradle: goldens_exported count=0", done.stdout, done.stderr)

    def test_a_tilefit_recording_on_a_host_brings_back_its_golden_rows(self):
        out, journal, host_args = self.run_record('echo "tools/build/gradle: goldens_exported count=2"',
                                                  ":screens:jvmTest", "--tests", "*TileTextFit*", FRESENCE_RECORD_TILEFIT="1")
        self.assertEqual(out.split()[0], "status=0")
        self.assertRegex(journal, r"joinedpc:/h/unsynced/out/\d+-\d+/tilefit/ \S+/client/ui/screens/src/jvmTest/golden/tilefit/")
        self.assertNotIn("capture", journal)
        self.assertNotIn("captureSnapshots", host_args)

    def test_the_host_records_the_tilefit_rows_and_exports_them(self):
        code = ('ROOT=/nonexistent record_export=false tilefit_export=true RUN_ID=r MEMORY_MAX=1G OFFLOAD_DIR=x OFFLOAD_UNREACHED=255\n'
                'OFFLOAD_GO_PATH=g OFFLOAD_RUST_PATH=r\n'
                'host_stop_orphans() { :; }; host_cache_env() { :; }; peak_table() { :; }; background_run() { return 1; }\n'
                'host_script HEAD id1 :screens:jvmTest')
        script = run_bash(code, environ_without_fresence()).stdout
        verify = next(line for line in script.splitlines() if 'bash "$copy"' in line)
        self.assertTrue(verify.startswith("FRESENCE_RECORD_TILEFIT=1 "), verify)
        self.assertIn('tee "$state/verify-id1.log"', verify)
        self.assertIn('cd "$wt/client/ui/screens/src/jvmTest/golden/tilefit"', script)

    def test_the_host_exports_only_the_tilefit_rows_a_run_wrote(self):
        with tempfile.TemporaryDirectory() as tmp:
            host = Path(tmp)
            pool = host / "pool" / "verify-pool-0"
            goldens = pool / "client/ui/screens/src/jvmTest/golden/tilefit"
            goldens.mkdir(parents=True)
            (pool / "unsynced").mkdir()
            old, new, start = goldens / "old.tsv.gz", goldens / "new.tsv.gz", pool / "unsynced/gradle.start"
            for path, stamp in ((old, 1), (start, 100), (new, 200)):
                path.write_bytes(b"x")
                os.utime(path, (stamp, stamp))
            (host / "state").mkdir()
            (host / "state/verify-7-4.log").write_text(f"tools/test/verify: worktree {pool}\n")
            script = run_bash('host_goldens_export "$1" "$(tilefit_goldens)" "*.tsv.gz" tilefit', dict(os.environ), "7-4").stdout
            done = subprocess.run(["bash", "-euc", f'state="{host}/state"\n{script}'], cwd=host, text=True, capture_output=True, timeout=30)
            self.assertIn("tools/build/gradle: goldens_exported count=1", done.stdout, done.stderr)
            self.assertEqual([p.name for p in (host / "unsynced/out/7-4/tilefit").iterdir()], ["new.tsv.gz"])

    def test_the_host_reports_a_failed_export_when_the_pool_is_unknown(self):
        with tempfile.TemporaryDirectory() as tmp:
            host = Path(tmp)
            (host / "state").mkdir()
            (host / "state/verify-7-2.log").write_text("no pool line\n")
            script = run_bash('host_goldens_export "$1"', dict(os.environ), "7-2").stdout
            done = subprocess.run(["bash", "-euc", f'state="{host}/state"\n{script}'], cwd=host, text=True, capture_output=True, timeout=30)
            self.assertIn("tools/build/gradle: goldens_exported count=failed", done.stdout, done.stderr)


class HushTest(unittest.TestCase):
    """A build here under tools/build/gradle --hush on, and the reaper of idle daemons."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.locks, self.work, self.bin, self.log = root / "locks", root / "work", root / "bin", root / "run.log"
        for path in (self.locks, self.work, self.bin):
            path.mkdir()
        (self.work / "gradlew").write_text("#!/bin/bash\nexec bash -c 'trap \"exit 143\" TERM; echo building; "
                                           "for ((i = 0; i < $FAKE_TICKS; i++)); do sleep 0.1; done' gradle-wrapper.jar:" + str(root) + "\n")
        (self.work / "gradlew").chmod(0o755)
        (self.bin / "systemctl").write_text('#!/bin/bash\necho "$*" >>"$FAKE_CALLS"\n'
                                            '[[ "$2" == list-units ]] && echo "fresence-gradle-T-1-1.scope loaded active running x"\nexit 0\n')
        (self.bin / "systemctl").chmod(0o755)
        self.calls = root / "calls"
        self.env = dict(os.environ, LOCKS=str(self.locks), PATH=f"{self.bin}:{os.environ['PATH']}", FAKE_CALLS=str(self.calls))

    def build(self, ticks, offloadable=True, hush_after=None):
        if hush_after is not None:
            threading.Timer(hush_after, (self.locks / "hush").touch).start()
        code = (f'log="{self.log}" capped=() scope_n=0 RUN_ID=T-1 HARNESS=/nonexistent HUSH_POLL_SECONDS=0.1 can_offload={str(offloadable).lower()}\n'
                f'check_memory_cap() {{ echo memory-checked; }}\ncd "{self.work}"\nstarted=$SECONDS\nrun\n'
                'echo "status=$status yielded=$yielded seconds=$((SECONDS - started))"\n'
                'sleep 0.5; pgrep -f "^bash -c .*gradle-wrapper.jar:{self.work.parent}" >/dev/null && echo client-left || echo client-gone\n')
        return run_bash(code, dict(self.env, FAKE_TICKS=str(ticks))).stdout.split()

    def test_an_offloadable_build_here_is_cancelled_when_hush_turns_on(self):
        out = self.build(ticks=300, hush_after=0.5)
        self.assertIn("yielded=true", out)
        self.assertLess(int(next(o for o in out if o.startswith("seconds="))[8:]), 5)
        self.assertIn("client-gone", out)
        self.assertNotIn("memory-checked", out)

    def test_a_yielding_save_check_does_not_hang_until_the_run_limit_sleeper_ends(self):
        waiter = Path(self.tmp.name) / "waiter"
        code = (f'log="{self.log}" capped=() scope_n=0 RUN_ID=T-1 HARNESS=/nonexistent HUSH_POLL_SECONDS=0.05 FRESENCE_SAVE_JOB=1\n'
                f'run_waiting() {{ [[ -e "{waiter}" ]]; }}\ncd "{self.work}"\nsleep 20 >/dev/null 2>&1 &\n(sleep 0.3; touch "{waiter}") &\nrun\n')
        for _ in range(15):
            waiter.unlink(missing_ok=True)
            started = time.monotonic()
            done = run_bash(code, dict(self.env, FAKE_TICKS="300"), check=False)
            self.assertEqual(done.returncode, 3, done.stderr)
            self.assertLess(time.monotonic() - started, 5)

    def test_a_build_that_cannot_leave_finishes_here_under_hush(self):
        out = self.build(ticks=10, offloadable=False, hush_after=0)
        self.assertIn("status=0", out)
        self.assertIn("yielded=false", out)

    def test_a_build_without_hush_is_left_alone(self):
        self.assertIn("yielded=false", self.build(ticks=10))

    def reap(self, hold_slot):
        (self.locks / "hush").touch()
        (self.locks / "slot-0").touch()
        if hold_slot:
            lock = open(self.locks / "slot-0", "w")
            self.addCleanup(lock.close)
            fcntl.flock(lock, fcntl.LOCK_EX)
        threading.Timer(0.5, (self.locks / "hush").unlink).start()
        run_bash("HUSH_REAP_SECONDS=0.1; offload_log() { :; }; hush_reap", self.env)
        return self.calls.read_text() if self.calls.exists() else ""

    def test_idle_daemons_stop_once_no_build_holds_a_slot_here(self):
        self.assertIn("--user stop fresence-gradle-T-1-1.scope", self.reap(hold_slot=False))

    def test_daemons_of_a_build_still_running_here_stay(self):
        self.assertNotIn("stop", self.reap(hold_slot=True))


class LocalGateTest(unittest.TestCase):
    """The memory and load gate before a local start, and tools/build/gradle --stop."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name).resolve()
        self.locks = self.dir / "locks"
        self.locks.mkdir()
        self.set_box(mem_gb=16, load=0.5)
        self.env = environ_without_fresence()
        self.env.update(LOCKS=str(self.locks), PRIMARY_OFFLOAD_HOST="other-host", ROOT="/repo", OFFLOAD_MAIN="/repo",
                        SNAPSHOT_PROBE="", LOOP="", FRESENCE_MEMINFO=str(self.dir / "meminfo"), FRESENCE_LOADAVG=str(self.dir / "loadavg"))

    def set_box(self, mem_gb, load):
        (self.dir / "meminfo").write_text(f"MemTotal: 31457280 kB\nMemAvailable: {int(mem_gb * 1048576)} kB\n")
        (self.dir / "loadavg").write_text(f"{load} 1.00 1.00 1/500 12345\n")

    def hold(self, *names):
        handles = []
        for name in names:
            lock = open(self.locks / name, "w")
            self.addCleanup(lock.close)
            fcntl.flock(lock, fcntl.LOCK_EX)
            handles.append(lock)
        return handles

    def hold_slot(self, slot, mark):
        lock = open(self.locks / f"slot-{slot}", "w")
        self.addCleanup(lock.close)
        lock.write(f"{mark}\n")
        lock.flush()
        fcntl.flock(lock, fcntl.LOCK_EX)
        return lock

    def queue(self, heavy=False, can_offload=True, wait=5, env=None, urgent="", slots=2, place_note=15, stubs=""):
        code = (f'heavy={int(heavy)} kind="{"testset" if heavy else ""}"\n{GATE_FUNCTION}\noffload_log() {{ :; }}\n'
                'offload_hosts() { echo pc; }; offload_reachable() { true; }; needs_go() { false; }; on_host() { echo 32; }\n'
                f'args=(); can_offload={str(can_offload).lower()}; URGENT="{urgent}"; SLOTS={slots}; MAX_QUEUE_WAIT_SECONDS={wait}; OFFLOAD_OFF_NOTE_SECONDS=60\n'
                f'OFFLOAD_NO_PLACE_NOTE_SECONDS={place_note}\n{stubs}\n'
                'slot_waited=0 memory_waited=0 offload_off_why="" keep_reason=""\n'
                'queue; echo "offload=$offload host=${OFFLOAD_HOST:-}"\n'
                'flock -n "$LOCKS/slot-0" true && flock -n "$LOCKS/slot-1" true && echo slots-free || echo slots-taken\n')
        done = run_bash(code, dict(self.env, **(env or {})), check=False)
        return done.returncode, done.stdout.splitlines(), done.stderr

    HERE = ["offload=false host=", "slots-taken"]
    HOST = ["offload=true host=pc", "slots-free"]

    def queue_on_a_full_host(self, main="/home/x/repo/unsynced/offload", available=2, scopes=(("fresence-gradle-T-1-1.scope", 100),),
                             after_stops=(16,), stubs=""):
        """The queue of tools/build/gradle on an offload host short of memory with daemon scopes left by finished runs.

        scopes are (unit, last use) pairs; the n-th stop leaves after_stops[n] GB available."""
        bin_dir = self.dir / "bin"
        bin_dir.mkdir()
        (self.dir / "available").write_text(f"{available}\n")
        (self.dir / "after_stops").write_text("".join(f"{gb}\n" for gb in after_stops))
        (self.dir / "stopped").write_text("")
        (bin_dir / "systemctl").write_text('#!/bin/bash\necho "$*" >>"$FAKE_CALLS"\n'
                                           'if [[ "$2" == list-units ]]; then\n'
                                           f'  for unit in {" ".join(unit for unit, _ in scopes)}; do grep -qx "$unit" "$FAKE_STOPPED" || echo "$unit loaded active running x"; done\n'
                                           'fi\n'
                                           'if [[ "$2" == stop ]]; then\n'
                                           '  echo "$3" >>"$FAKE_STOPPED"\n'
                                           '  head -n 1 "$FAKE_AFTER_STOPS" >"$FAKE_AVAILABLE"; sed -i 1d "$FAKE_AFTER_STOPS"\n'
                                           'fi\nexit 0\n')
        (bin_dir / "systemctl").chmod(0o755)
        used = "".join(f'[[ "$1" == {unit} ]] && echo {last} && return\n' for unit, last in scopes)
        code = ('available_gb() { cat "$FAKE_AVAILABLE"; }; hostname() { echo joinedpc; }\n'
                f'scope_last_used() {{\n{used}}}\n'
                f'args=(); can_offload=false; URGENT=""; SLOTS=2; MAX_QUEUE_WAIT_SECONDS=2; OFFLOAD_OFF_NOTE_SECONDS=60\n'
                'heavy=0 kind="" slot_waited=0 memory_waited=0 offload_off_why="" keep_reason=""\n'
                f'{GATE_FUNCTION}\noffload_log() {{ echo "$*" >>"$FAKE_CALLS"; }}\n{stubs}\nqueue; echo "queue=$?"\n')
        env = dict(self.env, OFFLOAD_MAIN=main, PATH=f"{bin_dir}:{os.environ['PATH']}", FAKE_CALLS=str(self.dir / "calls"),
                   FAKE_AVAILABLE=str(self.dir / "available"), FAKE_STOPPED=str(self.dir / "stopped"),
                   FAKE_AFTER_STOPS=str(self.dir / "after_stops"))
        done = run_bash(code, env, check=False)
        calls = (self.dir / "calls").read_text() if (self.dir / "calls").exists() else ""
        return done.returncode, done.stdout, calls

    def stops(self, calls):
        return re.findall(r"--user stop (\S+)", calls)

    def test_a_host_short_of_memory_stops_its_idle_daemon_and_takes_the_run_without_waiting(self):
        status, out, calls = self.queue_on_a_full_host()
        self.assertEqual((status, out.strip()), (0, "queue=0"))
        self.assertEqual(self.stops(calls), ["fresence-gradle-T-1-1.scope"])
        self.assertIn("gradle_idle_daemon_stopped host=joinedpc unit=fresence-gradle-T-1-1.scope freed_gb=14", calls)

    def test_a_memory_refusal_stops_the_least_recently_used_daemon_and_keeps_the_warm_one_when_that_is_enough(self):
        status, out, calls = self.queue_on_a_full_host(available=5, scopes=(("fresence-gradle-new.scope", 900), ("fresence-gradle-old.scope", 100)),
                                                        after_stops=(16,))
        self.assertEqual((status, out.strip()), (0, "queue=0"))
        self.assertEqual(self.stops(calls), ["fresence-gradle-old.scope"])

    def test_two_idle_daemons_never_leave_a_run_refused_for_memory_and_go_oldest_first(self):
        status, out, calls = self.queue_on_a_full_host(available=0, scopes=(("fresence-gradle-new.scope", 900), ("fresence-gradle-old.scope", 100)),
                                                        after_stops=(3, 16))
        self.assertEqual((status, out.strip()), (0, "queue=0"))
        self.assertEqual(self.stops(calls), ["fresence-gradle-old.scope", "fresence-gradle-new.scope"])

    def test_an_unused_daemon_without_a_log_goes_before_one_that_was_used(self):
        status, _, calls = self.queue_on_a_full_host(available=2, scopes=(("fresence-gradle-used.scope", 50), ("fresence-gradle-bare.scope", 0)),
                                                      after_stops=(16,))
        self.assertEqual((status, self.stops(calls)), (0, ["fresence-gradle-bare.scope"]))

    def test_a_host_with_room_keeps_every_idle_daemon_it_has_room_for(self):
        status, _, calls = self.queue_on_a_full_host(available=24, scopes=(("fresence-gradle-a.scope", 1), ("fresence-gradle-b.scope", 2)))
        self.assertEqual((status, self.stops(calls)), (0, []))

    def test_idle_daemons_past_the_warm_sets_that_fit_are_stopped_before_the_run_queues(self):
        scopes = tuple((f"fresence-gradle-{n}.scope", n) for n in range(1, 4))
        status, _, calls = self.queue_on_a_full_host(available=4, scopes=scopes, after_stops=(4,))
        self.assertEqual((status, self.stops(calls)), (0, ["fresence-gradle-1.scope"]))

    def test_a_host_keeps_one_warm_set_whatever_its_memory(self):
        status, _, calls = self.queue_on_a_full_host(available=7, scopes=(("fresence-gradle-1.scope", 1),))
        self.assertEqual((status, self.stops(calls)), (0, []))

    def test_the_box_you_work_on_stops_an_idle_daemon_before_it_refuses_a_run_for_memory(self):
        status, out, calls = self.queue_on_a_full_host(main="/home/x/repo")
        self.assertEqual((status, out.strip()), (0, "queue=0"))
        self.assertEqual(self.stops(calls), ["fresence-gradle-T-1-1.scope"])

    def daemon_scope(self, unit, state, minutes_ago, command=("sleep", "600")):
        """A scope with one process; a daemon's log names its last registry state change and then, like a real idle
        daemon, a health check every 10 s up to now. state None is a process without a daemon log, "starting" a daemon
        that has served no build yet."""
        process = subprocess.Popen(command, stdin=subprocess.DEVNULL)
        self.addCleanup(process.wait)
        self.addCleanup(process.kill)
        group = self.dir / "cgroup" / unit
        group.mkdir(parents=True)
        (group / "cgroup.procs").write_text(f"{process.pid}\n")
        if state is not None:
            logs = self.dir / "gradle-home" / "daemon" / "9.9.0"
            logs.mkdir(parents=True, exist_ok=True)
            now = datetime.now().astimezone()
            stamp = lambda seconds_ago: (now - timedelta(seconds=seconds_ago)).strftime("%Y-%m-%dT%H:%M:%S.000%z")
            lines = [f"{stamp(minutes_ago * 60)} [DEBUG] [org.gradle.launcher.daemon.bootstrap.DaemonMain] Assuming the daemon was started"]
            if state != "starting":
                lines.append(f"{stamp(minutes_ago * 60)} [INFO] [org.gradle.launcher.daemon.server.DaemonRegistryUpdater] "
                             f"Marking the daemon as {state}, address: [x port:45899, addresses:[localhost/127.0.0.1]]")
            lines += [f"{stamp(s)} [DEBUG] [org.gradle.launcher.daemon.server.Daemon] Finished periodic daemon health check."
                      for s in range(minutes_ago * 60 - 10, -1, -10)]
            (logs / f"daemon-{process.pid}.out.log").write_text("\n".join(lines) + "\n")
        return unit

    def host_runs(self, runs, scopes, slots, after_stops):
        """Runs that wait at once in the queue of an offload host short of memory, beside the daemon scopes of earlier runs.

        runs are kinds ("" short); a run that leaves the queue keeps its slot until the test ends. The n-th stop of a scope
        leaves after_stops[n] GB available."""
        bin_dir = self.dir / "bin"
        bin_dir.mkdir()
        (self.dir / "available").write_text("2\n")
        (self.dir / "after_stops").write_text("".join(f"{gb}\n" for gb in after_stops))
        (self.dir / "stopped").write_text("")
        (bin_dir / "systemctl").write_text('#!/bin/bash\necho "$*" >>"$FAKE_CALLS"\n'
                                           'case "$2" in\n'
                                           f'  list-units) for unit in {" ".join(scopes)}; do grep -qx "$unit" "$FAKE_STOPPED" || echo "$unit loaded active running x"; done ;;\n'
                                           '  show) echo "/${*: -1}" ;;\n'
                                           '  stop) grep -qx "$3" "$FAKE_STOPPED" && exit 0; echo "$3" >>"$FAKE_STOPPED"; head -n 1 "$FAKE_AFTER_STOPS" >"$FAKE_AVAILABLE"; sed -i 1d "$FAKE_AFTER_STOPS" ;;\n'
                                           'esac\nexit 0\n')
        (bin_dir / "systemctl").chmod(0o755)
        cgroup_functions = "\n".join(re.search(rf"^{name}\(\) \{{\n.*?^\}}", script, re.M | re.S)[0].replace("/sys/fs/cgroup", str(self.dir / "cgroup"))
                                     for name in ("scope_last_used", "scope_has_client"))
        release = self.hold("release")[0]
        env = dict(self.env, OFFLOAD_MAIN="/home/x/repo/unsynced/offload", PATH=f"{bin_dir}:{os.environ['PATH']}",
                   GRADLE_USER_HOME=str(self.dir / "gradle-home"), FAKE_CALLS=str(self.dir / "calls"),
                   FAKE_AVAILABLE=str(self.dir / "available"), FAKE_STOPPED=str(self.dir / "stopped"),
                   FAKE_AFTER_STOPS=str(self.dir / "after_stops"))
        processes = []
        for kind in runs:
            code = (f'{cgroup_functions}\navailable_gb() {{ cat "$FAKE_AVAILABLE"; }}; hostname() {{ echo joinedpc; }}\n'
                    f'args=(); can_offload=false; URGENT=""; SLOTS={slots}; MAX_QUEUE_WAIT_SECONDS=8; OFFLOAD_OFF_NOTE_SECONDS=60\n'
                    f'heavy={int(bool(kind))} kind="{kind}" slot_waited=0 memory_waited=0 offload_off_why="" keep_reason=""\n'
                    f'{GATE_FUNCTION}\noffload_log() {{ echo "$*" >>"$FAKE_CALLS"; }}\n'
                    'queue; echo "queue=$?"; flock "$LOCKS/release" true\n')
            processes.append(subprocess.Popen(["bash", "-euc", prelude + code], env=env, text=True,
                                              stdout=subprocess.PIPE, stderr=subprocess.DEVNULL))
        started = [process.stdout.readline().strip() for process in processes]
        release.close()
        for process in processes:
            process.communicate(timeout=30)
        calls = (self.dir / "calls").read_text() if (self.dir / "calls").exists() else ""
        return started, calls

    def test_two_runs_waiting_for_memory_on_a_host_stop_its_two_idle_daemons_and_start(self):
        idle = [self.daemon_scope("fresence-gradle-a.scope", "idle", 20), self.daemon_scope("fresence-gradle-b.scope", "idle", 16)]
        started, calls = self.host_runs(["", ""], idle, slots=2, after_stops=(5, 16, 16))
        self.assertEqual(started, ["queue=0", "queue=0"])
        self.assertEqual(sorted(set(self.stops(calls))), idle)

    def test_runs_waiting_for_memory_beside_a_build_stop_the_idle_daemons_and_leave_the_busy_one(self):
        self.hold_slot(0, "other 8")
        os.utime(self.locks / "slot-0", (0, 0))
        busy = self.daemon_scope("fresence-gradle-busy.scope", "busy", 20)
        idle = [self.daemon_scope("fresence-gradle-a.scope", "idle", 20), self.daemon_scope("fresence-gradle-b.scope", "idle", 16)]
        for runs, after_stops in ((["", ""], (5, 16, 16)), (["testset", ""], (9, 20, 20))):
            with self.subTest(runs=runs):
                for name in ("calls", "stopped"):
                    (self.dir / name).unlink(missing_ok=True)
                shutil.rmtree(self.dir / "bin", ignore_errors=True)
                for ticket in self.locks.glob("ticket.*"):
                    ticket.unlink()
                for slot in (1, 2):
                    (self.locks / f"slot-{slot}").unlink(missing_ok=True)
                (self.locks / "heavy-started").unlink(missing_ok=True)
                started, calls = self.host_runs(runs, [busy, *idle], slots=3, after_stops=after_stops)
                self.assertEqual(started, ["queue=0", "queue=0"])
                self.assertEqual(sorted(set(self.stops(calls))), idle)

    def test_a_build_runs_here_and_a_fresh_or_client_or_starting_daemon_is_left(self):
        self.hold_slot(0, "other 3")
        os.utime(self.locks / "slot-0", (0, 0))
        left = [self.daemon_scope("fresence-gradle-fresh.scope", "idle", 0),
                self.daemon_scope("fresence-gradle-client.scope", None, 20, command=("bash", "-c", "exec -a gradlew sleep 600")),
                self.daemon_scope("fresence-gradle-starting.scope", "starting", 20)]
        idle = self.daemon_scope("fresence-gradle-idle.scope", "idle", 20)
        started, calls = self.host_runs([""], [*left, idle], slots=2, after_stops=(16,))
        self.assertEqual(started, ["queue=0"])
        self.assertEqual(self.stops(calls), [idle])

    def idle_flag(self, main, available):
        code = f'available_gb() {{ echo {available}; }}\ndaemon_idle_flag'
        return run_bash(code, dict(self.env, OFFLOAD_MAIN=main)).stdout.strip()

    def test_a_host_under_12_gb_free_starts_its_daemons_with_a_20_minute_idle_timeout(self):
        self.assertEqual(self.idle_flag("/h/repo/unsynced/offload", 11), "-Dorg.gradle.daemon.idletimeout=1200000")

    def test_a_host_with_room_or_the_box_you_work_on_keeps_the_default_idle_timeout(self):
        self.assertEqual(self.idle_flag("/h/repo/unsynced/offload", 12), "")
        self.assertEqual(self.idle_flag("/h/repo", 2), "")

    def test_the_last_use_of_a_scope_is_the_newest_idle_change_of_its_daemons_not_their_health_checks(self):
        home = self.dir / "gradle-home" / "daemon" / "9.0"
        home.mkdir(parents=True)
        for pid, used in ((11, 500), (12, 700), (13, 900)):
            stamp = datetime.fromtimestamp(used).astimezone().strftime("%Y-%m-%dT%H:%M:%S.000%z")
            (home / f"daemon-{pid}.out.log").write_text(
                f"{stamp} [INFO] [org.gradle.launcher.daemon.server.DaemonRegistryUpdater] Marking the daemon as idle, address: [x]\n"
                f"{stamp} [DEBUG] [org.gradle.launcher.daemon.server.Daemon] Finished periodic daemon health check.\n")
        bin_dir = self.dir / "bin"
        bin_dir.mkdir()
        (bin_dir / "systemctl").write_text('#!/bin/bash\necho /nonexistent\n')
        (bin_dir / "systemctl").chmod(0o755)
        cgroup = self.dir / "cgroup"
        (cgroup / "nonexistent").mkdir(parents=True)
        (cgroup / "nonexistent" / "cgroup.procs").write_text("11\n12\n")
        function = re.search(r"^scope_last_used\(\) \{\n.*?^\}", script, re.M | re.S)[0]
        code = function.replace("/sys/fs/cgroup", str(cgroup)) + "\nscope_last_used u.scope"
        done = run_bash(code, dict(self.env, GRADLE_USER_HOME=str(self.dir / "gradle-home"), PATH=f"{bin_dir}:{os.environ['PATH']}"))
        self.assertEqual(done.stdout.strip(), "700")

    def test_the_normal_path_builds_here_and_prints_no_gate_line(self):
        status, out, err = self.queue()
        self.assertEqual((status, out), (0, self.HERE))
        self.assertNotIn("gate_local_refused", err)

    def test_a_queue_set_environment_does_not_switch_off_the_local_gate(self):
        with mock.patch.dict(os.environ, {"FRESENCE_GRADLE_LOOP": "1", "FRESENCE_GATE_OFF": "1", "FRESENCE_OFFLOAD_FIRST": "1"}):
            self.setUp()
        self.set_box(mem_gb=3, load=0.5)
        status, out, err = self.queue()
        self.assertIn("gate_local_refused", err)

    def test_low_available_memory_sends_a_short_run_to_a_host_and_names_the_values(self):
        self.set_box(mem_gb=3, load=0.5)
        status, out, err = self.queue()
        self.assertEqual((status, out), (0, self.HOST))
        self.assertEqual(err.count("gate_local_refused"), 1)
        self.assertIn("gate_local_refused mem_available_gb=3.0 load1=0.5", err)

    def test_high_load_sends_a_short_run_to_a_host(self):
        self.set_box(mem_gb=16, load=5000)
        status, out, err = self.queue()
        self.assertEqual((status, out), (0, self.HOST))
        self.assertIn("gate_local_refused mem_available_gb=16.0 load1=5000", err)

    def test_a_heavy_run_goes_to_a_host_under_the_gate_with_room_by_its_own_floor(self):
        self.set_box(mem_gb=5.5, load=0.5)
        self.assertEqual(self.queue(heavy=True)[:2], (0, self.HOST))

    def test_the_gate_off_switch_builds_here_in_a_loaded_box(self):
        self.set_box(mem_gb=1, load=5000)
        status, out, err = self.queue(env={"FRESENCE_GATE_OFF": "1"})
        self.assertEqual((status, out), (0, self.HERE))
        self.assertNotIn("gate_local_refused", err)

    def test_the_thresholds_are_overridable(self):
        self.set_box(mem_gb=3, load=5000)
        self.assertEqual(self.queue(env={"FRESENCE_GATE_MIN_MEM_GB": "2", "FRESENCE_GATE_MAX_LOAD_PER_CORE": "100000"})[:2], (0, self.HERE))
        self.assertEqual(self.queue(env={"FRESENCE_GATE_MIN_MEM_GB": "2"})[:2], (0, self.HOST))
        self.assertEqual(self.queue(env={"FRESENCE_GATE_MAX_LOAD_PER_CORE": "100000"})[:2], (0, self.HOST))

    def test_exactly_the_floor_and_the_load_limit_still_build_here(self):
        self.set_box(mem_gb=6, load=2 * len(os.sched_getaffinity(0)))
        self.assertEqual(self.queue()[:2], (0, self.HERE))

    def test_with_every_host_taken_the_run_waits_without_a_local_slot_and_gives_up_naming_the_gate(self):
        self.set_box(mem_gb=3, load=0.5)
        self.hold("offload-pc-0", "offload-pc-1")
        status, out, err = self.queue(wait=2)
        self.assertEqual(status, 3)
        self.assertNotIn("offload=", "\n".join(out))
        self.assertEqual(err.count("gate_local_refused mem_available_gb=3.0"), 2)
        self.assertIn("giving up: gate_local_refused", err)
        self.assertNotIn("waiting for a slot", err)

    def test_a_gated_run_that_no_host_takes_names_why_each_host_refused_it(self):
        self.set_box(mem_gb=3, load=0.5)
        self.hold("offload-pc-0", "offload-pc-1")
        status, _, err = self.queue(wait=3, place_note=2)
        self.assertEqual(status, 3)
        self.assertIn("no offload host has a place after 2s: pc=slots_busy", err)

    def test_a_host_that_cannot_be_reached_is_named_as_such_not_as_busy(self):
        self.set_box(mem_gb=3, load=0.5)
        status, _, err = self.queue(wait=3, place_note=2, stubs="offload_reachable() { false; }")
        self.assertEqual(status, 3)
        self.assertIn("no offload host has a place after 2s: pc=unreachable", err)

    def test_a_host_without_go_is_named_for_a_core_run(self):
        self.set_box(mem_gb=3, load=0.5)
        status, _, err = self.queue(wait=3, place_note=2, stubs="needs_go() { true; }; host_has_go() { false; }")
        self.assertEqual(status, 3)
        self.assertIn("no offload host has a place after 2s: pc=no_go", err)

    def test_a_run_a_host_takes_at_once_prints_no_refusal_line(self):
        self.set_box(mem_gb=3, load=0.5)
        status, out, err = self.queue(place_note=1)
        self.assertEqual((status, out), (0, self.HOST))
        self.assertNotIn("no offload host has a place", err)

    def test_a_run_that_cannot_leave_waits_for_the_gate_to_clear_and_then_builds_here(self):
        self.set_box(mem_gb=3, load=0.5)
        threading.Timer(1.5, self.set_box, args=(16, 0.5)).start()
        status, out, err = self.queue(can_offload=False, wait=20)
        self.assertEqual((status, out), (0, self.HERE))
        self.assertEqual(err.count("gate_local_refused"), 1)

    def test_a_run_waiting_for_a_host_is_placed_when_a_host_frees_up(self):
        self.set_box(mem_gb=3, load=0.5)
        handles = self.hold("offload-pc-0", "offload-pc-1")
        threading.Timer(1.5, lambda: [handle.close() for handle in handles]).start()
        status, out, _ = self.queue(wait=20)
        self.assertEqual(status, 0)
        self.assertEqual(out[0], "offload=true host=pc")

    def test_the_gate_never_applies_on_an_offload_host(self):
        self.set_box(mem_gb=1, load=5000)
        status, out, _ = self.queue(env={"OFFLOAD_MAIN": "/home/x/repo/unsynced/offload"})
        self.assertEqual((status, out), (0, self.HERE))

    def test_the_gate_names_whether_memory_load_or_both_refused(self):
        for mem_gb, load, cause in ((2, 1, "mem"), (16, 5000, "load"), (2, 5000, "mem+load")):
            with self.subTest(cause=cause):
                self.set_box(mem_gb=mem_gb, load=load)
                done = run_bash(f'{GATE_FUNCTION}\ngate_active() {{ true; }}\ngate_local_refused; echo "$gate_cause"', self.env)
                self.assertEqual(done.stdout.strip(), cause)

    def test_the_wait_detail_is_the_gate_cause_for_gate_reasons_and_a_dash_for_the_others(self):
        self.set_box(mem_gb=16, load=5000)
        code = (f'{GATE_FUNCTION}\ngate_active() {{ true; }}\nlane_cap_reached() {{ false; }}\n'
                'echo "$(wait_detail gate) $(wait_detail no_host) $(wait_detail ticket)"')
        self.assertEqual(run_bash(code, self.env).stdout.strip(), "load load -")

    def test_the_dominant_detail_is_taken_within_the_dominant_reason_only(self):
        code = ('declare -A wait_by_detail=(["gate/mem"]=5 ["gate/load"]=9 ["ticket/-"]=50 ["gate/need"]=2)\n'
                'echo "$(dominant_wait_detail gate) $(dominant_wait_detail ticket) $(dominant_wait_detail slot_cap)"')
        self.assertEqual(run_bash(code, self.env).stdout.strip(), "load - -")

    def test_unreadable_meminfo_or_loadavg_does_not_gate(self):
        (self.dir / "meminfo").unlink()
        self.assertEqual(self.queue()[:2], (0, self.HERE))

    def test_a_third_lane_build_goes_to_a_free_host_while_two_lane_builds_run_here(self):
        self.hold_slot(0, "lane")
        self.hold_slot(1, "lane")
        status, out, err = self.queue(slots=3)
        self.assertEqual((status, out[0]), (0, "offload=true host=pc"))
        self.assertIn("gate_local_refused lane_builds=2 max=2", err)
        self.assertFalse((self.locks / "slot-2").exists())

    def test_a_third_lane_build_waits_for_a_lane_slot_when_no_host_is_free_and_gives_up_naming_the_cap(self):
        self.hold_slot(0, "lane")
        self.hold_slot(1, "lane")
        self.hold("offload-pc-0", "offload-pc-1")
        status, out, err = self.queue(slots=3, wait=2)
        self.assertEqual(status, 3)
        self.assertNotIn("offload=", "\n".join(out))
        self.assertFalse((self.locks / "slot-2").exists())
        self.assertIn("giving up: gate_local_refused lane_builds=2 max=2", err)

    def test_a_waiting_lane_build_starts_here_once_a_lane_build_ends_and_marks_its_slot(self):
        first = self.hold_slot(0, "lane")
        self.hold_slot(1, "lane")
        threading.Timer(1.5, first.close).start()
        status, out, _ = self.queue(can_offload=False, slots=3, wait=20)
        self.assertEqual((status, out[0]), (0, "offload=false host="))
        self.assertEqual((self.locks / "slot-0").read_text().splitlines()[0].split()[0], "lane")
        self.assertFalse((self.locks / "slot-2").exists())

    def test_the_landing_queues_own_run_is_not_counted_and_not_capped(self):
        self.hold_slot(0, "lane")
        self.hold_slot(1, "lane")
        status, out, err = self.queue(urgent="1", slots=3)
        self.assertEqual((status, out[0]), (0, "offload=false host="))
        self.assertNotIn("gate_local_refused", err)
        self.assertEqual((self.locks / "slot-2").read_text().splitlines()[0].split()[0], "other")

    def test_the_master_loops_run_is_not_counted_and_not_capped(self):
        self.hold_slot(0, "lane")
        self.hold_slot(1, "lane")
        status, out, err = self.queue(slots=3, env={"LOOP": "1"})
        self.assertEqual((status, out[0]), (0, "offload=false host="))
        self.assertNotIn("gate_local_refused", err)

    def test_builds_of_the_queue_and_the_loop_do_not_use_up_the_lane_cap(self):
        self.hold_slot(0, "lane")
        self.hold_slot(1, "other")
        status, out, err = self.queue(slots=3)
        self.assertEqual((status, out[0]), (0, "offload=false host="))
        self.assertNotIn("gate_local_refused", err)

    def test_the_mark_of_a_slot_nobody_holds_counts_for_nothing(self):
        (self.locks / "slot-0").write_text("lane\n")
        (self.locks / "slot-1").write_text("lane\n")
        status, out, _ = self.queue(slots=3)
        self.assertEqual((status, out[0]), (0, "offload=false host="))

    def test_the_gate_off_switch_lifts_the_lane_cap(self):
        self.hold_slot(0, "lane")
        self.hold_slot(1, "lane")
        status, out, err = self.queue(slots=3, env={"FRESENCE_GATE_OFF": "1"})
        self.assertEqual((status, out[0]), (0, "offload=false host="))
        self.assertNotIn("gate_local_refused", err)

    def test_the_lane_cap_is_an_env_knob(self):
        self.hold_slot(0, "lane")
        self.hold_slot(1, "lane")
        self.assertEqual(self.queue(slots=3, env={"FRESENCE_GATE_MAX_LANE_BUILDS": "3"})[1][0], "offload=false host=")
        self.assertEqual(self.queue(slots=3, env={"FRESENCE_GATE_MAX_LANE_BUILDS": "1"})[1][0], "offload=true host=pc")

    def test_the_lane_cap_never_applies_on_an_offload_host(self):
        self.hold_slot(0, "lane")
        self.hold_slot(1, "lane")
        status, out, _ = self.queue(slots=3, env={"OFFLOAD_MAIN": "/home/x/repo/unsynced/offload"})
        self.assertEqual((status, out[0]), (0, "offload=false host="))

    def test_stop_ends_the_daemons_last_used_from_this_checkout_only(self):
        mine, other = self.dir / "client", self.dir / "other" / "client"
        mine.mkdir()
        other.mkdir(parents=True)
        daemon = "exec -a org.gradle.launcher.daemon.bootstrap.GradleDaemon sleep 60"
        procs = [subprocess.Popen(["bash", "-c", daemon], cwd=cwd) for cwd in (mine, other)]
        self.addCleanup(lambda: [proc.kill() for proc in procs])
        time.sleep(0.3)
        done = run_bash(f'offload_log() {{ :; }}\nROOT="{self.dir}"\nstop_daemons', self.env)
        self.assertIn("stopped 1 gradle daemon(s)", done.stdout)
        self.assertEqual(procs[0].wait(timeout=5), -15)
        self.assertIsNone(procs[1].poll())


class OffloadTimingTest(unittest.TestCase):
    """One journal line per offloaded run that says where its wall time went."""

    def run_host(self, host_output, slot_waited=0, memory_waited=0):
        with tempfile.TemporaryDirectory() as tmp:
            Path(tmp, "run.log").write_text("")
            code = ('offload_log() { echo "$*" >>"$TMP/journal"; }; offload_flat() { echo "$1"; }; push_tree() { echo c0ffee; }\n'
                    'snapshot_run() { return 1; }; host_script() { :; }; pull_results() { echo pulled >>"$TMP/journal"; }\n'
                    f'on_host() {{ {host_output}; }}\n'
                    'OFFLOAD_UNREACHED=70 OFFLOAD_START_STALL_SECONDS=100 OFFLOAD_STALL_SECONDS=100 OFFLOAD_HOST=joinedpc\n'
                    f'quiet=false run_log="$TMP/run.log" LOCKS="$TMP/locks" offload_failure="" slot_waited={slot_waited} memory_waited={memory_waited}\n'
                    'run_offloaded :screens:compileKotlinJvm\n')
            run_bash(code, dict(os.environ, TMP=tmp, ROOT=tmp))
            return Path(tmp, "journal").read_text().splitlines()

    def test_the_finished_line_names_every_step_and_the_gradle_seconds_of_the_host_log(self):
        journal = self.run_host('echo "BUILD SUCCESSFUL in 1m 6s"; echo "tools/build/gradle: waited 3s for a slot"; '
                                'echo "tools/build/gradle: host_timing prep_s=2 results=1"', slot_waited=4, memory_waited=1)
        finished = next(line for line in journal if line.startswith("offload_run_finished"))
        fields = dict(re.findall(r"(\w+)=(\S+)", finished))
        self.assertEqual({k: fields[k] for k in ("status", "wait_s", "gradle_s", "host_prep_s", "host_wait_s")},
                         {"status": "0", "wait_s": "5", "gradle_s": "66", "host_prep_s": "2", "host_wait_s": "3"})
        for key in ("lead_s", "push_s", "host_s", "pull_s"):
            self.assertRegex(fields[key], r"^\d+$", key)
        self.assertNotIn("results", finished)
        self.assertEqual(sum(line.startswith("offload_run_finished") for line in journal), 1)

    def test_every_build_line_of_a_batch_counts_and_hours_minutes_and_seconds_add_up(self):
        journal = self.run_host('echo "BUILD SUCCESSFUL in 6s"; echo "BUILD FAILED in 1h 2m 3s"; echo "tools/build/gradle: host_timing prep_s=0 results=1"')
        self.assertIn("gradle_s=3729", next(line for line in journal if line.startswith("offload_run_finished")))

    def test_a_run_without_a_build_dir_on_the_host_pulls_nothing(self):
        journal = self.run_host('echo "BUILD SUCCESSFUL in 6s"; echo "tools/build/gradle: host_timing prep_s=1 results=0"')
        self.assertNotIn("pulled", journal)

    def test_a_run_whose_host_left_a_build_dir_or_no_timing_line_still_pulls_back(self):
        for line in ('echo "tools/build/gradle: host_timing prep_s=1 results=1"', "true"):
            with self.subTest(line=line):
                self.assertIn("pulled", self.run_host(line))


class ArgumentPrologueTest(unittest.TestCase):
    """The top of tools/build/gradle, which rewrites the arguments before anything is queued."""

    PROLOGUE = re.search(r"^reuse=true\n.*?(?=^SLOTS=)", script, re.M | re.S)[0]

    def test_a_headless_agent_uses_the_same_slot_and_hush_files_as_the_desktop(self):
        runtime = Path(f"/run/user/{os.getuid()}")
        if not runtime.is_dir() or runtime.stat().st_uid != os.getuid():
            self.skipTest("no login runtime directory")
        for tool, end in (("build/gradle", "HUSH_POLL_SECONDS="), ("test/verify", "HUSH_POLL_SECONDS=")):
            source = (TOOLS.parent / tool).read_text().split(end, 1)[0]
            prologue = "\n".join(line for line in source.splitlines() if "XDG_RUNTIME_DIR" in line or line.startswith("HUSH="))
            for xdg in ("", "/tmp/test-runtime"):
                with self.subTest(tool=tool, xdg=xdg):
                    path = subprocess.check_output(["bash", "-euc", prologue + '\necho "$HUSH"'], env={**os.environ, "XDG_RUNTIME_DIR": xdg}, text=True)
                    self.assertEqual(Path(path.strip()), Path(xdg or runtime) / "fresence-gradle/hush")

    def run_prologue(self, *args, **env):
        base = {k: v for k, v in os.environ.items() if not k.startswith("FRESENCE_")}
        code = f'set -euo pipefail\n{self.PROLOGUE}\nfake_gradle() {{ printf "%s\\n" "$@"; return 7; }}\nfake_gradle "$@"'
        return subprocess.run(["bash", "-c", code, "test", *args], env={**base, **env}, text=True, capture_output=True, timeout=30)

    def test_a_lane_run_reaches_gradle_with_its_task_and_keeps_the_exit_status(self):
        done = self.run_prologue(":screens:jvmTest", "--tests", "A")
        self.assertEqual(done.stderr, "")
        self.assertEqual(done.stdout.splitlines(), [":screens:jvmTest", "--tests", "A"])
        self.assertEqual(done.returncode, 7)

    def test_an_export_tree_without_git_never_marks_a_host_lost(self):
        line = re.search(r'^\[\[ -e "\$ROOT/\.git" \]\].*$', script, re.M)[0]
        code = f'offload_off_why=""\n{line}\necho "$offload_off_why"'
        with tempfile.TemporaryDirectory() as tree:
            self.assertEqual(run_bash(code, {**os.environ, "ROOT": tree}).stdout.strip(), "this tree is not a git checkout")
            (Path(tree) / ".git").write_text("gitdir: elsewhere\n")
            self.assertEqual(run_bash(code, {**os.environ, "ROOT": tree}).stdout.strip(), "")

    def test_the_test_filters_become_system_properties_and_no_reuse_is_dropped(self):
        done = self.run_prologue("--no-reuse", "-PskipTests=A", ":screens:jvmTest")
        self.assertEqual(done.stdout.splitlines(), ["-Dfresence.skipTests=A", ":screens:jvmTest"])


class LongSkipListTest(unittest.TestCase):
    """A list of stored passes past the 128 KB of one argument (MAX_ARG_STRLEN) travels in a file."""

    LONG = ",".join(f"ViewerTest#a passed method {n:05d} of a partly run class" for n in range(3000))
    ARG = f"-Dfresence.skipTests={LONG}"

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.work = Path(self.tmp.name)
        self.env = dict(environ_without_fresence(), FRESENCE_INIT_SCRIPT_DIR=str(self.work / "harness"))
        self.assertGreater(len(self.ARG), 128 * 1024)

    def bash(self, code):
        (self.work / "run.sh").write_text(prelude + code)
        return subprocess.run(["bash", "-eu", str(self.work / "run.sh")], env=self.env, text=True, capture_output=True, timeout=30)

    def with_list(self, code):
        (self.work / "list").write_text(self.LONG)
        return self.bash(f'long="-Dfresence.skipTests=$(<"{self.work}/list")"\n{code}')

    def test_a_long_skip_list_no_longer_ends_an_exec_with_argument_list_too_long(self):
        done = self.with_list('/bin/true "$long" || echo "plain $?"\nargs_with_list_files "$long" :screens:jvmTest\n'
                              'bash -c \'printf "%s\\n" "$@"\' _ "${filed_args[@]}"')
        out = done.stdout.splitlines()
        self.assertEqual(out[0], "plain 126", done.stderr)
        name, _, path = out[1].partition("=@")
        self.assertEqual((name, out[2]), ("-Dfresence.skipTests", ":screens:jvmTest"))
        self.assertEqual(Path(path).read_text(), self.LONG)
        self.assertEqual(build_digest.unfiled(out[1:])[0], self.ARG)

    def test_a_long_skip_list_passed_as_a_file_is_a_list_again_inside_the_script(self):
        (self.work / "list").write_text(self.LONG)
        prologue = ArgumentPrologueTest.PROLOGUE
        done = self.bash(f'set -- "-PskipTests=@{self.work}/list"\n{prologue}\nprintf "%s" "$1"')
        self.assertEqual(done.stdout, self.ARG, done.stderr)

    def test_a_long_skip_list_reaches_the_verify_of_a_host_script_through_a_file(self):
        repo = self.work / "repo"
        (repo / "tools/build").mkdir(parents=True)
        (repo / "tools/build/gradle").write_text("args_with_list_files() { :; }\n")
        git = ["git", "-C", str(repo), "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "-c", "core.hooksPath=/dev/null"]
        for command in (["init", "-q"], ["add", "-A"], ["commit", "-qm", "x"]):
            subprocess.run(git + command, check=True, capture_output=True)
        done = self.with_list(f'ROOT="{repo}" record_export=false RUN_ID=r MEMORY_MAX=1G OFFLOAD_DIR=x OFFLOAD_UNREACHED=255 OFFLOAD_GO_PATH=g OFFLOAD_RUST_PATH=r\n'
                              'host_stop_orphans() { :; }; host_cache_env() { :; }; peak_table() { :; }; background_run() { return 1; }\n'
                              'host_script HEAD id1 "$long" :screens:jvmTest')
        lines = done.stdout.splitlines()
        verify = next(line for line in lines if 'bash "$copy"' in line)
        self.assertLess(max(len(word) for word in verify.split()), 1000, done.stderr)
        host = self.work / "host"
        host.mkdir()
        write = "\n".join(line for line in lines if line.startswith(("mkdir -p unsynced/out", "printf %s ")))
        argv = verify.split("-- ", 1)[1].rsplit(" &", 1)[0]
        (host / "host.sh").write_text(f"{write}\nprintf '%s\\n' {argv}")
        ran = subprocess.run(["bash", "-eu", "host.sh"], cwd=host, text=True, capture_output=True, check=True)
        self.assertEqual(build_digest.unfiled(ran.stdout.splitlines())[0], self.ARG)

    def test_a_tree_from_before_the_list_files_still_gets_the_list_itself(self):
        done = self.bash('ROOT=/nonexistent record_export=false RUN_ID=r MEMORY_MAX=1G OFFLOAD_DIR=x OFFLOAD_UNREACHED=255 OFFLOAD_GO_PATH=g OFFLOAD_RUST_PATH=r\n'
                         'host_stop_orphans() { :; }; host_cache_env() { :; }; peak_table() { :; }; background_run() { return 1; }\n'
                         'host_script HEAD id1 -Dfresence.skipTests=ATest')
        self.assertIn(" -Dfresence.skipTests=ATest ", done.stdout, done.stderr)


class InitScriptFilterTest(unittest.TestCase):
    INIT = TOOLS.parent.joinpath("test/skip-tests.init.gradle").read_text()

    def test_a_tests_filter_narrows_the_task_filter_like_native_tests(self):
        wanted = self.INIT[self.INIT.index("wanted.get()"):]
        self.assertIn("commandLineIncludePatterns", wanted)
        self.assertNotIn("includeTestsMatching", wanted)


class WatchShTest(unittest.TestCase):
    WATCH = Path(__file__).resolve().parent / "offload.d/watch.sh"

    def test_the_ssh_session_ends_when_the_host_script_kills_the_watcher_not_when_its_sleep_does(self):
        with tempfile.TemporaryDirectory() as tmp:
            shims = Path(tmp) / "bin"
            shims.mkdir()
            ready = Path(tmp) / "ready"
            os.mkfifo(ready)
            shim = shims / "sleep"
            shim.write_text(f'#!/bin/sh\necho >"{ready}"\nexec /bin/sleep 6\n')
            shim.chmod(0o755)
            run = subprocess.Popen(["/bin/sleep", "60"])
            try:
                watcher = subprocess.Popen(["bash", str(self.WATCH), str(run.pid), str(os.getpid())],
                                           stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                           env={**os.environ, "PATH": f"{shims}:{os.environ['PATH']}"})
                ready.read_text()
                started = time.monotonic()
                watcher.terminate()
                watcher.communicate(timeout=30)
                self.assertLess(time.monotonic() - started, 2)
            finally:
                run.kill()
                run.wait()


class SlotAccountingTest(unittest.TestCase):
    """Slots follow the measured memory of a build kind: the peak table, the derived cap, the memory promised to starting builds."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name).resolve()
        self.locks = self.dir / "locks"
        self.locks.mkdir()
        self.env = dict(os.environ, LOCKS=str(self.locks), FRESENCE_KIND_PEAKS="", RUN_ROOT=str(self.dir))
        self.now = int(time.time())

    def bash(self, code, **env):
        return run_bash(f"date() {{ echo {self.now}; }}\nlane_run() {{ return 1; }}\n" + code, dict(self.env, **env), check=False)

    def row(self, host="local", heavy=0, args="--tests X", peak_mib=1024):
        return "\t".join(["1", "gradle", "id", "-", "0", "0", "0", "9", host, str(heavy), "0", "wt", args, str(peak_mib)]) + "\n"

    def history(self, *rows):
        (self.dir / "runs.tsv").write_text("".join(rows))
        return self.bash(f"history_peaks {self.dir}/runs.tsv").stdout.strip()

    def test_a_kind_with_five_local_runs_gets_its_75th_percentile_rounded_up_to_gb(self):
        rows = [self.row(peak_mib=mib) for mib in (1000, 2000, 3000, 4000, 5000, 9000)]
        self.assertEqual(self.history(*rows), "short=5")

    def test_a_kind_with_fewer_runs_a_remote_run_or_a_run_without_a_peak_has_no_entry(self):
        rows = [self.row()] * 4 + [self.row(host="joinedpc")] * 9 + [self.row(peak_mib="-")] * 9
        self.assertEqual(self.history(*rows), "")

    def test_kinds_are_told_apart_by_the_arguments_of_the_run(self):
        heavy = lambda args, mib: [self.row(heavy=1, args=args, peak_mib=mib)] * 5
        rows = heavy(":screens:jvmTest", 8192) + heavy(":screens:recordRoborazziJvm --tests X", 6144) + heavy(":app:assembleDev", 5120)
        self.assertEqual(self.history(*rows), "assemble=5,snapshot=6,testset=8")

    def test_nothing_measured_keeps_the_fixed_slot_cap_and_the_constant_peaks(self):
        done = self.bash('echo "$(derived_slot_cap) $(kind_peak_gb short) $(kind_peak_gb testset)"')
        self.assertEqual(done.stdout.strip(), f"{self.slot_fallback()} {PEAK_GB['short']} {PEAK_GB['testset']}")

    def slot_fallback(self):
        return int(re.search(r"^SLOT_CAP_FALLBACK=(\d+)", script, re.M)[1])

    def test_a_measured_peak_replaces_the_constant_and_the_cap_follows_the_cores_within_2_and_4(self):
        cap = lambda cores: self.bash(f'nproc() {{ echo {cores}; }}\nderived_slot_cap; kind_peak_gb testset',
                                      FRESENCE_KIND_PEAKS="short=3,testset=7").stdout.split()
        self.assertEqual(cap(4), ["2", "7"])
        self.assertEqual(cap(12), ["3", "7"])
        self.assertEqual(cap(64), ["4", "7"])

    def test_the_fixed_slots_variable_stays_the_cap_and_the_derived_cap_serves_when_it_is_unset(self):
        own = lambda slots: self.bash(f'nproc() {{ echo 12; }}; SLOTS={slots} LOOP="" URGENT=""\nown_slots', FRESENCE_KIND_PEAKS="short=3").stdout.strip()
        self.assertEqual(own("5"), "5")
        self.assertEqual(own('""'), "3")

    def hold_starting(self, slot, mark, gb, age):
        lock = open(self.locks / f"slot-{slot}", "w")
        self.addCleanup(lock.close)
        lock.write(f"{mark} {gb}\n")
        lock.flush()
        fcntl.flock(lock, fcntl.LOCK_EX)
        stamp = self.now - age
        os.utime(self.locks / f"slot-{slot}", (stamp, stamp))

    def test_a_build_promises_its_peak_less_what_its_ramp_has_shown_and_nothing_after_the_ramp(self):
        self.hold_starting(0, "lane", 8, age=0)
        self.hold_starting(1, "other", 6, age=45)
        self.hold_starting(2, "other", 9, age=100)
        self.assertEqual(self.bash("reserved_gb").stdout.strip(), "11")
        self.assertEqual(self.bash("available_gb() { echo 16; }; free_gb").stdout.strip(), "5")

    def test_a_slot_file_nobody_holds_promises_nothing_and_free_memory_is_never_negative(self):
        (self.locks / "slot-0").write_text("lane 9\n")
        self.assertEqual(self.bash("reserved_gb").stdout.strip(), "0")
        self.hold_starting(1, "lane", 9, age=0)
        self.assertEqual(self.bash("available_gb() { echo 4; }; free_gb").stdout.strip(), "0")

    def start(self, **env):
        code = ('date() { echo 1000; }; stat() { echo 1000; }; available_gb() { echo 10; }; SLOTS=3; kind=short; heavy=0\n'
                'if acquire_with_memory; then echo took; read -r _ || true; else echo refused; fi\n')
        return subprocess.Popen(["bash", "-euc", prelude + "lane_run() { return 1; }\n" + code, "test"], env=dict(self.env, **env),
                                text=True, stdin=subprocess.PIPE, stdout=subprocess.PIPE)

    def decisions(self, *starts):
        answers = [start.stdout.readline().strip() for start in starts]
        for start in starts:
            start.stdin.close()
            start.stdout.close()
            start.wait()
        return sorted(answers)

    def test_two_simultaneous_starts_are_not_both_admitted_on_memory_that_covers_one(self):
        self.assertEqual(self.decisions(self.start(FRESENCE_KIND_PEAKS="short=5"), self.start(FRESENCE_KIND_PEAKS="short=5")),
                         ["refused", "took"])

    def test_two_simultaneous_starts_are_both_admitted_when_the_memory_covers_both(self):
        self.assertEqual(self.decisions(self.start(FRESENCE_KIND_PEAKS="short=2"), self.start(FRESENCE_KIND_PEAKS="short=2")),
                         ["took", "took"])

    def test_a_host_takes_as_many_short_builds_as_its_memory_covers_between_2_and_4(self):
        slots = lambda gb: self.bash(f'host_memory_gb() {{ echo {gb}; }}\nhost_short_slots | tr "\\n" " "', FRESENCE_KIND_PEAKS="short=3").stdout.strip()
        self.assertEqual(slots(16), "1 0")
        self.assertEqual(slots(18), "2 1 0")
        self.assertEqual(slots(64), "3 2 1 0")
        self.assertEqual(self.bash('host_memory_gb() { echo 64; }\nhost_short_slots | tr "\\n" " "').stdout.strip(), "1 0")


class CoreSpreadTest(unittest.TestCase):
    CORE = ":core:test --tests *Media* --tests *Feed* --rerun"
    CLASSES = {"c.MediaScenarioTest": 110, "c.FeedScenarioTest": 100, "c.FeedKeyScenarioTest": 45, "c.TinyTest": 1}

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        (self.root / "unsynced/check").mkdir(parents=True)
        stamp = datetime.now(tz=None).astimezone().astimezone(tz=__import__("datetime").timezone.utc).strftime("%Y-%m-%dT%H:%M:%S+00:00")
        (self.root / "unsynced/check/costs.tsv").write_text("time\tstamp\tkind\ttask\tname\tseconds\toutcome\n" + "".join(
            f"{stamp}\tS-1\tclass\t:core:test\t{name}\t{seconds}\tpass\n" for name, seconds in self.CLASSES.items()))
        self.env = environ_without_fresence()
        self.env.update(PRIMARY_OFFLOAD_HOST="other-host", SNAPSHOT_PROBE="", LOOP="", URGENT="", RECORDING="", ROOT="/repo",
                        HARNESS=str(Path(__file__).resolve().parents[2]), RUN_ROOT=str(self.root), OFFLOAD_MAIN="/repo")

    def bash(self, code, *args, env=None, zero="test"):
        stub = f'run_log="$RUN_ROOT/run.log"; : >"$run_log"; heavy_places() {{ echo "${{PLACES:-1 1}}"; }}\nargs=("$@")\n'
        return subprocess.run(["bash", "-euc", prelude + stub + code, zero, *args], env={**self.env, **(env or {})}, text=True, capture_output=True, timeout=30)

    def test_a_filtered_core_call_is_a_candidate_and_other_calls_are_not(self):
        accepted = self.bash('spread_filters "$@" && printf "%s\\n" "${spread_tests[@]}"', *self.CORE.split())
        self.assertEqual(accepted.stdout.split(), ["*Media*", "*Feed*"])
        for call in (":screens:jvmTest --tests *Media*", ":core:test", ":core:test :screens:jvmTest --tests *A*", "-PimpactLog=/x :core:test --tests *A*",
                     ":core:test --tests *A* -x compileKotlin", ":core:test --tests *A* -PtestShard=1/2"):
            self.assertNotEqual(self.bash('spread_filters "$@"', *call.split()).returncode, 0, call)

    def test_a_call_with_two_places_and_over_a_minute_of_class_time_is_planned_over_runs(self):
        out = self.bash('spread_plan "$@" && printf "%s\\n" "${spread_lines[@]}"', *self.CORE.split())
        self.assertEqual(out.returncode, 0, out.stderr)
        self.assertEqual({line.split("\t")[0] for line in out.stdout.splitlines()}, {"1", "2"})
        self.assertIn("spread slots=2", (self.root / "run.log").read_text())

    def test_the_call_stays_whole_with_one_place_for_a_call_in_the_queue_or_on_a_host_and_when_turned_off(self):
        for note, env in (("one place", {"PLACES": "1 0"}), ("no place", {"PLACES": "0 0"}), ("inside tools/test/verify", {"FRESENCE_BUILD_PARENT": "p"}),
                          ("off", {"FRESENCE_CORE_SPREAD": "off"}), ("landing queue", {"URGENT": "1"}), ("on a host", {"OFFLOAD_MAIN": "/x/unsynced/offload"})):
            with self.subTest(note):
                self.assertNotEqual(self.bash('spread_plan "$@"', *self.CORE.split(), env=env).returncode, 0)

    def test_a_call_under_a_minute_of_class_time_stays_whole(self):
        out = self.bash('spread_plan "$@"', ":core:test", "--tests", "c.TinyTest", "--tests", "c.TinyTest.m")
        self.assertNotEqual(out.returncode, 0)
        self.assertIn("spread_skipped", (self.root / "run.log").read_text())

    def test_a_run_carries_its_slots_patterns_after_the_task_and_the_flags_of_the_call(self):
        lines = "spread_lines=($'1\\t*Media*' $'1\\t*Feed*' $'1\\t!c.FeedKeyScenarioTest' $'2\\tc.FeedKeyScenarioTest')\n"
        one = self.bash(lines + 'spread_child_args 1 "$@"; printf "%s\\n" "${spread_args[@]}"', *self.CORE.split()).stdout.split("\n")
        self.assertEqual(one[:-1], [":core:test", "--tests", "*Media*", "--tests", "*Feed*", "--tests", "!c.FeedKeyScenarioTest",
                                    "--rerun", "-PskipTests=NoSuchSpreadClass"])
        two = self.bash(lines + 'spread_child_args 2 "$@"; printf "%s\\n" "${spread_args[@]}"', *self.CORE.split()).stdout.split("\n")
        self.assertEqual(two[:-1], [":core:test", "--tests", "c.FeedKeyScenarioTest", "--rerun"])

    def test_the_runs_merge_into_one_exit_the_first_failure_wins_and_every_output_is_kept(self):
        stub = self.root / "child.sh"
        stub.write_text('#!/usr/bin/env bash\necho "child $FRESENCE_BUILD_PARENT $*"\n'
                        'printf "7\\thost-$$\\t3\\n" >>"$FRESENCE_BUILD_INFO"\n[[ "$*" != *Fail* ]] || exit 3\n')
        stub.chmod(0o755)
        code = ('RUN_ID=rid slot_waited=0 ran_on=x; trap \'echo "ran_on=${ran_on%%-*} waited=$slot_waited"\' EXIT\n'
                "spread_lines=($'1\\t*Media*' $'2\\tc.FailTest' $'3\\tc.Other')\nspread_run \"$@\"")
        out = self.bash(code, ":core:test", "--tests", "*Media*", "--tests", "*Fail*", zero=str(stub))
        self.assertEqual(out.returncode, 3, out.stderr)
        self.assertEqual(sorted(line for line in out.stdout.splitlines() if line.startswith("child")),
                         ["child rid :core:test --tests *Media*", "child rid :core:test --tests c.FailTest", "child rid :core:test --tests c.Other"])
        self.assertIn("run 2/3 exit 3", out.stderr)
        self.assertTrue(out.stdout.rstrip().endswith("waited=7") or "waited=7" in out.stdout)
        self.assertIn("child rid :core:test --tests c.FailTest", (self.root / "run.log").read_text())

    def test_a_short_call_counts_the_short_places_of_the_hosts(self):
        code = ('available_gb() { echo 32; }; offloadable() { true; }; offload_hosts() { echo pc; }; offload_reachable() { true; }; needs_go() { false; }; needs_cargo() { false; }\n'
                'host_memory_gb() { echo 32; }; LOCKS=' + str(self.root) + '; local_slot_free() { true; }; gate_local_refused() { return 1; }\n'
                'kind_peak_gb() { echo 3; }; free_gb() { echo 32; }\nunset -f heavy_places\n' + re.search(r"^heavy_places\(\) \{\n.*?^\}", script, re.M | re.S)[0] +
                '\nargs=(:core:test --tests "*A*")\nheavy_places')
        out = self.bash(code)
        self.assertEqual(out.stdout.strip(), "1 2", out.stderr)


class SeedRestoreTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        git = lambda *a: subprocess.run(["git", "-C", str(self.root), *a], check=True, capture_output=True, text=True).stdout.strip()
        git("init", "-q")
        (self.root / "client").mkdir()
        (self.root / "client/a.kt").write_text("base\n")
        git("add", ".")
        git("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "base")
        self.base = git("rev-parse", "HEAD")
        seed = self.root / "unsynced/seed-backup"
        self.dir = seed / "run1"
        (self.dir / "files/client").mkdir(parents=True)
        (self.dir / "files/client/a.kt").write_text("edited\n")
        (self.dir / "base").write_text(self.base)
        (self.dir / "paths").write_bytes(b"client/a.kt\0client/new.kt\0")
        (self.dir / "files/client/new.kt").write_text("new file\n")
        (seed / "pending").write_text(str(self.dir))

    def restore(self):
        code = (re.search(r"^seed_restore\(\) \{\n.*?^\}", script, re.M | re.S)[0] +
                f'\nROOT={self.root} SEED_DIR={self.root}/unsynced/seed-backup seed_dir="" seed_base="" seed_paths=()\nseed_restore')
        return subprocess.run(["bash", "-euc", code], text=True, capture_output=True, check=True)

    def test_a_crashed_seed_run_is_undone_by_the_next_call(self):
        out = self.restore()
        self.assertEqual((self.root / "client/a.kt").read_text(), "edited\n", out.stderr)
        self.assertEqual((self.root / "client/new.kt").read_text(), "new file\n")
        self.assertFalse((self.dir).exists())

    def test_a_file_changed_after_the_revert_is_kept_with_its_backup(self):
        (self.root / "client/a.kt").write_text("typed meanwhile\n")
        out = self.restore()
        self.assertEqual((self.root / "client/a.kt").read_text(), "typed meanwhile\n")
        self.assertIn("client/a.kt changed during the seed run", out.stderr)
        self.assertEqual((self.dir / "files/client/a.kt").read_text(), "edited\n")


class GradleRootTest(unittest.TestCase):
    def test_a_client_directory_left_by_an_earlier_tree_does_not_move_the_gradle_root(self):
        script = (Path(__file__).parent / "gradle").read_text()
        detect = "\n".join(re.findall(r"^(?:APP=app .*|HARNESS_APP=app|\[\[ .*/client.*)$", script, re.M)) + '\necho "$APP $HARNESS_APP"'
        with tempfile.TemporaryDirectory() as tmp:
            chosen = lambda: subprocess.run(["bash", "-c", detect], env={"ROOT": tmp, "HARNESS": tmp}, capture_output=True, text=True, check=True).stdout.strip()
            (Path(tmp) / "client/.gradle").mkdir(parents=True)
            self.assertEqual(chosen(), "app app")
            (Path(tmp) / "client/gradlew").write_text("")
            self.assertEqual(chosen(), "client client")


if __name__ == "__main__":
    unittest.main()
