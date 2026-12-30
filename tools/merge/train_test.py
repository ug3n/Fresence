# /// script
# requires-python = ">=3.11"
# ///
import contextlib
import datetime
import fcntl
import io
import json
import os
import shutil
import subprocess
import sys
import signal
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
import train  # noqa: E402
import verify_stamps  # noqa: E402

os.environ["FRESENCE_TEMP_DIR"] = "/nonexistent"

REAL_GH = train.gh

FAKE_VERIFY = """#!/bin/sh
n=$(wc -l < "$FAKE_CALLS" 2>/dev/null || echo 0)
echo "$PWD $(git rev-parse HEAD) $(git ls-files | paste -sd,) $*" >> "$FAKE_CALLS"
mkdir -p "$FRESENCE_VERIFY_STAMPS"
log="$FRESENCE_VERIFY_STAMPS/fake.log"
case " $* " in *" --no-reuse "*) log="$FRESENCE_VERIFY_STAMPS/fake-fresh.log" ;; esac
if [ -n "$FAKE_LOG" ]; then cp "$FAKE_LOG" "$log"; else : > "$log"; fi
if [ -n "$FAKE_STAMP" ]; then cp "$FAKE_STAMP" "${log%.log}.json"; fi
status="${FAKE_STATUS:-0}"
case " $FAKE_RED_CALLS " in *" $((n + 1)) "*) status=1 ;; esac
if [ -n "$FAKE_RED_FILES" ]; then
  all=1
  for f in $FAKE_RED_FILES; do [ -e "$f" ] || all=0; done
  [ "$all" = 1 ] && status=1
fi
if [ "$status" = 1 ] && [ -n "$FAKE_SORT" ]; then
  mode=$(python3 -I "$FAKE_SORT" sort "$log" "${FRESENCE_VERIFY_STAMPS%/unsynced/check/stamps}" "$(git rev-parse HEAD)" - | cut -f1 | head -1)
  [ "$mode" = same ] && status=4
fi
echo "tools/test/verify: summary line, on here, log $log"
exit "$status"
"""
RED_LOG = """> Task :core:test
> Task :screens:jvmTest
RoomTest[jvm] > opens[jvm] FAILED
    java.lang.AssertionError: boom

FeedTest[jvm] > scrolls[jvm] FAILED
    java.lang.AssertionError: boom

> Task :screens:jvmTest FAILED
> Task :androidApp:lintVitalRelease FAILED
BUILD FAILED in 90s
"""


class Clock:
    def __init__(self):
        self.now = 10_000.0

    def __call__(self):
        return self.now

    def sleep(self, seconds):
        self.now += seconds


def sh(cwd, *args):
    return subprocess.run(args, cwd=cwd, check=True, capture_output=True, text=True).stdout.strip()


class TrainTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.agent_dir = tempfile.TemporaryDirectory()
        cls.agent_socket = str(Path(cls.agent_dir.name) / "agent.sock")
        cls.agent = subprocess.Popen(["ssh-agent", "-D", "-a", cls.agent_socket], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        for _ in range(100):
            if Path(cls.agent_socket).exists():
                break
            time.sleep(0.01)

    @classmethod
    def tearDownClass(cls):
        cls.agent.terminate()
        cls.agent.wait()
        cls.agent_dir.cleanup()

    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, True)
        gitconfig = self.tmp / "gitconfig"
        subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(self.tmp / "key")], check=True)
        gitconfig.write_text("[user]\n\tname = train test\n\temail = train-test@example.invalid\n\tsigningkey = " + str(self.tmp / "key") + "\n[gpg]\n\tformat = ssh\n")
        env = mock.patch.dict(os.environ, {"GIT_CONFIG_GLOBAL": str(gitconfig), "GIT_CONFIG_NOSYSTEM": "1",
                                           "FAKE_CALLS": str(self.tmp / "calls"), "FAKE_STATUS": "0", "FAKE_LOG": "", "FAKE_RED_CALLS": "",
                                           "FAKE_RED_FILES": "", "FAKE_SORT": "", "SSH_AUTH_SOCK": self.agent_socket})
        env.start()
        self.addCleanup(env.stop)
        subprocess.run(["ssh-add", str(self.tmp / "key")], check=True, capture_output=True)
        self.main = self.tmp / "main"
        self.main.mkdir()
        sh(self.main, "git", "init", "-q", "-b", "master")
        self.write(self.main, ".gitignore", "unsynced/\n")
        self.write(self.main, "a.txt", "a\n")
        self.write(self.main, "b.txt", "b\n")
        self.commit(self.main, "init")
        verify = self.tmp / "fake-verify"
        verify.write_text(FAKE_VERIFY)
        verify.chmod(0o755)
        self.clock = Clock()
        self.dead = set()
        self.verify = str(verify)
        self.queue = self.make_queue(command=[self.verify], again=[self.verify, "--"])

    def make_queue(self, **options):
        defaults = dict(poll=1, clock=self.clock, sleep=self.clock.sleep, alive=lambda e: e["pid"] not in self.dead, record=[], idle_window=300,
                        presubmit=[self.verify])
        return train.Queue(self.tmp / "queue", self.main, **{**defaults, **options})

    def write(self, root, name, text):
        (root / name).parent.mkdir(parents=True, exist_ok=True)
        (root / name).write_text(text)

    def commit(self, root, message):
        sh(root, "git", "add", "-A")
        sh(root, "git", "commit", "-q", "-m", message)

    def branch(self, name, files):
        wt = self.tmp / f"wt-{name}"
        sh(self.main, "git", "worktree", "add", "-q", "-b", name, str(wt), "master")
        for path, text in files.items():
            self.write(wt, path, text)
        self.commit(wt, f"feat: {name}")
        return wt, sh(wt, "git", "rev-parse", "HEAD")

    def join(self, name, files, pid):
        wt, head = self.branch(name, files)
        return self.queue.enqueue(wt, name, head, pid=pid, start="x")

    def calls(self):
        path = self.tmp / "calls"
        return path.read_text().splitlines() if path.exists() else []

    def master(self):
        return sh(self.main, "git", "rev-parse", "master")

    def close_window(self):
        self.clock.now += 1800

    def state(self):
        return json.loads((self.tmp / "queue" / "state.json").read_text())

    def test_two_branches_in_one_window_share_one_set_and_land_together(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.clock.now += 600
        b = self.join("b1", {"new-b.txt": "y"}, pid=2)
        self.assertEqual(self.state()["wseq"], 1)
        self.assertEqual(self.queue.step(b)[0], "wait")
        self.close_window()
        self.assertEqual(self.queue.step(b)[0], "wait")
        kind, verdict = self.queue.step(a)
        self.assertEqual((kind, verdict["exit"]), ("verdict", train.LANDED))
        self.assertRegex(verdict["message"], r"^landed in [0-9a-f]{9} ")
        self.assertEqual(len(self.calls()), 1)
        self.assertIn("new-a.txt,new-b.txt", self.calls()[0])
        self.assertEqual(self.master(), verdict["train"])
        self.assertEqual(self.queue.step(b), ("verdict", verdict))
        self.assertFalse((self.main / "unsynced/wt/train-1").exists())
        self.assertEqual((self.main / "new-b.txt").read_text(), "y")

    def test_a_lone_branch_on_an_idle_queue_cuts_its_train_at_once(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        kind, verdict = self.queue.step(a)
        self.assertEqual((kind, verdict["exit"]), ("verdict", train.LANDED))
        self.assertEqual(len(self.calls()), 1)

    def test_a_second_entry_in_the_window_makes_the_leader_wait_for_it_to_close(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.join("b1", {"new-b.txt": "y"}, pid=2)
        self.assertEqual(self.state()["windows"]["1"]["state"], "open")
        self.assertEqual(self.calls(), [])

    def test_a_window_opened_behind_a_running_train_cuts_once_that_train_is_done(self):
        self.join("a1", {"new-a.txt": "x"}, pid=1)
        with self.queue.locked() as s:
            s["windows"]["1"]["state"] = "running"
        b = self.join("b1", {"new-b.txt": "y"}, pid=2)
        self.join("c1", {"new-c.txt": "z"}, pid=3)
        self.assertEqual(self.queue.step(b)[0], "wait")
        with self.queue.locked() as s:
            s["windows"]["1"]["state"] = "done"
        kind, verdict = self.queue.step(b)
        self.assertEqual((kind, verdict["exit"]), ("verdict", train.LANDED))
        self.assertIn("new-b.txt,new-c.txt", self.calls()[0])

    def test_a_lone_branch_waits_for_the_window_while_an_earlier_train_runs(self):
        self.join("a1", {"new-a.txt": "x"}, pid=1)
        with self.queue.locked() as s:
            s["windows"]["1"]["state"] = "running"
        c = self.join("c1", {"new-c.txt": "z"}, pid=3)
        self.assertEqual(self.queue.step(c)[0], "wait")
        self.assertEqual(self.calls(), [])

    def test_a_window_of_two_on_an_idle_queue_closes_after_the_idle_window_and_says_when(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.join("b1", {"new-b.txt": "y"}, pid=2)
        self.assertIn("closes in 5m", self.queue.step(a)[1])
        self.clock.now += 120
        self.assertIn("closes in 3m", self.queue.step(a)[1])
        self.clock.now += self.queue.idle_window - 121
        self.assertEqual(self.state()["windows"]["1"]["state"], "open")
        self.assertEqual(self.calls(), [])
        self.clock.now += 1
        kind, verdict = self.queue.step(a)
        self.assertEqual((kind, verdict["exit"]), ("verdict", train.LANDED))
        self.assertIn("new-a.txt,new-b.txt", self.calls()[0])

    def test_a_window_cuts_at_once_unless_the_environment_sets_an_idle_window(self):
        self.assertEqual(train.IDLE_WINDOW_SECONDS, 0)
        with mock.patch.dict(os.environ, {"FRESENCE_TRAIN_IDLE_WINDOW": "40"}):
            self.assertEqual(train.make_queue(self.main).idle_window, 40)
        self.assertEqual(train.make_queue(self.main).idle_window, 0)

    def test_a_branch_that_conflicts_with_master_is_left_out_with_its_verdict(self):
        b = self.join("b1", {"a.txt": "from b\n"}, pid=1)
        self.write(self.main, "a.txt", "from master\n")
        self.commit(self.main, "feat: master moves")
        a = self.join("a1", {"new-a.txt": "a\n"}, pid=2)
        c = self.join("c1", {"c.txt": "c\n"}, pid=3)
        self.close_window()
        conflict = self.queue.step(b)[1]
        self.assertEqual(conflict["exit"], train.CONFLICT)
        self.assertTrue(conflict["message"].startswith("conflict: rebase on master and enqueue again"), conflict["message"])
        self.assertIn("a.txt", conflict["message"])
        self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(self.queue.step(c)[1]["exit"], train.LANDED)
        self.assertEqual(len(self.calls()), 1)
        self.assertEqual((self.main / "a.txt").read_text(), "from master\n")
        self.assertIn("a.txt,b.txt,c.txt,new-a.txt", self.calls()[0])
        self.assertNotIn("deferrals", self.state())

    def land_two_lanes(self, path, base, ours, theirs):
        self.write(self.main, path, base)
        self.commit(self.main, "feat: list file")
        a = self.join("a1", {path: ours}, pid=1)
        b = self.join("b1", {path: theirs}, pid=2)
        self.close_window()
        return self.queue.step(a)[1], self.queue.step(b)[1]

    def test_two_lanes_changing_different_rows_of_test_weights_both_land(self):
        base = "app.A\t1.0\napp.B\t2.0\napp.C\t3.0\napp.D\t4.0\n"
        first, second = self.land_two_lanes("client/ui/screens/test-weights.tsv", base, "app.A\t1.0\napp.B\t2.5\napp.C\t3.0\napp.D\t4.0\n",
                                            "app.A\t1.0\napp.B\t2.0\napp.C\t3.5\napp.D\t4.0\n")
        self.assertEqual((first["exit"], second["exit"]), (train.LANDED, train.LANDED), (first, second))
        self.assertEqual((self.main / "client/ui/screens/test-weights.tsv").read_text(), "app.A\t1.0\napp.B\t2.5\napp.C\t3.5\napp.D\t4.0\n")
        self.assertEqual(len(self.calls()), 1)

    def test_two_lanes_editing_neighbouring_lines_of_a_listed_file_both_land(self):
        path = "client/ui/screens/nightly-tests.txt"
        first, second = self.land_two_lanes(path, "- [ ] 1.1\n- [ ] 1.2\n- [ ] 1.3\n", "- [x] 1.1\n- [ ] 1.2\n- [ ] 1.3\n", "- [ ] 1.1\n- [x] 1.2\n- [ ] 1.3\n")
        self.assertEqual((first["exit"], second["exit"]), (train.LANDED, train.LANDED), (first, second))
        self.assertEqual((self.main / path).read_text(), "- [x] 1.1\n- [x] 1.2\n- [ ] 1.3\n")

    def test_a_lane_editing_a_line_next_to_one_master_edited_since_lands(self):
        path = "client/ui/screens/nightly-tests.txt"
        self.write(self.main, path, "- [ ] 1.1\n- [ ] 1.2\n- [ ] 1.3\n")
        self.commit(self.main, "feat: tasks")
        lane = self.join("lane", {path: "- [ ] 1.1\n- [x] 1.2\n- [ ] 1.3\n"}, pid=1)
        self.write(self.main, path, "- [x] 1.1\n- [ ] 1.2\n- [ ] 1.3\n")
        self.commit(self.main, "feat: master ticks 1.1")
        self.close_window()
        verdict = self.queue.step(lane)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual((self.main / path).read_text(), "- [x] 1.1\n- [x] 1.2\n- [ ] 1.3\n")

    def test_a_merged_listed_file_lands_under_the_repos_commit_paths_hook(self):
        path = "client/engine/core/nightly-tests.txt"
        self.write(self.main, path, "- a\n- b\n- c\n")
        self.commit(self.main, "feat: motion")
        lane = self.join("lane", {path: "- a\n- B\n- c\n", "a.txt": "from lane\n"}, pid=1)
        self.write(self.main, path, "- A\n- b\n- c\n")
        self.commit(self.main, "feat: master moves a")
        hook = self.main / ".git/hooks/pre-commit"
        hook.write_text('#!/bin/sh\n[ -n "$COMMIT_PATHS" ] || { echo "pre-commit blocked: name the paths" >&2; exit 1; }\n')
        hook.chmod(0o755)
        self.close_window()
        verdict = self.queue.step(lane)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual((self.main / path).read_text(), "- A\n- B\n- c\n")

    def test_two_lanes_changing_different_keys_of_the_slow_test_baseline_both_land(self):
        def baseline(a, b):
            return json.dumps({"compose": {"client/ui/screens": 3}, "seconds": {"ATest": a, "BTest": b}}, indent=1, sort_keys=True) + "\n"
        first, second = self.land_two_lanes("tools/test/slow-test-baseline.json", baseline(1.0, 2.0), baseline(1.5, 2.0), baseline(1.0, 2.5))
        self.assertEqual((first["exit"], second["exit"]), (train.LANDED, train.LANDED), (first, second))
        self.assertEqual((self.main / "tools/test/slow-test-baseline.json").read_text(), baseline(1.5, 2.5))

    def test_two_lanes_changing_the_same_row_of_test_weights_still_conflict(self):
        path = "client/ui/screens/test-weights.tsv"
        self.write(self.main, path, "app.A\t1.0\napp.B\t2.0\n")
        self.commit(self.main, "feat: weights")
        lane = self.join("lane", {path: "app.A\t1.5\napp.B\t2.0\n"}, pid=1)
        self.write(self.main, path, "app.A\t1.7\napp.B\t2.0\n")
        self.commit(self.main, "feat: master moves the row")
        self.close_window()
        verdict = self.queue.step(lane)[1]
        self.assertEqual(verdict["exit"], train.CONFLICT)
        self.assertIn(path, verdict["message"])

    def test_a_conflict_in_a_listed_file_next_to_one_in_source_stays_exit_6(self):
        path = "client/ui/screens/nightly-tests.txt"
        self.write(self.main, path, "- [ ] 1.1\n- [ ] 1.2\n")
        self.commit(self.main, "feat: tasks")
        lane = self.join("lane", {path: "- [x] 1.1\n- [ ] 1.2\n", "a.txt": "from lane\n"}, pid=1)
        self.write(self.main, path, "- [ ] 1.1\n- [x] 1.2\n")
        self.write(self.main, "a.txt", "from master\n")
        self.commit(self.main, "feat: master moves")
        self.close_window()
        verdict = self.queue.step(lane)[1]
        self.assertEqual(verdict["exit"], train.CONFLICT)
        self.assertIn("a.txt", verdict["message"])

    def test_a_lane_resubmitting_on_a_commit_an_earlier_train_cherry_picked_lands_after_master_changed_its_lines(self):
        wt, first = self.branch("lane", {"a.txt": "from lane\n"})
        self.write(self.main, "b.txt", "master moves\n")
        self.commit(self.main, "feat: master moves")
        self.assertEqual(self.queue.step(self.queue.enqueue(wt, "lane", first, pid=1, start="x"))[1]["exit"], train.LANDED)
        self.assertNotEqual(sh(self.main, "git", "rev-parse", "master"), first)
        self.write(self.main, "a.txt", "from lane\nand a later lane on master\n")
        self.commit(self.main, "feat: a later lane")
        self.write(wt, "new-lane.txt", "next\n")
        self.commit(wt, "feat: lane goes on")
        head = sh(wt, "git", "rev-parse", "HEAD")
        verdict = self.queue.step(self.queue.enqueue(wt, "lane", head, pid=2, start="x"))[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual((self.main / "a.txt").read_text(), "from lane\nand a later lane on master\n")
        self.assertEqual((self.main / "new-lane.txt").read_text(), "next\n")

    def test_a_branch_that_conflicts_only_with_an_earlier_member_waits_for_the_next_train_instead_of_failing(self):
        a = self.join("a1", {"a.txt": "from a\n"}, pid=1)
        b = self.join("b1", {"a.txt": "from b\n"}, pid=2)
        c = self.join("c1", {"c.txt": "c\n"}, pid=3)
        self.close_window()
        landed = self.queue.step(a)
        self.assertEqual(landed[1]["exit"], train.LANDED)
        self.assertIn("2 branches: a1, c1", landed[1]["message"])
        self.assertEqual(self.state()["entries"][b]["window"], 2)
        self.assertNotIn(b, self.state()["windows"]["1"]["verdicts"])
        self.assertEqual(self.state()["deferrals"][self.state()["entries"][b]["head"]], 1)
        self.assertEqual(self.queue.step(c)[1]["exit"], train.LANDED)
        self.assertEqual((self.main / "a.txt").read_text(), "from a\n")
        self.assertEqual(sh(self.main, "git", "rev-parse", "train"), self.master())
        self.assertEqual(sh(self.tmp / "main/unsynced/wt/train", "git", "rev-parse", "HEAD"), self.master())
        self.assertEqual(len(self.calls()), 1)
        again = self.queue.step(b)
        self.assertEqual(again[1]["exit"], train.CONFLICT)

    def test_a_branch_deferred_for_an_earlier_member_that_fell_out_runs_in_the_next_train_and_lands(self):
        a = self.join("a1", {"a.txt": "from a\n", "new-a.txt": "a"}, pid=1)
        b = self.join("b1", {"a.txt": "from b\n"}, pid=2)
        c = self.join("c1", {"c.txt": "c\n"}, pid=3)
        (self.tmp / "red.log").write_text(RED_LOG)
        with mock.patch.dict(os.environ, {"FAKE_LOG": str(self.tmp / "red.log"), "FAKE_RED_FILES": "new-a.txt"}):
            self.close_window()
            first = self.queue.step(a)[1]
            self.assertEqual(first["exit"], train.RED)
            self.assertEqual(self.state()["entries"][b]["window"], 2)
            second = self.queue.step(b)[1]
        self.assertEqual(second["exit"], train.LANDED, second["message"])
        self.assertIn("b1", second["message"])
        self.assertEqual(self.queue.step(c)[1]["exit"], train.LANDED)
        self.assertEqual((self.main / "a.txt").read_text(), "from b\n")
        self.assertNotIn("new-a.txt", sh(self.main, "git", "ls-files"))

    def test_a_branch_deferred_once_already_gets_exit_6_on_the_next_conflict_with_an_earlier_member(self):
        a = self.join("a1", {"a.txt": "from a\n"}, pid=1)
        b = self.join("b1", {"a.txt": "from b\n"}, pid=2)
        head = self.state()["entries"][b]["head"]
        with self.queue.locked() as s:
            s["deferrals"] = {head: 1}
        self.close_window()
        self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        conflict = self.queue.step(b)[1]
        self.assertEqual(conflict["exit"], train.CONFLICT)
        self.assertTrue(conflict["message"].startswith("conflict: rebase on master and enqueue again"), conflict["message"])
        self.assertEqual(self.state()["deferrals"][head], 2)

    def test_green_fast_forwards_when_foreign_edits_do_not_overlap(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.write(self.main, "b.txt", "foreign unstaged\n")
        self.write(self.main, "untracked.txt", "foreign\n")
        self.close_window()
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED)
        self.assertEqual(self.master(), verdict["train"])
        self.assertEqual((self.main / "b.txt").read_text(), "foreign unstaged\n")
        self.assertTrue((self.main / "untracked.txt").exists())

    def test_green_with_a_staged_foreign_edit_elsewhere_still_lands(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.write(self.main, "b.txt", "foreign staged\n")
        sh(self.main, "git", "add", "b.txt")
        self.close_window()
        self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(sh(self.main, "git", "diff", "--cached", "--name-only"), "b.txt")

    def test_green_hands_back_when_foreign_edits_overlap_the_train(self):
        before = self.master()
        a = self.join("a1", {"a.txt": "mine\n"}, pid=1)
        b = self.join("b1", {"new-b.txt": "y"}, pid=2)
        self.write(self.main, "a.txt", "foreign\n")
        self.close_window()
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.HANDBACK)
        self.assertRegex(verdict["message"], r"green at [0-9a-f]{9} .*a\.txt.*session of a1 \(the train's leader\) fast-forwards")
        self.assertEqual(self.queue.step(b)[1], verdict)
        self.assertEqual(self.master(), before)
        self.assertEqual(sh(self.main, "git", "rev-parse", verdict["branch"]), verdict["train"])
        self.assertEqual((self.main / "a.txt").read_text(), "foreign\n")

    def test_green_lands_and_keeps_a_foreign_edit_of_another_part_of_a_file_it_changes(self):
        self.write(self.main, "a.txt", "1\n2\n3\n4\n5\n")
        self.commit(self.main, "lines")
        a = self.join("a1", {"a.txt": "one\n2\n3\n4\n5\n"}, pid=1)
        self.write(self.main, "a.txt", "1\n2\n3\n4\nfive\n")
        self.close_window()
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual(self.master(), verdict["train"])
        self.assertEqual((self.main / "a.txt").read_text(), "one\n2\n3\n4\nfive\n")
        self.assertEqual(sh(self.main, "git", "diff", "--name-only"), "a.txt")
        self.assertEqual(sh(self.main, "git", "diff", "--cached", "--name-only"), "")

    def test_green_lands_once_another_git_process_releases_the_index_lock(self):
        lock = self.main / ".git" / "index.lock"
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        released = []

        def sleep(seconds):
            if seconds == 0.25 and lock.exists():
                lock.unlink()
                released.append(seconds)
            self.clock.sleep(seconds)

        self.queue = self.make_queue(command=[self.verify], again=[self.verify, "--"], sleep=sleep)
        lock.write_text("")
        self.close_window()
        with mock.patch.object(train, "LOCK_WAITS", (0.25,)):
            verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual(released, [0.25])
        self.assertEqual(self.master(), verdict["train"])

    def move_master_during(self, calls):
        def run(command, cwd, env, out_path, on_start):
            calls.append(command)
            if len(calls) == 1:
                self.write(self.main, "later2.txt", "l\n")
                sh(self.main, "git", "add", "later2.txt")
                sh(self.main, "git", "commit", "-q", "-m", "later2")
            return self.queue.run_default(command, cwd, env, out_path, on_start)

        self.queue.run = run

    def test_master_moving_during_the_run_is_handled_by_the_leader_not_handed_back(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        b = self.join("b1", {"new-b.txt": "y"}, pid=2)
        calls = []
        self.move_master_during(calls)
        self.close_window()
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual(self.queue.step(b)[1], verdict)
        self.assertEqual(calls[1], [self.verify])
        self.assertEqual(self.master(), verdict["train"])
        self.assertEqual(sh(self.main, "git", "ls-files").split(), [".gitignore", "a.txt", "b.txt", "later2.txt", "new-a.txt", "new-b.txt"])

    def test_a_build_file_landed_on_master_during_the_run_is_checked_with_the_full_set(self):
        self.queue = self.make_queue(command=[self.verify, "--full"], again=[self.verify, "--"])
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        calls = []
        real = self.queue.run

        def run(command, cwd, env, out_path, on_start):
            calls.append(command)
            if len(calls) == 1:
                self.write(self.main, "client/gradle/libs.versions.toml", "[versions]\n")
                self.commit(self.main, "catalog")
            return real(command, cwd, env, out_path, on_start)

        self.queue.run = run
        self.close_window()
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual(calls[1], [self.verify, "--full"])

    def test_master_moving_again_during_the_scoped_check_is_rebased_again_not_handed_back(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        calls = []
        real = self.queue.run

        def run(command, cwd, env, out_path, on_start):
            calls.append(command)
            if len(calls) <= 2:
                name = f"later{len(calls) + 1}.txt"
                self.write(self.main, name, "l\n")
                sh(self.main, "git", "add", name)
                sh(self.main, "git", "commit", "-q", "-m", name)
            return real(command, cwd, env, out_path, on_start)

        self.queue.run = run
        self.close_window()
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual(calls[1:], [[self.verify], [self.verify]])
        self.assertEqual(self.master(), verdict["train"])
        self.assertIn("new-a.txt", sh(self.main, "git", "ls-files"))

    def test_a_scoped_failure_after_master_moved_lands_nothing(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        calls = []
        self.move_master_during(calls)
        self.close_window()
        with mock.patch.dict(os.environ, {"FAKE_RED_CALLS": "2"}):
            verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.RED, verdict["message"])
        self.assertNotIn("new-a.txt", sh(self.main, "git", "ls-files"))

    def red_members(self, red_files, *names):
        members = [self.join(f"{n}1", {f"new-{n}.txt": n}, pid=i + 1) for i, n in enumerate(names)]
        (self.tmp / "red.log").write_text(RED_LOG)
        env = mock.patch.dict(os.environ, {"FAKE_LOG": str(self.tmp / "red.log"), "FAKE_RED_FILES": red_files})
        env.start()
        self.addCleanup(env.stop)
        self.close_window()
        return members

    def test_a_failure_that_shows_only_with_two_branches_together_blames_the_second_and_lands_the_others_in_the_same_pass(self):
        a, b, c = self.red_members("new-a.txt new-b.txt", "a", "b", "c")
        first, second, third = (self.queue.step(e)[1] for e in (a, b, c))
        self.assertEqual((first["exit"], second["exit"], third["exit"]), (train.LANDED, train.RED, train.LANDED), second["message"])
        self.assertIn("fails together with a1", second["message"])
        self.assertIn(":screens:jvmTest (FeedTest, RoomTest), :androidApp:lintVitalRelease", second["message"])
        self.assertIn("2 branches: a1, c1", first["message"])
        self.assertEqual(sh(self.main, "git", "ls-files").split(), [".gitignore", "a.txt", "b.txt", "new-a.txt", "new-c.txt"])
        reruns = [line for line in self.calls() if "--tests" in line]
        self.assertTrue(all(":screens:jvmTest --tests *.FeedTest* --tests *.RoomTest*" in line for line in reruns), reruns)

    def test_a_first_member_that_fails_alone_is_the_culprit_and_the_rest_land_in_the_same_pass(self):
        a, b = self.red_members("new-a.txt", "a", "b")
        first = self.queue.step(a)[1]
        self.assertEqual(first["exit"], train.RED)
        self.assertTrue(first["message"].endswith("fails alone"), first["message"])
        self.assertNotIn("new-a.txt", sh(self.main, "git", "ls-files"))
        second = self.queue.step(b)[1]
        self.assertEqual(second["exit"], train.LANDED, second["message"])
        self.assertIn("1 branches: b1", second["message"])
        self.assertIn("a1 left out", second["message"])
        self.assertIn("new-b.txt", sh(self.main, "git", "ls-files"))

    def rerun_trees(self):
        return [set(line.split()[2].split(",")) for line in self.calls()[2:] if not line.endswith("--no-reuse")]

    def test_one_culprit_of_six_gets_exit_1_and_the_five_others_land_in_the_same_pass_after_three_reruns_past_master(self):
        members = self.red_members("new-c.txt", *"abcdef")
        verdicts = {n: self.queue.step(e)[1] for n, e in zip("abcdef", members)}
        self.assertEqual({n: v["exit"] for n, v in verdicts.items()}, {**dict.fromkeys("abdef", train.LANDED), "c": train.RED})
        self.assertIn("fails together with a1, b1", verdicts["c"]["message"])
        self.assertIn("5 branches: a1, b1, d1, e1, f1", verdicts["a"]["message"])
        self.assertIn("c1 left out", verdicts["a"]["message"])
        files = sh(self.main, "git", "ls-files").split()
        self.assertEqual([f for f in files if f.startswith("new-")], [f"new-{n}.txt" for n in "abdef"])
        self.assertEqual(len(self.calls()), 6, self.calls())
        self.assertEqual([sorted(f[4] for f in tree if f.startswith("new-")) for tree in self.rerun_trees()],
                         [list("abc"), ["a", "b"], list("abdef")])

    def test_a_half_whose_inputs_do_not_reach_the_failing_tasks_takes_the_verdict_of_master_without_a_rerun(self):
        quiet = [self.join(f"{n}1", {f"docs/{n}.md": n}, pid=i + 1) for i, n in enumerate("abc")]
        loud = self.red_members("new-f.txt", "d", "e", "f")
        verdicts = [self.queue.step(e)[1] for e in quiet + loud]
        self.assertEqual([v["exit"] for v in verdicts], [train.LANDED] * 5 + [train.RED], verdicts[-1]["message"])
        self.assertEqual([sorted(f for f in tree if f.startswith("new-")) for tree in self.rerun_trees()],
                         [["new-d.txt", "new-e.txt", "new-f.txt"], ["new-d.txt", "new-e.txt"]])

    def test_a_set_red_by_a_flake_that_passes_at_master_and_at_both_halves_lands_every_member(self):
        members = self.red_members("", *"abcd")
        with mock.patch.dict(os.environ, {"FAKE_RED_CALLS": "1"}):
            verdicts = [self.queue.step(e)[1] for e in members]
        self.assertEqual([v["exit"] for v in verdicts], [train.LANDED] * 4, verdicts[0]["message"])
        self.assertIn("a flake", verdicts[0]["message"])
        self.assertIn("4 branches: a1, b1, c1, d1", verdicts[0]["message"])
        self.assertEqual(len(self.calls()), 5, self.calls())
        self.assertTrue((self.main / train.FLAKE_CANDIDATES).exists())

    def red_stamp(self, results=None):
        stamp = self.tmp / "stamp.json"
        stamp.write_text(json.dumps({"tree": "t", "checks": [], "status": 1, "reusable": True, "results": results or {}}))
        return stamp

    def set_stamp(self):
        return json.loads((self.main / "unsynced/check/stamps/fake.json").read_text())

    def test_a_red_set_whose_failures_pass_at_master_with_the_same_inputs_is_a_flake_and_lands(self):
        (self.tmp / "red.log").write_text(RED_LOG)
        a = self.join("a1", {"docs/note.md": "x"}, pid=1)
        with mock.patch.dict(os.environ, {"FAKE_LOG": str(self.tmp / "red.log"), "FAKE_RED_CALLS": "1", "FAKE_STAMP": str(self.red_stamp())}):
            verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertIn("a flake", verdict["message"])
        self.assertIn("docs/note.md", sh(self.main, "git", "ls-files"))
        listed = [line.split("\t")[2:4] for line in (self.main / train.FLAKE_CANDIDATES).read_text().splitlines()]
        self.assertEqual(listed, [[":screens:jvmTest", "FeedTest"], [":screens:jvmTest", "RoomTest"], [":androidApp:lintVitalRelease", "-"]])
        self.assertFalse(self.set_stamp()["reusable"])

    def test_a_red_set_whose_failures_pass_at_master_is_not_reused_as_a_verdict(self):
        a, = self.red_members("new-a.txt", "a")
        with mock.patch.dict(os.environ, {"FAKE_STAMP": str(self.red_stamp())}):
            verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.RED, verdict["message"])
        self.assertFalse(self.set_stamp()["reusable"])

    def write_full_checks(self, checks):
        self.write(self.main, "unsynced/check/master/state.json", json.dumps({"full_checks": checks}))

    def test_a_tree_that_renamed_modules_is_not_asked_for_masters_old_check_names(self):
        self.write_full_checks([":core:test", ":ui:jvmTest"])
        a = self.join("a1", {"client/gradlew": "", "client/ui/screens/A.kt": "x"}, pid=1)
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertNotIn(":ui:jvmTest", " ".join(map(str, self.calls())))
        self.assertEqual(len(self.calls()), 1)

    def test_a_docs_submit_with_no_recorded_verdicts_lands_without_a_set(self):
        self.write_full_checks([":core:test", ":screens:jvmTest"])
        a = self.join("a1", {"docs/note.md": "x"}, pid=1)
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual(self.calls(), [])

    def tools_runs(self, outcome=(0, None), text=""):
        commands = []

        def run(command, cwd, env, out_path, on_start):
            commands.append(command)
            out_path.parent.mkdir(parents=True, exist_ok=True)
            out_path.write_text(text)
            return outcome

        self.queue.run = run
        return commands

    FOO = {"dev/tools/foo.py": "x = 1\n", "dev/tools/foo_test.py": "import foo\n"}
    FOO_TEST = ["python3", "-m", "pytest", "-q", "-p", "no:cacheprovider", "-rf", "--tb=short", "dev/tools/foo_test.py"]

    def test_a_dev_only_head_lands_at_once_past_an_open_window_with_its_tests_and_no_gradle_set(self):
        self.write_full_checks([":core:test", ":screens:jvmTest"])
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        commands = self.tools_runs()
        f = self.join("f1", self.FOO, pid=2)
        self.assertEqual(self.state()["wseq"], 2)
        kind, verdict = self.queue.step(f)
        self.assertEqual((kind, verdict["exit"]), ("verdict", train.LANDED), verdict.get("message"))
        self.assertEqual(commands, [self.FOO_TEST])
        self.assertEqual(self.calls(), [])
        self.assertEqual(self.master(), verdict["train"])
        self.assertEqual(self.state()["windows"]["1"]["state"], "open")

    def test_a_test_file_of_800_lines_runs_on_four_xdist_workers_and_a_shorter_one_in_one_process(self):
        commands = self.tools_runs()
        big = "import foo\n" + "\n" * (train.PARALLEL_TEST_LINES - 1)
        small = "import foo\n" + "\n" * (train.PARALLEL_TEST_LINES - 3)
        f = self.join("f1", {"dev/tools/foo.py": "x = 1\n", "dev/tools/foo_test.py": big, "dev/tools/bar_test.py": small}, pid=1)
        with mock.patch.object(train, "uv_offline_flags", return_value=["--offline"]):
            self.assertEqual(self.queue.step(f)[1]["exit"], train.LANDED)
        self.assertEqual(sorted(commands), sorted([
            ["uv", "run", "--quiet", "--no-project", "--offline", "--with", "pytest==9.2.0", "--with", "pytest-xdist==3.9.0", "python", "-m", "pytest", "-q",
             "-p", "no:cacheprovider", "-n", "4", "--dist", "load", "-rf", "--tb=short", "dev/tools/foo_test.py"],
            ["python3", "-m", "pytest", "-q", "-p", "no:cacheprovider", "-rf", "--tb=short", "dev/tools/bar_test.py"]]))

    def test_the_xdist_lane_runs_offline_when_the_pinned_packages_are_cached_and_online_when_not(self):
        for returncode, flags in ((0, ["--offline"]), (1, [])):
            train.uv_offline_flags.cache_clear()
            with mock.patch.object(train.subprocess, "run", return_value=subprocess.CompletedProcess([], returncode)) as run:
                self.assertEqual(train.uv_offline_flags(), flags)
            probe = run.call_args.args[0]
            self.assertIn("--offline", probe)
            self.assertTrue(all(pin in probe for pin in train.PYTEST_PINS))
        train.uv_offline_flags.cache_clear()

    def test_a_dev_only_head_is_not_joined_by_a_later_head_and_does_not_join_an_open_window(self):
        self.join("f1", self.FOO, pid=1)
        self.join("a1", {"new-a.txt": "x"}, pid=2)
        self.join("f2", {"dev/tools/bar_test.py": "x = 1\n"}, pid=3)
        windows = self.state()["windows"]
        self.assertEqual({k: (len(w["entries"]), w["fast"]) for k, w in windows.items()}, {"1": (1, True), "2": (1, False), "3": (1, True)})

    def test_a_head_of_dev_and_another_path_takes_the_normal_window_and_the_gradle_set(self):
        self.write_full_checks([":core:test"])
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        m = self.join("m1", {**self.FOO, "new-m.txt": "x"}, pid=2)
        self.assertEqual(self.state()["wseq"], 1)
        self.assertEqual(self.queue.step(a)[0], "wait")
        self.close_window()
        self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(len(self.calls()), 1)
        self.assertEqual(self.queue.step(m)[1]["exit"], train.LANDED)

    def test_a_dev_only_head_waits_for_a_running_train_but_not_for_an_open_window(self):
        self.join("a1", {"new-a.txt": "x"}, pid=1)
        with self.queue.locked() as s:
            s["windows"]["1"]["state"] = "running"
        commands = self.tools_runs()
        f = self.join("f1", self.FOO, pid=2)
        self.assertEqual(self.queue.step(f)[0], "wait")
        self.assertEqual(commands, [])
        with self.queue.locked() as s:
            s["windows"]["1"]["state"] = "done"
        self.assertEqual(self.queue.step(f)[1]["exit"], train.LANDED)

    def test_a_red_test_of_a_dev_only_head_is_final_names_the_test_and_lands_nothing(self):
        before = self.master()
        commands = self.tools_runs((1, None), "FAILED dev/tools/foo_test.py::FooTest::test_x - boom\n1 failed in 0.1s\n")
        f = self.join("f1", self.FOO, pid=1)
        verdict = self.queue.step(f)[1]
        self.assertEqual(verdict["exit"], train.RED)
        self.assertIn("dev/tools/foo_test.py::FooTest::test_x", verdict["message"])
        self.assertEqual(commands, [self.FOO_TEST])
        self.assertEqual(self.master(), before)

    def test_a_shell_file_that_no_test_names_runs_shellcheck_alone(self):
        commands = self.tools_runs()
        f = self.join("f1", {"dev/hooks/run-it": "#!/bin/sh\necho hi\n"}, pid=1)
        self.assertEqual(self.queue.step(f)[1]["exit"], train.LANDED)
        self.assertEqual(commands, [["shellcheck", "-x", "-S", "error", "dev/hooks/run-it"]])

    def test_a_shellcheck_finding_is_a_red_naming_the_file_and_line(self):
        self.tools_runs((1, None), "In dev/hooks/run-it line 2:\necho $x\n^-- SC2086\n")
        f = self.join("f1", {"dev/hooks/run-it": "#!/bin/sh\necho $x\n"}, pid=1)
        verdict = self.queue.step(f)[1]
        self.assertEqual(verdict["exit"], train.RED)
        self.assertIn("dev/hooks/run-it line 2", verdict["message"])

    def run_units(self, outcome=(0, None)):
        commands = []

        def run(command, cwd, env, out_path, on_start):
            commands.append(command)
            return outcome

        self.queue.run = run
        return commands

    def test_the_heavy_unit_tests_run_beside_the_class_shards_not_in_their_batch(self):
        self.write_full_checks([":core:test", ":desktopApp:test", ":screens:jvmTest", "go"])
        commands = self.run_units()
        a = self.join("a1", {"client/settings.gradle.kts": "x"}, pid=1)
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        tasks = sorted(tuple(command[command.index("--") + 2:]) for command in commands)
        self.assertEqual(tasks, [(":core:test", ":desktopApp:test"), (":screens:jvmTest", "go")])

    def test_no_unit_is_split_off_without_class_shards(self):
        self.write_full_checks([":core:test", "go"])
        commands = self.run_units()
        a = self.join("a1", {"client/settings.gradle.kts": "x"}, pid=1)
        self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(len(commands), 1)

    def test_units_end_in_the_worst_status_and_red_ones_share_one_log(self):
        one, two = self.tmp / "one.log", self.tmp / "two.log"
        one.write_text("a failed\n")
        two.write_text("b failed\n")
        status, merged = self.queue.merge_units([(train.RED, str(one)), (train.RED, str(two))], self.tmp / "train-1.log")
        self.assertEqual(status, train.RED)
        self.assertEqual(Path(merged).read_text(), "a failed\n\nb failed\n")
        self.assertEqual(self.queue.merge_units([(train.RED, str(one)), (train.TIMED_OUT, None)], self.tmp / "t.log")[0], train.TIMED_OUT)
        self.assertEqual(self.queue.merge_units([(0, str(one)), (train.RED, str(two))], self.tmp / "t.log"), (train.RED, str(two)))
        self.assertEqual(self.queue.merge_units([(0, str(one)), (train.MASTER_RED, str(two))], self.tmp / "t.log")[0], train.MASTER_RED)

    def test_a_unit_killed_by_the_kernel_beside_a_red_unit_is_named_as_an_oom_kill_with_its_own_log(self):
        self.write_full_checks([":core:test", ":desktopApp:test", ":screens:jvmTest", "go"])
        killed, red = self.tmp / "killed.log", self.tmp / "red.log"
        killed.write_text("> Task :screens:compileKotlinWasmJs\ndev/gradle: the build passed its memory cap (MemoryMax=10G, swap 30 GB total) "
                          "and the kernel stopped it (oom-kill)\n")
        red.write_text("> Task :core:test FAILED\n")
        self.queue.run = lambda command, cwd, env, out_path, on_start: (1, str(red)) if ":core:test" in command else (143, str(killed))
        a = self.join("a1", {"client/settings.gradle.kts": "x"}, pid=1)
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.BROKEN)
        self.assertEqual(verdict["log"], str(killed))
        self.assertRegex(verdict["message"], r"the kernel killed the build at its memory cap \(oom-kill, exit 143\), nothing landed")

    def killed_by_the_kernel(self, times):
        killed = self.tmp / "killed.log"
        killed.write_text("> Task :screens:compileKotlinWasmJs\ndev/gradle: the build passed its memory cap (MemoryMax=10G, swap 30 GB total) "
                          "and the kernel stopped it (oom-kill)\n")
        self.write_full_checks([":core:test", ":desktopApp:test", ":screens:jvmTest", "go"])
        commands = []

        def run(command, cwd, env, out_path, on_start):
            commands.append(command)
            if ":screens:jvmTest" in command and sum(":screens:jvmTest" in earlier for earlier in commands) <= times:
                return 143, str(killed)
            return 0, None

        self.queue.run = run
        return commands, killed

    def test_a_set_killed_by_the_kernel_once_runs_again_and_lands_when_the_second_run_passes(self):
        commands, _ = self.killed_by_the_kernel(1)
        a = self.join("a1", {"client/settings.gradle.kts": "x"}, pid=1)
        with contextlib.redirect_stderr(io.StringIO()) as err:
            verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual(sum(":screens:jvmTest" in command for command in commands), 2)
        self.assertIn("event=train_set_requeued reason=oom_kill attempt=1", err.getvalue())
        self.assertEqual(self.master(), verdict["train"])

    def test_a_second_oom_kill_gives_the_verdict_that_names_it(self):
        commands, killed = self.killed_by_the_kernel(2)
        a = self.join("a1", {"client/settings.gradle.kts": "x"}, pid=1)
        with contextlib.redirect_stderr(io.StringIO()) as err:
            verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.BROKEN)
        self.assertEqual(verdict["log"], str(killed))
        self.assertRegex(verdict["message"], r"the kernel killed the build at its memory cap \(oom-kill, exit 143\), nothing landed; tools/test/verify --submit again")
        self.assertEqual(sum(":screens:jvmTest" in command for command in commands), 2)
        self.assertEqual(err.getvalue().count("event=train_set_requeued"), 1)
        self.assertNotIn("new", sh(self.main, "git", "log", "-1", "--format=%s"))

    def test_a_change_of_the_gradle_init_script_moves_every_check_key(self):
        tasks = [":core:test", ":screens:jvmTest", "go", "detekt"]
        self.write(self.main, "dev/tools/skip-tests.init.gradle", "a\n")
        self.commit(self.main, "init script")
        with mock.patch.object(verify_stamps, "BUILD_READ_TOOLS", set()):
            before = train.input_keys(self.main, "HEAD", tasks)
            self.write(self.main, "dev/tools/skip-tests.init.gradle", "b\n")
            self.commit(self.main, "init script changed")
            after = train.input_keys(self.main, "HEAD", tasks)
        self.assertEqual({task for task in tasks if before[task] == after[task]}, set())

    def test_a_red_set_records_the_keys_of_its_passed_checks(self):
        self.write_full_checks([":core:test", ":screens:jvmTest"])
        a, = self.red_members("new-a.txt", "a")
        with mock.patch.dict(os.environ, {"FAKE_STAMP": str(self.red_stamp({":core:test": "pass", ":screens:jvmTest": "fail"}))}):
            self.queue.step(a)
        keys = json.loads((self.main / train.KEYS_FILE).read_text())
        self.assertEqual(sorted(keys), [":core:test"])

    def test_a_failure_that_master_already_has_blames_no_member_and_the_set_lands_in_the_same_pass(self):
        a, b = self.red_members("a.txt", "a", "b")
        base = self.master()
        first, second = self.queue.step(a)[1], self.queue.step(b)[1]
        self.assertEqual((first["exit"], second["exit"]), (train.LANDED, train.LANDED), first["message"])
        self.assertIn(f"also fails at master {base[:9]}", first["message"])
        reruns = [line for line in self.calls()[1:] if not line.endswith("--no-reuse")]
        self.assertEqual(len(reruns), 1, reruns)
        self.assertEqual(reruns[0].split()[1], base)

    def test_a_failure_that_also_fails_at_master_goes_into_the_red_record_and_the_set_lands(self):
        a, = self.red_members("a.txt", "a")
        base = self.master()
        sort = mock.patch.dict(os.environ, {"FAKE_SORT": verify_stamps.__file__, "FAKE_STAMP": str(self.red_stamp())})
        sort.start()
        self.addCleanup(sort.stop)
        first = self.queue.step(a)[1]
        self.assertEqual(first["exit"], train.LANDED, first["message"])
        self.assertIn("3 new", first["message"])
        record = json.loads((self.main / train.MASTER_DIR / "red.json").read_text())
        self.assertEqual(record["first_red"], base)
        self.assertEqual(sorted(e["check"] for e in record["entries"]),
                         [":androidApp:lintVitalRelease", ":screens:jvmTest FeedTest.scrolls", ":screens:jvmTest RoomTest.opens"])
        self.assertEqual({(e["checked"], e["bisect"]["culprit"]) for e in record["entries"]}, {(base, None)})
        self.assertFalse(self.set_stamp()["reusable"])
        self.assertIn("a.txt", sh(self.main, "git", "ls-files"))

    def test_a_set_failure_no_record_entry_holds_is_not_in_the_record(self):
        record = self.main / train.MASTER_DIR / "red.json"
        record.parent.mkdir(parents=True, exist_ok=True)
        record.write_text(json.dumps({"opened": 0, "first_red": "x", "entries": []}))
        (self.tmp / "red.log").write_text(RED_LOG)
        self.assertFalse(self.queue.all_in_record(self.tmp / "red.log"))

    def test_a_red_member_is_blamed_only_after_master_passes_the_failing_tasks(self):
        a, b = self.red_members("new-a.txt", "a", "b")
        base = self.master()
        self.assertEqual(self.queue.step(a)[1]["exit"], train.RED)
        heads = [line.split()[1] for line in self.calls()]
        self.assertEqual(heads[1], base)
        self.assertEqual(len(heads), 5, heads)

    def test_the_set_and_its_reruns_go_ahead_of_other_gradle_waiters(self):
        a, _ = self.red_members("", "a", "b")
        urgent = []
        real = self.queue.run

        def run(command, cwd, env, out_path, on_start):
            urgent.append(env.get("FRESENCE_GRADLE_URGENT"))
            return real(command, cwd, env, out_path, on_start)

        self.queue.run = run
        with mock.patch.dict(os.environ, {"FAKE_RED_CALLS": "1"}):
            self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(urgent, ["1"] * 5)

    def test_a_red_set_runs_fail_fast_and_its_members_land_only_after_a_completion_with_no_stamp_and_the_class_store_on(self):
        a, _ = self.red_members("", "a", "b")
        seen = []
        real = self.queue.run

        def run(command, cwd, env, out_path, on_start):
            seen.append((env.get("FRESENCE_VERIFY_FAIL_FAST"), "--no-reuse" in command, env.get("FRESENCE_RESULT_STORE")))
            return real(command, cwd, env, out_path, on_start)

        self.queue.run = run
        with mock.patch.dict(os.environ, {"FAKE_RED_CALLS": "1"}):
            self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(seen[0][0], "1")
        self.assertEqual({fail_fast for fail_fast, _, _ in seen[1:]}, {"0"})
        self.assertEqual(seen[-1][1:], (True, "on"))
        self.assertFalse(any(fresh for _, fresh, _ in seen[:-1]))

    def test_a_green_set_lands_without_a_completion(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.close_window()
        self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(len(self.calls()), 1, self.calls())

    def test_a_completion_red_only_where_the_set_was_already_judged_keeps_the_verdict_and_a_new_red_is_localized(self):
        cut, same, new, other = (self.tmp / n for n in ("cut.log", "same.log", "new.log", "other.log"))
        cut.write_text(RED_LOG)
        same.write_text(RED_LOG.replace("FeedTest[jvm] > scrolls[jvm] FAILED", "").replace("> Task :androidApp:lintVitalRelease FAILED", ""))
        new.write_text(RED_LOG.replace("FeedTest", "ChatTest"))
        other.write_text("> Task :core:test FAILED\nBUILD FAILED in 9s\n")
        self.assertTrue(train.judged(same, cut, self.main))
        self.assertFalse(train.judged(new, cut, self.main))
        self.assertFalse(train.judged(other, cut, self.main))
        self.assertFalse(train.judged(self.tmp / "missing.log", cut, self.main))

    def test_the_set_and_its_reruns_go_to_the_offload_host_first_so_local_slots_stay_with_lanes(self):
        a, _ = self.red_members("", "a", "b")
        offload_first = []
        real = self.queue.run

        def run(command, cwd, env, out_path, on_start):
            offload_first.append(env.get("FRESENCE_OFFLOAD_FIRST"))
            return real(command, cwd, env, out_path, on_start)

        self.queue.run = run
        with mock.patch.dict(os.environ, {"FAKE_RED_CALLS": "1"}):
            self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(offload_first, ["1"] * 5)

    def test_the_set_checks_the_train_tree_not_the_tree_of_the_leaders_dev_verify(self):
        a, _ = self.red_members("", "a", "b")
        roots = []
        real = self.queue.run

        def run(command, cwd, env, out_path, on_start):
            roots.append((env.get("VERIFY_ROOT"), env.get("VERIFY_COPY")))
            return real(command, cwd, env, out_path, on_start)

        self.queue.run = run
        leader = {"VERIFY_ROOT": str(self.tmp / "leader-worktree"), "VERIFY_COPY": "/tmp/leader-copy", "FAKE_RED_CALLS": "1"}
        with mock.patch.dict(os.environ, leader):
            self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(roots, [(None, None)] * 5)

    def test_a_lanes_gradle_tree_pin_does_not_reach_the_runs_in_the_train_and_pool_worktrees(self):
        lane = {"FRESENCE_GRADLE_TREE": "/lane/worktree", "FRESENCE_GRADLE_HARNESS": "/lane/main", "KEEP_ME": "1"}
        with mock.patch.dict(os.environ, lane):
            for env in (train.train_tree_env(), train.loop_env(self.tmp, "cycle")):
                self.assertEqual([k for k in ("FRESENCE_GRADLE_TREE", "FRESENCE_GRADLE_HARNESS") if k in env], [])
                self.assertEqual(env["KEEP_ME"], "1")

    def test_a_red_stamp_that_cannot_be_read_needs_a_human_and_lands_nothing(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.close_window()
        with mock.patch.dict(os.environ, {"FAKE_STATUS": "1"}):
            verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.RED)
        self.assertIn("needs a human", verdict["message"])
        self.assertEqual(len(self.calls()), 1)
        self.assertNotIn("new-a.txt", sh(self.main, "git", "ls-files"))

    def test_an_unexpected_set_status_is_broken_with_the_raw_status(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.close_window()
        with mock.patch.dict(os.environ, {"FAKE_STATUS": "3"}):
            verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.BROKEN)
        self.assertIn("exit 3", verdict["message"])

    def test_a_train_over_a_red_master_lands_when_every_failure_is_in_the_record(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        b = self.join("b1", {"new-b.txt": "y"}, pid=2)
        self.close_window()
        with mock.patch.dict(os.environ, {"FAKE_STATUS": "4"}):
            first = self.queue.step(a)[1]
        self.assertEqual((first["exit"], self.queue.step(b)[1]["exit"]), (train.LANDED, train.LANDED), first["message"])
        self.assertIn("every failure of its set is in the red master record", first["message"])
        self.assertIn("new-b.txt", sh(self.main, "git", "ls-files"))
        self.assertEqual(len(self.calls()), 2)

    def test_suspend_reruns_the_set_once_and_lands_when_it_passes(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.close_window()
        real = self.queue.run
        calls = []

        def suspended(command, cwd, env, out_path, on_start):
            calls.append(out_path)
            if len(calls) == 1:
                return 75, None
            return real(command, cwd, env, out_path, on_start)

        self.queue.run = suspended
        self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(len(calls), 2)
        self.assertNotEqual(calls[0], calls[1])

    def test_suspend_on_both_attempts_gives_no_verdict_and_does_not_blame_a_member(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.close_window()
        with mock.patch.dict(os.environ, {"FAKE_STATUS": "75"}):
            verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], 75)
        self.assertIn("no verdict", verdict["message"])
        self.assertEqual(len(self.calls()), 2)
        self.assertNotIn("new-a.txt", sh(self.main, "git", "ls-files"))

    def test_a_timed_out_set_is_passed_as_124(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.close_window()
        with mock.patch.dict(os.environ, {"FAKE_STATUS": "124"}):
            self.assertEqual(self.queue.step(a)[1]["exit"], train.TIMED_OUT)

    def test_a_waiter_takes_over_a_dead_leader_before_the_window_closes(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        b = self.join("b1", {"new-b.txt": "y"}, pid=2)
        self.join("c1", {"new-c.txt": "z"}, pid=3)
        self.clock.now += 100
        self.dead.add(1)
        self.assertEqual(self.queue.step(b)[0], "wait")
        self.assertEqual(self.state()["windows"]["1"]["leader"], b)
        self.close_window()
        verdict = self.queue.step(b)[1]
        self.assertEqual(verdict["exit"], train.LANDED)
        self.assertIn("2 branches: b1, c1", verdict["message"])
        self.assertNotIn("new-a.txt", self.calls()[0])
        self.assertIsNotNone(a)

    def test_a_waiter_takes_over_a_train_whose_leader_died_mid_run(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        b = self.join("b1", {"new-b.txt": "y"}, pid=2)
        stale = self.main / "unsynced/wt/train-1"
        sh(self.main, "git", "worktree", "add", "-q", "-b", "train-1", str(stale), "master")
        with self.queue.locked() as s:
            s["tseq"] = 1
            s["windows"]["1"].update(state="running", train={"n": 1, "dir": str(stale), "branch": "train-1", "pgid": None})
        self.close_window()
        self.dead.add(1)
        verdict = self.queue.step(b)[1]
        self.assertEqual(verdict["exit"], train.LANDED)
        self.assertFalse(stale.exists())
        self.assertEqual(sh(self.main, "git", "branch", "--list", "train-1"), "")
        self.assertEqual(self.master(), verdict["train"])
        self.assertIsNotNone(a)

    def test_a_leader_stopped_mid_run_reopens_the_window_for_a_waiter(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        b = self.join("b1", {"new-b.txt": "y"}, pid=2)
        real = self.queue.run_default

        def stopped(command, cwd, env, out_path, on_start):
            raise SystemExit(143)

        self.queue.run = stopped
        self.close_window()
        with self.assertRaises(SystemExit):
            self.queue.step(a)
        self.assertFalse((self.main / "unsynced/wt/train-1").exists())
        self.assertEqual(sh(self.main, "git", "branch", "--list", "train-*"), "")
        self.queue.leave(a)
        self.queue.run = real
        verdict = self.queue.step(b)[1]
        self.assertEqual(verdict["exit"], train.LANDED)
        self.assertNotIn("new-a.txt", self.calls()[0])

    def test_an_entry_whose_process_died_is_not_put_on_the_train(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.join("b1", {"new-b.txt": "y"}, pid=2)
        self.dead.add(2)
        self.close_window()
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.LANDED)
        self.assertNotIn("new-b.txt", self.calls()[0])

    def test_a_branch_arriving_during_the_run_waits_for_the_next_window(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        wt, head = self.branch("c1", {"new-c.txt": "z"})
        arrivals = []
        real = self.queue.run_default

        def run(command, cwd, env, out_path, on_start):
            arrivals.append(self.queue.enqueue(wt, "c1", head, pid=3, start="x"))
            return real(command, cwd, env, out_path, on_start)

        self.queue.run = run
        self.close_window()
        first = self.queue.step(a)[1]
        c = arrivals[0]
        self.assertEqual(first["exit"], train.LANDED)
        self.assertNotIn("new-c.txt", self.calls()[0])
        self.assertEqual(self.state()["entries"][c]["window"], 2)
        self.queue.run = real
        second = self.queue.step(c)[1]
        self.assertEqual(second["exit"], train.LANDED)
        self.assertEqual(len(self.calls()), 2)
        self.assertIn("new-a.txt,new-c.txt", self.calls()[1])

    def test_a_window_does_not_cut_its_train_while_the_earlier_one_runs(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        with self.queue.locked() as s:
            s["windows"]["1"]["state"] = "running"
        c = self.join("c1", {"new-c.txt": "z"}, pid=3)
        self.close_window()
        kind, text = self.queue.step(c)
        self.assertEqual((kind, self.state()["entries"][c]["window"]), ("wait", 2))
        self.assertIn("waits for window 1", text)
        self.assertEqual(self.calls(), [])
        self.assertIsNotNone(a)

    def test_landing_with_an_old_impact_map_records_it_from_the_train_tree(self):
        queue = self.make_queue(command=self.queue.command, record=["true"])
        wt, head = self.branch("a1", {"new-a.txt": "x"})
        a = queue.enqueue(wt, "a1", head, pid=1, start="x")
        self.close_window()
        with mock.patch.object(train.Queue, "start_recorder") as record:
            self.assertEqual(queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(record.call_args.args[0]["dir"], str(self.main / "unsynced/wt/train"))

    def test_the_recorder_runs_in_a_tree_of_its_own_at_the_train_tip_and_survives_the_next_cut(self):
        queue = self.make_queue(record=["sh", "-c", "pwd > ../recorded; sleep 30"])
        dir = self.main / "unsynced/wt/train"
        sh(self.main, "git", "worktree", "add", "-q", "-b", "train", str(dir), "master")
        proc = queue.start_recorder({"n": 1, "dir": str(dir), "branch": "train", "pgid": None})
        self.addCleanup(train.stop_group, proc.pid)
        for _ in range(100):
            if (self.main / "unsynced/wt/recorded").exists():
                break
            time.sleep(0.05)
        tree = self.main / "unsynced/wt/record"
        self.assertEqual((self.main / "unsynced/wt/recorded").read_text().strip(), str(tree))
        self.assertEqual(sh(tree, "git", "rev-parse", "HEAD"), sh(dir, "git", "rev-parse", "HEAD"))
        self.assertEqual(train.running_recorder(self.main), proc.pid)
        self.assertIsNone(queue.start_recorder({"n": 2, "dir": str(dir), "branch": "train", "pgid": None}))
        self.assertEqual(train.running_recorder(self.main), proc.pid)
        self.assertIsNone(proc.poll())

    def test_a_cut_leaves_a_running_recorder_alone(self):
        queue = self.make_queue(record=["sleep", "30"])
        proc = subprocess.Popen(["sleep", "30"], start_new_session=True)
        self.addCleanup(proc.wait)
        self.addCleanup(proc.kill)
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        train.recorder_file(self.main).parent.mkdir(parents=True, exist_ok=True)
        train.recorder_file(self.main).write_text(f"{proc.pid} {train.pid_start(proc.pid)}\n")
        queue.step(a)
        self.assertIsNone(proc.poll())
        self.assertEqual(train.running_recorder(self.main), proc.pid)

    def test_two_queues_of_one_checkout_start_one_recorder(self):
        first = self.make_queue(record=["sleep", "30"])
        other = train.Queue(self.tmp / "headless-queue", self.main, poll=1, clock=self.clock, sleep=self.clock.sleep, record=["sleep", "30"],
                            idle_window=300, presubmit=[self.verify])
        dir = self.main / "unsynced/wt/train"
        sh(self.main, "git", "worktree", "add", "-q", "-b", "train", str(dir), "master")
        proc = first.start_recorder({"n": 1, "dir": str(dir), "branch": "train", "pgid": None})
        self.addCleanup(train.stop_group, proc.pid)
        self.assertIsNone(other.start_recorder({"n": 1, "dir": str(dir), "branch": "train", "pgid": None}))
        self.assertEqual(train.running_recorder(self.main), proc.pid)

    def test_a_recorder_that_ended_lets_the_next_one_start(self):
        queue = self.make_queue(record=["true"])
        dir = self.main / "unsynced/wt/train"
        sh(self.main, "git", "worktree", "add", "-q", "-b", "train", str(dir), "master")
        first = queue.start_recorder({"n": 1, "dir": str(dir), "branch": "train", "pgid": None})
        first.wait()
        self.assertIsNone(train.running_recorder(self.main))
        second = queue.start_recorder({"n": 2, "dir": str(dir), "branch": "train", "pgid": None})
        self.assertIsNotNone(second)
        second.wait()

    def test_no_record_when_a_fresh_map_exists(self):
        queue = self.make_queue(command=self.queue.command, record=["true"])
        self.write(self.main, "unsynced/impact/ui-jvmTest-abc.json", "{}")
        self.assertTrue(queue.impact_old())
        self.write(self.main, "unsynced/impact/desktopApp-roborazzi-abc.json", "{}")
        self.assertFalse(queue.impact_old())
        self.clock.now = os.path.getmtime(self.main / "unsynced/impact/ui-jvmTest-abc.json") + 13 * 3600
        self.assertTrue(queue.impact_old())

    def test_failing_tasks_name_classes_whole_tasks_and_go(self):
        log = RED_LOG + "--- FAIL: TestRoom (0.00s)\n    room_test.go:1: boom\nFAIL\tgithub.com/ug3n/Fresence/server\n"
        tasks = train.failing_tasks(log, self.main)
        self.assertEqual(tasks[":screens:jvmTest"], {"RoomTest", "FeedTest"})
        self.assertIsNone(tasks[":androidApp:lintVitalRelease"])
        self.assertIn("go", tasks)

    def test_status_paths_covers_renames_and_untracked_files(self):
        sh(self.main, "git", "mv", "a.txt", "renamed.txt")
        self.write(self.main, "dir/new.txt", "n")
        self.assertEqual(train.status_paths(self.main), {"a.txt", "renamed.txt", "dir/new.txt"})

    def cli(self, wt):
        with mock.patch.dict(os.environ, {"FRESENCE_TRAIN_DIR": str(self.tmp / "cli-queue")}), contextlib.redirect_stderr(io.StringIO()) as err:
            return train.enqueue_cli(wt), err.getvalue()

    def test_cli_refuses_a_dirty_worktree(self):
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        self.write(wt, "a.txt", "dirty\n")
        self.assertEqual(self.cli(wt)[0], train.USAGE)

    def test_cli_answers_0_already_on_master_for_a_branch_whose_patches_are_on_master(self):
        wt, head = self.branch("a1", {"new-a.txt": "x"})
        self.write(self.main, "other.txt", "o")
        self.commit(self.main, "other")
        sh(self.main, "git", "cherry-pick", head)
        self.assertNotEqual(self.master(), head)
        code, text = self.cli(wt)
        self.assertEqual(code, train.LANDED)
        self.assertIn("already on master", text)
        self.assertEqual(self.cli(self.main)[0], train.LANDED)

    def test_cli_refuses_a_branch_with_merge_commits(self):
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        sh(wt, "git", "switch", "-q", "-c", "side", "master")
        self.write(wt, "side.txt", "s")
        self.commit(wt, "side")
        sh(wt, "git", "switch", "-q", "a1")
        sh(wt, "git", "merge", "-q", "--no-ff", "-m", "merge side", "side")
        code, text = self.cli(wt)
        self.assertEqual(code, train.USAGE)
        self.assertIn("merge commits", text)

    def test_cli_refuses_when_signing_needs_the_agent(self):
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        config = Path(os.environ["GIT_CONFIG_GLOBAL"])
        config.write_text(config.read_text().replace(str(self.tmp / "key"), "/nonexistent/key.pub"))
        code, text = self.cli(wt)
        self.assertEqual(code, train.USAGE)
        self.assertIn("signing needs the agent: ssh-add", text)

    def test_train_refuses_before_signing_when_the_key_was_removed_from_the_agent(self):
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        subprocess.run(["ssh-add", "-d", str(self.tmp / "key.pub")], check=True, capture_output=True)
        code, text = self.cli(wt)
        self.assertEqual(code, train.USAGE)
        self.assertIn("! ssh-add ~/.ssh/id_rsa", text)
        self.assertIn("continue other work instead of retrying", text)

    def test_cli_runs_the_whole_way_with_a_real_process_entry(self):
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        env = {"FRESENCE_TRAIN_DIR": str(self.tmp / "cli-queue"), "FRESENCE_TRAIN_IDLE_WINDOW": "0", "FRESENCE_TRAIN_POLL": "0.01",
               "FRESENCE_TRAIN_VERIFY": str(self.tmp / "fake-verify"), "FRESENCE_TRAIN_RECORD": "true"}
        with mock.patch.dict(os.environ, env), mock.patch.object(train.Queue, "start_recorder"):
            self.assertEqual(train.enqueue_cli(wt), train.LANDED)
        self.assertTrue((self.main / "new-a.txt").exists())

    def submit(self, wt, paths=("new-a.txt",)):
        sha = sh(wt, "git", "rev-parse", "HEAD")
        rid = verify_stamps.submit_request(self.main / train.SUBMIT_DIR, sha, sh(wt, "git", "rev-parse", "HEAD^{tree}"), "other", str(wt),
                                           self.master(), list(paths))
        path = self.main / train.SUBMIT_DIR / f"{rid}.json"
        path.write_text(json.dumps({**json.loads(path.read_text()), "branch": sh(wt, "git", "branch", "--show-current"), "pid": os.getpid()}))
        return rid

    def process(self, rid):
        return train.process_submit(self.queue, self.main, rid, report=lambda _text: None)

    def test_a_submitted_request_lands_through_the_queue_and_gets_its_verdict_file(self):
        wt, head = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        self.assertEqual(train.pending_submits(self.main), [rid])
        verdict = self.process(rid)
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual((verdict["id"], verdict["sha"], verdict["branch"]), (rid, head, "a1"))
        self.assertTrue((self.main / "new-a.txt").exists())
        self.assertEqual(json.loads((self.main / train.SUBMIT_DIR / f"{rid}.verdict.json").read_text()), verdict)
        self.assertEqual(train.pending_submits(self.main), [])

    def test_a_submitted_request_is_processed_once(self):
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        first = self.process(rid)
        self.assertEqual(self.process(rid), first)
        self.assertEqual(len(self.calls()), 1)

    def test_a_record_entry_written_without_the_task_is_held_as_a_class_of_the_store_task(self):
        entry = {"check": "MediaNeighbourClipTest.aClip", "kind": "test", "line": "ComposeTimeoutException"}
        self.assertEqual(train.held_task(entry), ":screens:jvmTest")
        self.assertEqual(train.held_class(entry), "MediaNeighbourClipTest")
        failure = train.build_digest.Failure("test", ":screens:jvmTest", "MediaNeighbourClipTest > aClip", qualified="app.MediaNeighbourClipTest")
        self.assertTrue(train.fails_entry(failure, entry))

    def test_a_request_held_by_another_process_is_left_to_it(self):
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        with (self.main / train.SUBMIT_DIR / f"{rid}.lock").open("a") as held:
            fcntl.flock(held, fcntl.LOCK_EX)
            self.assertIsNone(self.process(rid))
        self.assertEqual(self.calls(), [])
        self.assertEqual(train.pending_submits(self.main), [rid])

    def test_a_submit_lands_the_requested_sha_not_a_later_commit_of_the_lane(self):
        wt, head = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        self.write(wt, "later.txt", "l")
        self.commit(wt, "feat: later")
        verdict = self.process(rid)
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual(self.master(), head)
        self.assertFalse((self.main / "later.txt").exists())

    def test_a_request_of_a_lane_that_switched_branches_lands_on_the_recorded_branch(self):
        wt, head = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        sh(wt, "git", "switch", "-q", "-c", "b2", "master")
        verdict = self.process(rid)
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual((verdict["branch"], self.master()), ("a1", head))

    def test_a_request_of_a_lane_in_detached_head_lands(self):
        wt, head = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        sh(wt, "git", "switch", "-q", "--detach", "master")
        verdict = self.process(rid)
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual(self.master(), head)

    def test_a_request_whose_recorded_branch_was_renamed_lands_under_the_branch_that_holds_the_sha(self):
        wt, head = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        sh(wt, "git", "branch", "-m", "a1", "a1-renamed")
        verdict = self.process(rid)
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertEqual((verdict["branch"], self.master()), ("a1-renamed", head))

    def test_a_request_records_the_branch_and_pid_the_drain_reads(self):
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        request = json.loads((self.main / train.SUBMIT_DIR / f"{self.submit(wt)}.json").read_text())
        self.assertEqual((request["branch"], request["pid"]), ("a1", os.getpid()))

    def test_the_master_loop_starts_leftover_requests_with_no_verdict_and_no_live_lock(self):
        a, _ = self.branch("a1", {"new-a.txt": "x"})
        b, _ = self.branch("b1", {"new-b.txt": "y"})
        c, _ = self.branch("c1", {"new-c.txt": "z"})
        left, held, done = self.submit(a), self.submit(b, ("new-b.txt",)), self.submit(c, ("new-c.txt",))
        self.process(done)
        started = []
        with (self.main / train.SUBMIT_DIR / f"{held}.lock").open("a") as lock, mock.patch.object(train.MasterLoop, "run", return_value=0), \
                contextlib.redirect_stderr(io.StringIO()):
            fcntl.flock(lock, fcntl.LOCK_EX)
            self.assertEqual(train.master_cli(self.main, spawn=started.append), 0)
        self.assertEqual(started, [left])

    def test_a_request_whose_sha_left_the_branch_is_dropped_without_a_set(self):
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        sh(wt, "git", "commit", "-q", "--amend", "-m", "feat: a1 reworded")
        verdict = self.process(rid)
        self.assertEqual(verdict["exit"], train.USAGE)
        self.assertIn("is no longer on a1", verdict["message"])
        self.assertEqual(self.calls(), [])

    def test_a_request_whose_worktree_is_gone_is_dropped_without_a_set(self):
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        sh(self.main, "git", "worktree", "remove", "--force", str(wt))
        verdict = self.process(rid)
        self.assertEqual(verdict["exit"], train.USAGE)
        self.assertIn("is gone", verdict["message"])
        self.assertEqual(self.calls(), [])

    def test_a_red_submit_writes_a_red_card_entry_naming_the_request(self):
        wt, head = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        (self.tmp / "red.log").write_text(RED_LOG)
        with mock.patch.dict(os.environ, {"FAKE_LOG": str(self.tmp / "red.log"), "FAKE_RED_FILES": "new-a.txt"}):
            verdict = self.process(rid)
        self.assertEqual(verdict["exit"], train.RED, verdict["message"])
        self.assertFalse((self.main / "new-a.txt").exists())
        red = verdict["red"]
        self.assertEqual((red["request"], red["branch"], red["first_red"], red["kind"]), (rid, "a1", head, "submit"))
        self.assertIn(rid, red["check"])
        self.assertEqual(red["line"], verdict["message"])

    def test_the_drain_starts_one_process_per_request_without_a_verdict(self):
        a, _ = self.branch("a1", {"new-a.txt": "x"})
        done = self.submit(a)
        self.process(done)
        b, _ = self.branch("b1", {"new-b.txt": "y"})
        waiting = self.submit(b, ("new-b.txt",))
        started = []
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(train.drain_cli(self.main, spawn=started.append), 0)
        self.assertEqual(started, [waiting])

    def test_a_submit_whose_own_scoped_set_passed_lands_at_once_with_no_set_on_the_merged_tree(self):
        self.queue = self.make_queue(command=[self.verify, "--full"], idle_window=train.IDLE_WINDOW_SECONDS)
        self.write(self.main, "a.txt", "master moved\n")
        self.commit(self.main, "feat: master moves")
        wt, head = self.branch("a1", {"new-a.txt": "x"})
        start = self.clock()
        verdict = self.process(self.submit(wt))
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        self.assertLess(self.clock() - start, 10)
        self.assertTrue((self.main / "new-a.txt").exists())
        self.assertEqual((self.main / "a.txt").read_text(), "master moved\n")
        call, = self.calls()
        self.assertEqual(call.split(" ")[0], str(wt))
        self.assertEqual(call.split(" ")[1], head)
        self.assertTrue(call.endswith(" new-a.txt"), call)
        result = json.loads(next((self.main / train.SUBMIT_DIR).glob("*.result.json")).read_text())
        self.assertEqual(result["verdict"], "green")

    def test_a_submit_whose_own_scoped_set_is_red_never_lands_and_never_joins_the_queue(self):
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        before = self.master()
        with mock.patch.dict(os.environ, {"FAKE_RED_FILES": "new-a.txt"}):
            verdict = self.process(self.submit(wt))
        self.assertEqual(verdict["exit"], train.RED, verdict["message"])
        self.assertTrue(verdict["message"].startswith("presubmit red at "), verdict["message"])
        self.assertEqual(self.master(), before)
        self.assertFalse((self.tmp / "queue/state.json").exists())
        self.assertEqual(len(self.calls()), 1)

    def test_a_submit_that_conflicts_with_master_after_a_green_presubmit_gets_the_conflict_exit(self):
        self.queue = self.make_queue(command=[self.verify, "--full"], idle_window=train.IDLE_WINDOW_SECONDS)
        wt, _ = self.branch("a1", {"a.txt": "from a\n"})
        self.write(self.main, "a.txt", "from master\n")
        self.commit(self.main, "feat: master moves")
        before = self.master()
        verdict = self.process(self.submit(wt, ("a.txt",)))
        self.assertEqual(verdict["exit"], train.CONFLICT, verdict["message"])
        self.assertEqual(self.master(), before)

    def test_a_submit_whose_lane_moved_on_runs_its_scoped_set_on_the_rebased_tree_before_it_lands(self):
        self.queue = self.make_queue(command=[self.verify, "--full"], idle_window=train.IDLE_WINDOW_SECONDS)
        wt, head = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        self.write(wt, "later.txt", "l")
        self.commit(wt, "feat: later")
        verdict = self.process(rid)
        self.assertEqual(verdict["exit"], train.LANDED, verdict["message"])
        call, = self.calls()
        self.assertEqual(call.split(" ")[0], str(self.main / "unsynced/wt/train"))
        self.assertTrue(call.endswith(" new-a.txt"), call)
        self.assertNotIn("--full", call)

    def test_a_submit_whose_presubmit_was_left_to_the_queue_records_why_in_its_log_and_result(self):
        self.queue = self.make_queue(command=[self.verify, "--full"], idle_window=train.IDLE_WINDOW_SECONDS)
        wt, head = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        self.write(wt, "later.txt", "l")
        self.commit(wt, "feat: later")
        self.process(rid)
        folder = self.main / train.SUBMIT_DIR
        self.assertIn("submit_head_moved", (folder / f"{rid}.log").read_text())
        result = json.loads((folder / f"{rid}.result.json").read_text())
        self.assertEqual((result["verdict"], result["id"]), ("stale", rid))

    def test_a_red_scoped_set_on_the_rebased_tree_never_lands(self):
        self.queue = self.make_queue(command=[self.verify, "--full"], idle_window=train.IDLE_WINDOW_SECONDS)
        wt, _ = self.branch("a1", {"new-a.txt": "x"})
        rid = self.submit(wt)
        self.write(wt, "later.txt", "l")
        self.commit(wt, "feat: later")
        before = self.master()
        with mock.patch.dict(os.environ, {"FAKE_RED_FILES": "new-a.txt"}):
            verdict = self.process(rid)
        self.assertEqual(verdict["exit"], train.RED, verdict["message"])
        self.assertEqual(self.master(), before)


    def test_a_failed_signature_in_a_cherry_pick_is_broken_with_gits_message_not_a_conflict(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.join("b1", {"new-b.txt": "y"}, pid=2)
        config = Path(os.environ["GIT_CONFIG_GLOBAL"])
        config.write_text(config.read_text().replace(str(self.tmp / "key"), "/nonexistent/key.pub") + "[commit]\n\tgpgsign = true\n")
        self.close_window()
        verdict = self.queue.step(a)[1]
        self.assertEqual(verdict["exit"], train.BROKEN, verdict["message"])
        self.assertIn("without a conflict", verdict["message"])
        self.assertIn("key", verdict["message"])
        self.assertEqual(self.calls(), [])

    def stack(self):
        wt_a, head_a = self.branch("a1", {"new-a.txt": "x"})
        wt_b = self.tmp / "wt-b1"
        sh(self.main, "git", "worktree", "add", "-q", "-b", "b1", str(wt_b), "a1")
        self.write(wt_b, "new-b.txt", "y")
        self.commit(wt_b, "feat: b1")
        head_b = sh(wt_b, "git", "rev-parse", "HEAD")
        a = self.queue.enqueue(wt_a, "a1", head_a, pid=1, start="x")
        b = self.queue.enqueue(wt_b, "b1", head_b, pid=2, start="x")
        return a, b, head_b

    def test_a_linear_stack_is_taken_as_it_is_without_cherry_picks(self):
        a, b, head_b = self.stack()
        self.close_window()
        verdict = self.queue.step(a)[1]
        self.assertEqual((verdict["exit"], verdict["train"]), (train.LANDED, head_b))
        self.assertEqual(self.master(), head_b)
        self.assertEqual(self.queue.step(b)[1], verdict)

    def test_the_first_red_member_of_a_stack_is_found_at_its_own_head(self):
        a, b, head_b = self.stack()
        (self.tmp / "red.log").write_text(RED_LOG)
        self.close_window()
        with mock.patch.dict(os.environ, {"FAKE_LOG": str(self.tmp / "red.log"), "FAKE_RED_FILES": "new-b.txt"}):
            landed, culprit = self.queue.step(a)[1], self.queue.step(b)[1]
        self.assertEqual((landed["exit"], culprit["exit"]), (train.LANDED, train.RED))
        self.assertIn("fails together with a1", culprit["message"])
        self.assertEqual(sh(self.main, "git", "ls-files").split(), [".gitignore", "a.txt", "b.txt", "new-a.txt"])

    def test_a_member_whose_patches_reached_master_meanwhile_is_already_on_master(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        b = self.join("b1", {"new-b.txt": "y"}, pid=2)
        self.write(self.main, "other.txt", "o")
        self.commit(self.main, "other")
        sh(self.main, "git", "cherry-pick", self.state()["entries"][a]["head"])
        self.close_window()
        first, second = self.queue.step(a)[1], self.queue.step(b)[1]
        self.assertEqual((first["exit"], first["message"]), (train.LANDED, "already on master, nothing to land"))
        self.assertEqual(second["exit"], train.LANDED)
        self.assertIn("1 branches: b1", second["message"])

    def test_consecutive_trains_share_one_worktree_and_keep_its_untracked_state(self):
        tree = self.main / "unsynced/wt/train"
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.close_window()
        self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.write(tree, "unsynced/pool-marker", "warm")
        b = self.join("b1", {"new-b.txt": "y"}, pid=2)
        self.close_window()
        self.assertEqual(self.queue.step(b)[1]["exit"], train.LANDED)
        self.assertEqual((tree / "unsynced/pool-marker").read_text(), "warm")
        self.assertEqual(sh(self.main, "git", "worktree", "list").count("wt/train"), 1)
        self.assertEqual(sh(tree, "git", "rev-parse", "HEAD"), self.master())

    def test_the_cut_removes_train_trees_and_branches_the_queue_does_not_know(self):
        stale = self.main / "unsynced/wt/train-7"
        sh(self.main, "git", "worktree", "add", "-q", "-b", "train-7", str(stale), "master")
        sh(self.main, "git", "branch", "train-9", "master")
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.close_window()
        self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertFalse(stale.exists())
        self.assertEqual(sh(self.main, "git", "branch", "--list", "train-*"), "")

    def test_a_handback_branch_survives_the_next_cut_until_a_day_has_passed(self):
        self.clock.now = 200_000
        for name, committed in (("train-11", 190_000), ("train-4", 100_000)):
            wt = self.tmp / f"wt-{name}"
            sh(self.main, "git", "worktree", "add", "-q", "--detach", str(wt), "master")
            self.write(wt, f"{name}.txt", "x")
            sh(wt, "git", "add", "-A")
            subprocess.run(["git", "commit", "-q", "-m", name], cwd=wt, check=True, env={**os.environ, "GIT_COMMITTER_DATE": f"@{committed} +0000"})
            sh(wt, "git", "branch", name)
            sh(self.main, "git", "worktree", "remove", "--force", str(wt))
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        self.close_window()
        self.assertEqual(self.queue.step(a)[1]["exit"], train.LANDED)
        self.assertEqual(sh(self.main, "git", "branch", "--list", "train-*"), "train-11")

    def test_run_verify_kills_the_set_group_when_the_leader_is_interrupted(self):
        pgids = []
        signal.signal(signal.SIGALRM, lambda *_: sys.exit(143))
        signal.setitimer(signal.ITIMER_REAL, 0.5)
        self.addCleanup(signal.setitimer, signal.ITIMER_REAL, 0)
        with self.assertRaises(SystemExit):
            train.run_verify(["sh", "-c", "sleep 30 & sleep 30"], self.tmp, os.environ, self.tmp / "out.log", pgids.append)
        self.assertEqual(subprocess.run(["pgrep", "-g", str(pgids[0])], capture_output=True).stdout, b"")

    def test_a_leader_stopped_mid_set_stops_the_set_group_it_left_running(self):
        a = self.join("a1", {"new-a.txt": "x"}, pid=1)
        spawned = []

        def stopped(command, cwd, env, out_path, on_start):
            proc = subprocess.Popen(["sh", "-c", "sleep 30"], start_new_session=True)
            threading.Thread(target=proc.wait, daemon=True).start()
            spawned.append(proc)
            on_start(proc.pid)
            raise SystemExit(143)

        self.queue.run = stopped
        self.close_window()
        with self.assertRaises(SystemExit):
            self.queue.step(a)
        self.assertEqual(subprocess.run(["pgrep", "-g", str(spawned[0].pid)], capture_output=True).stdout, b"")

    def verify_paths_message(self, *paths):
        (self.main / "tools" / "test").mkdir(parents=True, exist_ok=True)
        for name in ("verify", "verify_scope.py", "test_shard.py"):
            shutil.copy(Path(__file__).parent.parent / "test" / name, self.main / "tools" / "test" / name)
        done = subprocess.run(["timeout", "60", "bash", str(self.main / "tools/test/verify"), *paths], cwd=self.main, capture_output=True, text=True)
        return done.stderr

    def test_a_submitted_argument_of_several_paths_is_split_not_refused_as_one_missing_path(self):
        self.assertNotIn("neither in the tree nor in HEAD", self.verify_paths_message("a.txt b.txt"))

    def test_a_path_the_branch_deleted_is_a_known_path_a_typo_is_not(self):
        sh(self.main, "git", "rm", "-q", "b.txt")
        self.commit(self.main, "drop b")
        self.assertNotIn("neither in the tree nor in HEAD", self.verify_paths_message("b.txt"))
        self.assertIn("c.txt is neither in the tree nor in HEAD", self.verify_paths_message("c.txt"))

    def test_a_leader_on_a_branch_based_before_a_train_fix_runs_masters_train(self):
        (self.main / "tools" / "test").mkdir(parents=True, exist_ok=True)
        shutil.copy(Path(__file__).parent.parent / "test" / "verify", self.main / "tools" / "test" / "verify")
        self.write(self.main, "tools/merge/train.py", "import sys\nprint('old train', *sys.argv[1:])\n")
        self.commit(self.main, "old train")
        wt, _ = self.branch("before-fix", {"c.txt": "c\n"})
        self.write(self.main, "tools/merge/train.py", "import sys\nprint('fixed train', *sys.argv[1:])\n")
        self.commit(self.main, "fixed train")
        env = {**os.environ, "FRESENCE_TRAIN_DIR": str(self.tmp / "queue")}
        out = subprocess.run(["bash", str(wt / "tools/test/verify"), "--train"], env=env, capture_output=True, text=True, check=True).stdout
        self.assertEqual(out.strip(), f"fixed train enqueue --root {wt}")


LOOP_VERIFY = """#!/bin/sh
echo "$PWD $(git rev-parse HEAD) $* loop=$FRESENCE_GRADLE_LOOP urgent=${FRESENCE_GRADLE_URGENT:-} stamps=$FRESENCE_VERIFY_STAMPS fail_fast=${FRESENCE_VERIFY_FAIL_FAST:-}" >> "$FAKE_CALLS"
mkdir -p "$FRESENCE_VERIFY_STAMPS"
log="$FRESENCE_VERIFY_STAMPS/shell.log"
: > "$log"
printf '{"time": "%s", "tree": "%s", "checks": [":core:test", "go"], "status": %s, "reusable": true}' \
  "$(date -u +%Y-%m-%dT%H:%M:%S+00:00)" "$(git rev-parse 'HEAD^{tree}')" "${FAKE_STATUS:-0}" > "${log%.log}.json"
echo "tools/test/verify: passed in 1s, log $log"
exit "${FAKE_STATUS:-0}"
"""
FULL_CHECKS = [":core:test", ":screens:jvmTest", "go"]


def red_log(*classes):
    failing = "".join(f"app.fresence.ui.{name}[jvm] > opens[jvm] FAILED\n    java.lang.AssertionError: boom\n\n" for name in classes)
    return f"> Task :screens:jvmTest\n{failing}> Task :screens:jvmTest FAILED\nBUILD FAILED in 9s\n"


class LoopCase(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, True)
        gitconfig = self.tmp / "gitconfig"
        gitconfig.write_text("[user]\n\tname = loop test\n\temail = loop-test@example.invalid\n")
        env = mock.patch.dict(os.environ, {"GIT_CONFIG_GLOBAL": str(gitconfig), "GIT_CONFIG_NOSYSTEM": "1", "FAKE_CALLS": str(self.tmp / "calls"),
                                           "FRESENCE_GRADLE_URGENT": "1", "FAKE_STATUS": "0", train.AUTOACT_ENV: "0"})
        env.start()
        self.addCleanup(env.stop)
        self.gh_calls, self.gh_open_titles, self.gh_failure = [], [], None
        gh = mock.patch.object(train, "gh", self.fake_gh)
        gh.start()
        self.addCleanup(gh.stop)
        self.main = self.tmp / "main"
        self.main.mkdir()
        sh(self.main, "git", "init", "-q", "-b", "master")
        sh(self.main, "git", "remote", "add", "origin", "git@github.com:acme/sources.git")
        (self.main / ".gitignore").write_text("unsynced/\n")
        self.land("init")
        self.runs, self.stamp_seq = [], 0

    def fake_gh(self, *args):
        self.gh_calls.append(args)
        if self.gh_failure and args[1] == self.gh_failure[0]:
            return subprocess.CompletedProcess(args, 1, "", self.gh_failure[1])
        if args[:2] == ("issue", "list"):
            return subprocess.CompletedProcess(args, 0, json.dumps([{"title": title} for title in self.gh_open_titles]), "")
        return subprocess.CompletedProcess(args, 0, "https://github.com/acme/sources/issues/1\n", "")

    def created_issues(self):
        return [call for call in self.gh_calls if call[:2] == ("issue", "create")]

    def enable_signing(self):
        agent_socket = self.tmp / "agent.sock"
        agent = subprocess.Popen(["ssh-agent", "-D", "-a", str(agent_socket)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.addCleanup(agent.wait)
        self.addCleanup(agent.terminate)
        for _ in range(100):
            if agent_socket.exists():
                break
            time.sleep(0.01)
        self.key = self.tmp / "key"
        subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(self.key)], check=True)
        with (self.tmp / "gitconfig").open("a") as config:
            config.write(f"\tsigningkey = {self.key}.pub\n[gpg]\n\tformat = ssh\n")
        env = mock.patch.dict(os.environ, {"SSH_AUTH_SOCK": str(agent_socket)})
        env.start()
        self.addCleanup(env.stop)

    def load_key(self):
        subprocess.run(["ssh-add", str(self.key)], check=True, capture_output=True)

    def land(self, name):
        (self.main / f"{name}.txt").write_text(name)
        sh(self.main, "git", "add", "-A")
        sh(self.main, "git", "commit", "-q", "-m", name)
        return self.head()

    def head(self):
        return sh(self.main, "git", "rev-parse", "master")

    def green(self):
        done = subprocess.run(["git", "-C", str(self.main), "rev-parse", "-q", "--verify", "refs/heads/green"], capture_output=True, text=True)
        return done.stdout.strip() or None

    def stamp(self, tree, status, checks=FULL_CHECKS, log=""):
        self.stamp_seq += 1
        stamps = self.main / "unsynced/check/stamps"
        stamps.mkdir(parents=True, exist_ok=True)
        path = stamps / f"20261209T{self.stamp_seq:06d}Z-1.json"
        path.write_text(json.dumps({"time": datetime.datetime.now(datetime.UTC).isoformat(timespec="seconds"), "tree": tree, "checks": checks,
                                    "status": status, "reusable": train.verify_stamps.reusable(log, [status])}))
        path.with_suffix(".log").write_text(log)
        return str(path.with_suffix(".log"))

    def fake(self, statuses=(), during=None, logs=()):
        statuses, logs = list(statuses), list(logs)

        def run(command, cwd, env, out_path, on_start, stop=None):
            on_start(os.getpid())
            self.runs.append({"head": sh(cwd, "git", "rev-parse", "HEAD"), "cwd": str(cwd), "env": env, "command": command})
            if during:
                during(len(self.runs))
            if stop and stop():
                self.runs[-1]["superseded"] = True
                return train.SUPERSEDED, None
            status = statuses.pop(0) if statuses else 0
            log = logs.pop(0) if logs else ""
            stamp_log = self.stamp(sh(cwd, "git", "rev-parse", "HEAD^{tree}"), status, log=log)
            runs = self.main / "unsynced/board/build-runs.tsv"
            runs.parent.mkdir(parents=True, exist_ok=True)
            with runs.open("a") as handle:
                handle.write("\t".join([str(int(time.time())), "verify", Path(stamp_log).stem, env.get("FRESENCE_VERIFY_PARENT", "-"), "0", "0", "0",
                                        "5", "local", "0", str(status), "main", " ".join(command[1:]), "-", "0"]) + "\n")
            return status, stamp_log
        return run

    def loop(self, **options):
        return train.MasterLoop(self.main, **{"command": ["unused"], "record": [], "snapshots": [], "queue": self.tmp / "queue", **options})

    def state(self):
        return json.loads((self.main / "unsynced/check/master/state.json").read_text())

class MasterLoopTest(LoopCase):
    def test_one_cycle_runs_the_full_set_in_its_own_tree_with_the_main_stamps_not_urgent_and_moves_green(self):
        verify = self.tmp / "fake-verify"
        verify.write_text(LOOP_VERIFY)
        verify.chmod(0o755)
        head = self.head()
        self.assertEqual(self.loop(command=[str(verify), "--full", "--all"]).run(), train.LANDED)
        calls = (self.tmp / "calls").read_text().splitlines()
        wt = self.main / "unsynced/wt/master"
        self.assertEqual(calls, [f"{wt} {head} --full --all loop=1 urgent= stamps={self.main / 'unsynced/check/stamps'} fail_fast=1"])
        self.assertEqual(self.green(), head)
        self.assertEqual(self.state()["checked"]["verdict"], "green")
        self.assertEqual(self.state()["full_checks"], [":core:test", "go"])
        self.assertIsNone(self.state()["running"])
        self.assertEqual(train.make_loop(self.main).command, ["tools/test/verify", "--full", "--all"])

    def test_a_second_loop_exits_at_once_while_a_cycle_runs(self):
        answers = []

        def during(_n):
            started = time.monotonic()
            done = subprocess.run([sys.executable, "-I", str(Path(train.__file__)), "master", "--root", str(self.main)], capture_output=True,
                                  text=True, timeout=20)
            answers.append((done.returncode, done.stderr, time.monotonic() - started))

        self.loop(run=self.fake(during=during), live=True).run()
        status, stderr, seconds = answers[0]
        self.assertEqual(status, 0)
        self.assertIn("another loop holds the lock", stderr)
        self.assertIn("a loop runs", stderr)
        self.assertLess(seconds, 5)
        self.assertEqual(len(self.runs), 1)

    def hold_lock(self, script=None):
        lock = self.main / "unsynced/check/master/lock"
        lock.parent.mkdir(parents=True, exist_ok=True)
        release = self.tmp / "release"
        script = script or self.tmp / "hold.py"
        script.parent.mkdir(parents=True, exist_ok=True)
        script.write_text("import fcntl, pathlib, sys, time\nlock = open(sys.argv[-2], 'a')\nfcntl.flock(lock, fcntl.LOCK_EX)\nprint('held', flush=True)\n"
                          "while not pathlib.Path(sys.argv[-1]).exists():\n    time.sleep(0.05)\n")
        args = ["master"] if script.name == "train.py" else []
        proc = subprocess.Popen([sys.executable, "-I", str(script), *args, str(lock), str(release)], stdout=subprocess.PIPE, text=True)
        self.addCleanup(proc.wait)
        self.addCleanup(lambda: proc.poll() is None and proc.kill())
        self.assertEqual(proc.stdout.readline().strip(), "held")
        return proc, release

    def test_a_stale_lock_holder_does_not_block_the_loop_for_more_than_15_minutes(self):
        holder, _release = self.hold_lock()
        now, slept = [1000.0], []

        def sleep(seconds):
            slept.append(seconds)
            now[0] += seconds

        status = self.loop(run=self.fake(), live=True, clock=lambda: now[0], sleep=sleep).run()
        self.assertEqual(status, train.LANDED)
        self.assertEqual(holder.wait(timeout=15), -signal.SIGTERM)
        self.assertGreaterEqual(sum(slept), train.HOLD_SECONDS)
        self.assertLessEqual(sum(slept), train.HOLD_SECONDS + train.POLL_SECONDS)
        self.assertEqual([r["head"] for r in self.runs], [self.head()])
        self.assertEqual(self.state()["checked"]["head"], self.head())

    def test_master_moves_made_while_a_lane_script_held_the_lock_get_their_cycle_once_it_frees(self):
        self.loop(run=self.fake()).run()
        holder, release = self.hold_lock()
        moved = self.land("lane")

        def sleep(_seconds):
            release.touch()
            holder.wait(timeout=10)

        self.assertEqual(self.loop(run=self.fake(), live=True, sleep=sleep).run(), train.LANDED)
        self.assertEqual(holder.returncode, 0)
        self.assertEqual([r["head"] for r in self.runs], [self.runs[0]["head"], moved])
        self.assertEqual(self.state()["checked"]["head"], moved)

    def test_a_loop_of_an_older_version_holding_the_lock_is_left_to_finish_its_heads(self):
        holder, _release = self.hold_lock(self.tmp / "tools-old" / "train.py")

        def sleep(_seconds):
            self.fail("waited for a master loop")

        self.assertIsNone(self.loop(run=self.fake(), live=True, sleep=sleep).run())
        self.assertIsNone(holder.poll())
        self.assertEqual(self.runs, [])

    def test_a_script_loop_never_waits_for_the_lock(self):
        holder, _release = self.hold_lock()
        self.assertIsNone(self.loop(run=self.fake(), sleep=lambda _s: self.fail("a script loop waited")).run())
        self.assertIsNone(holder.poll())

    def test_an_enqueue_during_a_cycle_is_answered_at_once(self):
        queue = train.Queue(self.tmp / "queue", self.main)
        answered = []

        def during(_n):
            started = time.monotonic()
            answered.append((queue.enqueue(self.main, "lane", self.head(), pid=os.getpid()), time.monotonic() - started))

        self.loop(run=self.fake(during=during)).run()
        self.assertEqual(answered[0][0], "1")
        self.assertLess(answered[0][1], 2)

    def test_four_landings_during_a_cycle_are_one_next_cycle(self):
        heads = []

        def during(n):
            if n == 1:
                heads.extend(self.land(f"lane-{i}") for i in range(4))

        self.loop(run=self.fake(during=during)).run()
        self.assertEqual([r["head"] for r in self.runs][1:], [heads[-1]])
        self.assertEqual(len(self.runs), 2)
        self.assertEqual(self.green(), heads[-1])
        self.assertEqual(self.state()["checked"]["head"], heads[-1])

    def test_a_head_already_checked_starts_nothing(self):
        self.loop(run=self.fake()).run()
        self.loop(run=self.fake()).run()
        self.assertEqual(len(self.runs), 1)

    def test_a_head_whose_check_inputs_a_landed_train_passed_takes_their_verdicts_without_a_build(self):
        self.loop(run=self.fake()).run()
        head = self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Room.kt", "feat(ui): room")
        keys = train.input_keys(self.main, head, FULL_CHECKS)
        train.record_verdicts(self.main, keys, {task: "pass" for task in FULL_CHECKS}, sh(self.main, "git", "rev-parse", "master^{tree}"), 0)
        self.loop(run=self.fake()).run()
        self.assertEqual(len(self.runs), 1)
        self.assertEqual(self.green(), head)
        self.assertEqual(self.state()["checked"]["source"], "keys")

    def test_a_one_file_change_runs_only_the_checks_its_module_reaches(self):
        self.loop(run=self.fake()).run()
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Room.kt", "feat(ui): room")
        self.loop(run=self.fake()).run()
        self.assertEqual(self.runs[1]["command"], ["unused", "--", "-PnightlyTests=skip", ":screens:jvmTest"])

    def test_a_build_file_change_runs_the_full_set(self):
        self.loop(run=self.fake()).run()
        self.land_file("client/build.gradle.kts", "build: bump")
        self.loop(run=self.fake()).run()
        self.assertEqual(self.runs[1]["command"], ["unused"])

    def test_three_heads_landing_within_5_minutes_are_one_cycle_at_the_newest(self):
        self.loop(run=self.fake()).run()
        heads, now = [self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/A.kt", "feat(ui): a")], [0]

        def land_two(n):
            for name in ("B", "C") if n == 2 else ():
                now[0] += 60
                heads.append(self.land_file(f"client/ui/screens/src/commonMain/kotlin/app/fresence/ui/{name}.kt", f"feat(ui): {name}"))
        self.assertEqual(self.loop(run=self.fake(during=land_two), clock=lambda: now[0]).run(), train.LANDED)
        self.assertEqual([(r["head"], r.get("superseded", False)) for r in self.runs[1:]], [(heads[0], True), (heads[2], False)])
        self.assertEqual(self.state()["checked"]["head"], heads[2])
        self.assertEqual(self.green(), heads[2])

    def red_by_one_commit(self, subject="feat(ui): room", path="client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Room.kt"):
        self.loop(run=self.fake()).run()
        culprit = self.land_file(path, subject)
        self.red_past_deadline()
        return culprit

    def red_past_deadline(self):
        self.loop(run=self.fake([1, 1], logs=[red_log("RoomTest")]), clock=lambda: time.time() - train.OWNER_SECONDS - 60).run()

    def act(self, queue_state=None, dry_run=True):
        queue = self.tmp / "queue"
        queue.mkdir(exist_ok=True)
        if queue_state:
            (queue / "state.json").write_text(json.dumps(queue_state))
        err = io.StringIO()
        with mock.patch.dict(os.environ, {"FRESENCE_TRAIN_DIR": str(queue), train.AUTOACT_ENV: "1"}), contextlib.redirect_stderr(err):
            self.assertEqual(train.main(["master", "--root", str(self.main), "--act-red-deadline", *(["--dry-run"] if dry_run else [])]), 0)
        return err.getvalue()

    def test_the_bisect_of_a_red_entry_runs_once_and_stays_in_the_record(self):
        self.loop(run=self.fake()).run()
        shas = [self.land_file(f"client/ui/screens/src/commonMain/kotlin/app/fresence/ui/{n}.kt", f"feat(ui): {n}") for n in "ABCD"]
        self.loop(run=self.fake([1, 1, 0, 1], logs=[red_log("RoomTest"), red_log("RoomTest"), "", red_log("RoomTest")])).run()
        bisect = self.red()["entries"][0]["bisect"]
        self.assertEqual((bisect["culprit"], [r["sha"] for r in bisect["runs"]]), (shas[2], [shas[3], *shas[1:3]]))
        self.assertEqual(len(self.runs), 5)
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/E.kt", "feat(ui): e")
        self.loop(run=self.fake([1], logs=[red_log("RoomTest")])).run()
        self.assertEqual(len(self.runs), 6)
        self.assertEqual(self.red()["entries"][0]["bisect"], bisect)

    def land_ui_commits(self):
        self.loop(run=self.fake()).run()
        return [self.land_file(f"client/ui/screens/src/commonMain/kotlin/app/fresence/ui/{n}.kt", f"feat(ui): {n}") for n in "ABC"]

    def test_a_bisect_whose_every_prefix_and_the_head_pass_names_no_commit_and_holds_no_entry(self):
        shas = self.land_ui_commits()
        self.assertEqual(self.loop(run=self.fake([train.MASTER_RED, 0, 0, 0, 0], logs=[red_log("RoomTest")])).run(), train.LANDED)
        self.assertEqual([r["head"] for r in self.runs[1:5]], [shas[2], shas[0], shas[1], shas[2]])
        self.assertEqual(len(self.runs), 6)
        self.assertFalse((self.main / "unsynced/check/master/red.json").exists())
        self.assertEqual([row for row in self.flake_rows_listed() if row[0] == shas[2]], [[shas[2], ":screens:jvmTest", "RoomTest"]])
        self.assertEqual(self.green(), shas[2])

    def test_a_bisect_whose_every_prefix_passes_but_the_head_fails_again_names_the_head(self):
        shas = self.land_ui_commits()
        self.loop(run=self.fake([train.MASTER_RED, 0, 0, 1], logs=[red_log("RoomTest"), "", "", red_log("RoomTest")])).run()
        bisect = self.red()["entries"][0]["bisect"]
        self.assertEqual((bisect["culprit"], bisect.get("flake")), (shas[2], None))
        self.assertEqual([r["sha"] for r in bisect["runs"]], [shas[0], shas[1], shas[2]])

    def test_a_class_red_at_last_pass_too_does_not_get_the_first_commit_of_the_range_reverted(self):
        shas = self.land_ui_commits()
        self.loop(run=self.fake([1, 1, train.MASTER_RED, train.MASTER_RED], logs=[red_log("RoomTest")]),
                  clock=lambda: time.time() - train.OWNER_SECONDS - 60).run()
        last_pass = sh(self.main, "git", "rev-parse", f"{shas[0]}^")
        bisect = self.red()["entries"][0]["bisect"]
        self.assertEqual((bisect["culprit"], [r["sha"] for r in bisect["runs"]]), (None, [shas[-1], shas[0], last_pass]))
        self.assertIn(f"red at {last_pass[:9]} too", bisect["why"])
        self.assertIn("action=quarantine", self.act())

    def test_a_named_commit_that_cannot_reach_the_red_class_is_not_reverted(self):
        self.loop(run=self.fake()).run()
        culprit = self.land_file("server/stream.go", "fix(server): stream")
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Room.kt", "feat(ui): room")
        self.loop(run=self.fake([1, 1, 1], logs=[red_log("RoomTest")]), clock=lambda: time.time() - train.OWNER_SECONDS - 60).run()
        entry = self.red()["entries"][0]
        self.assertEqual((entry["bisect"]["culprit"], {c["sha"]: c["touches"] for c in entry["commits"]}[culprit]), (culprit, False))
        out = self.act()
        self.assertIn("action=quarantine", out)
        self.assertNotIn("action=revert", out)
        self.assertIn(f"it names {culprit[:12]}, which does not touch", out)

    def test_a_file_no_impact_map_can_judge_is_not_recorded_as_untouched(self):
        def verdict(task, path):
            return self.loop().touches(train.build_digest.Failure("test", task, "RoomTest > opens"), {})(path)

        self.assertIsNone(verdict(":screens:jvmTest", "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Room.kt"))
        self.assertIsNone(verdict(":core:test", "server/stream.go"))
        self.assertIsNone(verdict(":architecture:test", "server/stream.go"))
        self.assertIs(verdict(":screens:jvmTest", "server/stream.go"), False)

    def test_the_owner_clock_acts_by_default_and_the_off_switch_only_plans(self):
        self.loop(run=self.fake()).run()
        seen = []

        def spy(_loop, dry_run, act_flakes=False):
            seen.append(dry_run)
            return []

        env = {k: v for k, v in os.environ.items() if k != train.AUTOACT_ENV}
        with mock.patch.dict(os.environ, env, clear=True), mock.patch.object(train.MasterLoop, "act_red_deadline", spy):
            self.assertTrue(train.autoact_enabled())
            self.land("second")
            self.loop(run=self.fake()).run()
            for value in ("0", "", "off", "false"):
                with mock.patch.dict(os.environ, {train.AUTOACT_ENV: value}):
                    self.assertFalse(train.autoact_enabled(), value)
            os.environ[train.AUTOACT_ENV] = "0"
            self.land("third")
            self.loop(run=self.fake()).run()
        self.assertEqual(seen, [False, True])

    def test_past_the_owner_deadline_the_one_named_lane_commit_would_be_reverted(self):
        culprit = self.red_by_one_commit()
        head = self.head()
        out = self.act()
        self.assertIn(f"event=queue_red_deadline_planned action=revert check=':screens:jvmTest app.fresence.ui.RoomTest.opens' culprit={culprit} dry_run=1", out)
        self.assertEqual(self.head(), head)
        self.assertNotIn("acted", self.red()["entries"][0])

    def test_past_the_owner_deadline_a_flaky_class_would_be_quarantined_with_an_issue_command(self):
        self.loop(run=self.fake()).run()
        (self.main / "client").mkdir()
        (self.main / "client/flaky-quarantine.txt").write_text("RoomTest > opens # fails on a retry now and then\n")
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Room.kt", "feat(ui): room")
        self.red_past_deadline()
        out = self.act()
        self.assertIn("event=queue_red_deadline_planned action=quarantine check=':screens:jvmTest app.fresence.ui.RoomTest.opens' class=RoomTest "
                      "nightly=client/ui/screens/nightly-tests.txt dry_run=1 issue='gh issue create --repo git@github.com:acme/sources.git", out)

    def test_the_queue_files_issues_where_gh_is_told_to_and_not_in_a_public_origin(self):
        sh(self.main, "git", "remote", "add", "private", "git@github.com:acme/tracker.git")
        self.assertEqual("git@github.com:acme/sources.git", train.sources_repo(self.main))
        sh(self.main, "git", "config", "remote.private.gh-resolved", "base")
        self.assertEqual("git@github.com:acme/tracker.git", train.sources_repo(self.main))

    def flake_rows(self, name, count, age=0, task=":screens:jvmTest"):
        path = self.main / train.FLAKE_CANDIDATES
        path.parent.mkdir(parents=True, exist_ok=True)
        with path.open("a") as out:
            for _ in range(count):
                out.write(f"{int(time.time() - age)}\t{self.head()}\t{task}\t{name}\n")

    def test_a_class_with_one_flake_candidate_row_would_be_quarantined_with_an_issue_naming_the_evidence_and_the_way_back(self):
        head = self.head()
        train.add_flake_candidates(self.main, {":screens:jvmTest": ["RoomTest"]}, head, time.time(), "the rerun at head passed")
        out = self.act()
        self.assertIn("event=queue_red_deadline_planned action=quarantine check=':screens:jvmTest RoomTest' class=RoomTest "
                      "nightly=client/ui/screens/nightly-tests.txt dry_run=1 issue='gh issue create --repo git@github.com:acme/sources.git", out)
        self.assertIn(f"RoomTest failed with no input moved at {head[:9]}", out)
        self.assertIn(f"{head[:12]} at ", out)
        self.assertIn("the rerun at head passed", out)
        self.assertIn("The way back: the commit that fixes the class removes its line from client/ui/screens/nightly-tests.txt", out)

    def test_flake_candidate_rows_older_than_7_days_do_not_count(self):
        self.flake_rows("RoomTest", 5, age=8 * 24 * 3600)
        self.assertNotIn("RoomTest", self.act())

    def test_a_flake_candidate_already_in_the_nightly_list_is_not_planned_again(self):
        self.flake_rows("RoomTest", 1)
        self.land_file("client/ui/screens/nightly-tests.txt", "RoomTest\n")
        self.assertNotIn("RoomTest", self.act())

    def test_a_flake_candidate_is_quarantined_into_the_nightly_list_when_acting(self):
        self.enable_signing()
        self.load_key()
        self.land_file("client/ui/screens/nightly-tests.txt", "# header\n")
        self.flake_rows("RoomTest", 1)
        self.act(dry_run=False)
        text = sh(self.main, "git", "show", "master:client/ui/screens/nightly-tests.txt")
        self.assertIn("# failed with no input moved at", text)
        self.assertEqual(text.splitlines()[-1], "RoomTest")
        self.assertEqual(self.state()["quarantined"]["RoomTest"]["commit"], self.head())

    def test_a_class_failing_at_a_head_with_no_input_moved_goes_to_nightly_at_once_with_one_issue(self):
        self.enable_signing()
        self.load_key()
        self.loop(run=self.fake()).run()
        flaked = self.land("lane")
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            self.loop(run=self.fake([1, 0], logs=[red_log("RoomTest")])).run()
            self.land("next")
            self.loop(run=self.fake()).run()
        text = sh(self.main, "git", "show", "master:client/ui/screens/nightly-tests.txt")
        self.assertEqual(text.splitlines()[-1], "RoomTest")
        self.assertIn(flaked[:12], text)
        self.assertEqual(len(self.created_issues()), 1)
        self.assertIn("RoomTest failed with no input moved", self.created_issues()[0][5])
        self.assertIn("RoomTest", self.state()["quarantined"])
        self.assertFalse((self.main / "unsynced/check/master/red.json").exists())

    def quarantine_room_test(self):
        self.enable_signing()
        self.load_key()
        self.land_file("client/ui/screens/nightly-tests.txt", "# header\n")
        self.flake_rows("RoomTest", 1)
        return self.act(dry_run=False)

    def test_quarantine_creates_exactly_one_issue_per_class(self):
        out = self.quarantine_room_test()
        self.assertEqual(len(self.created_issues()), 1)
        self.assertIn("event=train_issue_created class=RoomTest", out)
        self.assertNotIn("train_issue_create_failed", out)
        self.act(dry_run=False)
        self.assertEqual(len(self.created_issues()), 1)

    def test_quarantine_creates_no_second_issue_when_an_open_one_names_the_class(self):
        self.gh_open_titles = ["RoomTest failed with no input moved at abcdef123, quarantined into client/ui/screens/nightly-tests.txt"]
        out = self.quarantine_room_test()
        self.assertEqual(self.created_issues(), [])
        self.assertIn("event=train_issue_exists class=RoomTest", out)
        self.assertIn("RoomTest", self.state()["quarantined"])

    def assert_gh_failure_is_logged_and_the_quarantine_lands(self, step):
        self.gh_failure = (step, "gh: not logged in")
        out = self.quarantine_room_test()
        self.assertIn("level=error event=train_issue_create_failed class=RoomTest", out)
        self.assertIn("why='gh: not logged in'", out)
        self.assertEqual(sh(self.main, "git", "show", "master:client/ui/screens/nightly-tests.txt").splitlines()[-1], "RoomTest")
        self.assertEqual(self.state()["quarantined"]["RoomTest"]["commit"], self.head())

    def test_a_failing_issue_create_is_logged_and_the_quarantine_still_lands(self):
        self.assert_gh_failure_is_logged_and_the_quarantine_lands("create")
        self.assertEqual(len(self.created_issues()), 1)

    def test_a_failing_issue_list_is_logged_creates_nothing_and_the_quarantine_still_lands(self):
        self.assert_gh_failure_is_logged_and_the_quarantine_lands("list")
        self.assertEqual(self.created_issues(), [])

    def test_a_missing_gh_binary_is_a_logged_failure_not_a_crash(self):
        with mock.patch.object(train.subprocess, "run", side_effect=FileNotFoundError("gh")):
            done = REAL_GH("issue", "list")
        self.assertEqual((done.returncode, done.stderr), (1, "gh"))

    def test_a_failure_after_an_input_moved_stays_a_red_entry_for_its_commit_and_is_not_quarantined(self):
        self.enable_signing()
        self.load_key()
        self.loop(run=self.fake()).run()
        culprit = self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Room.kt", "feat(ui): room")
        self.loop(run=self.fake([1, 1], logs=[red_log("RoomTest"), red_log("RoomTest")])).run()
        self.assertEqual(self.head(), culprit)
        self.assertEqual(self.flake_rows_listed(), [])
        self.assertEqual(self.red()["entries"][0]["bisect"]["culprit"], culprit)
        self.assertNotIn("action=quarantine", self.act())

    def test_a_class_taken_out_of_nightly_by_its_fix_is_not_quarantined_again_by_rows_from_before_the_fix(self):
        self.land_file("client/ui/screens/nightly-tests.txt", "# header\nRoomTest\n")
        self.flake_rows("RoomTest", 1)
        self.land_file("client/ui/screens/nightly-tests.txt", "# header\n")
        self.assertNotIn("RoomTest", self.act())
        self.flake_rows("RoomTest", 1)
        self.assertIn("action=quarantine check=':screens:jvmTest RoomTest'", self.act())

    def test_a_flake_row_from_before_a_fix_of_the_module_tests_does_not_quarantine_but_one_before_a_product_change_does(self):
        self.flake_rows("RoomTest", 1)
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Room.kt", "feat(ui): room")
        self.assertIn("action=quarantine check=':screens:jvmTest RoomTest'", self.act())
        self.land_file("client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/RoomTest.kt", "test(ui): room waits for its model")
        self.assertNotIn("RoomTest", self.act())

    def test_a_red_class_the_queue_found_flaky_3_times_is_quarantined_not_reverted(self):
        culprit = self.red_by_one_commit()
        self.flake_rows("RoomTest", 3)
        out = self.act()
        self.assertIn("action=quarantine check=':screens:jvmTest app.fresence.ui.RoomTest.opens'", out)
        self.assertNotIn(culprit, out)

    def test_a_chaos_failure_with_another_message_is_held_by_the_record_entry_of_its_test_method(self):
        digest = train.build_digest
        failure = digest.Failure("test", ":screens:jvmTest", "PageStackChaosTest > seed", "expected 3 but was 4")
        entry = {"check": digest.check_name(failure), "line": failure.line()}
        again = digest.Failure("test", ":screens:jvmTest", "PageStackChaosTest > seed", "seed 91 expected 5 but was 6")
        other = digest.Failure("test", ":screens:jvmTest", "PageStackChaosTest > drag", "expected 3 but was 4")
        self.assertTrue(digest.held_by(again, entry))
        self.assertFalse(digest.held_by(other, entry))

    def test_a_plain_test_with_another_message_is_still_a_new_failure(self):
        digest = train.build_digest
        failure = digest.Failure("test", ":screens:jvmTest", "RoomTest > opens", "expected 3 but was 4")
        entry = {"check": digest.check_name(failure), "line": failure.line()}
        again = digest.Failure("test", ":screens:jvmTest", "RoomTest > opens", "expected 5 but was 6")
        self.assertFalse(digest.held_by(again, entry))

    def test_past_the_owner_deadline_a_red_without_a_named_commit_would_be_quarantined(self):
        self.loop(run=self.fake()).run()
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/A.kt", "feat(ui): a")
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/B.kt", "feat(ui): b")
        self.loop(run=self.fake([1, 3], logs=[red_log("RoomTest")]), clock=lambda: time.time() - train.OWNER_SECONDS - 60).run()
        self.assertIsNone(self.red()["entries"][0]["bisect"]["culprit"])
        self.assertIn("action=quarantine", self.act())

    def test_before_the_owner_deadline_nothing_is_planned(self):
        self.loop(run=self.fake()).run()
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/A.kt", "feat(ui): a")
        self.loop(run=self.fake([1, 1], logs=[red_log("RoomTest"), red_log("RoomTest")])).run()
        self.assertIn("no red entry is past its owner deadline", self.act())

    def act_after_master_moved(self, statuses, during=None):
        culprit = self.red_by_one_commit()
        self.head_after = self.declare("RoomTest")
        self.enable_signing()
        self.load_key()
        self.runs.clear()
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            self.loop(run=self.fake(statuses, during, [red_log("RoomTest")])).act_red_deadline(dry_run=False)
        return culprit, err.getvalue()

    def test_an_overdue_red_is_not_refused_forever_while_master_keeps_moving(self):
        culprit, out = self.act_after_master_moved([1])
        self.assertEqual([run["head"] for run in self.runs], [self.head_after])
        self.assertIn(f"event=queue_red_deadline_revert_landed check=':screens:jvmTest app.fresence.ui.RoomTest.opens' commit={self.head()}", out)
        self.assertIn(f"Reverts: {culprit}", sh(self.main, "git", "log", "-1", "--format=%b", "master"))
        self.assertEqual(self.red()["entries"][0]["confirmed"], self.head_after)

    def test_an_overdue_red_that_passes_at_the_head_master_moved_to_is_closed_not_acted_on(self):
        _, out = self.act_after_master_moved([0])
        self.assertNotIn("queue_red_deadline", out)
        self.assertFalse((self.main / "unsynced/check/master/red.json").exists())

    def test_the_owner_clock_refuses_when_the_rerun_at_head_gave_no_verdict(self):
        _, out = self.act_after_master_moved([75])
        self.assertIn("event=queue_red_deadline_refused check=':screens:jvmTest app.fresence.ui.RoomTest.opens' why=master moved", out)

    def test_the_owner_clock_refuses_when_master_moved_during_the_rerun_at_head(self):
        _, out = self.act_after_master_moved([1], during=lambda _: self.land("lane-meanwhile"))
        self.assertIn("event=queue_red_deadline_refused check=':screens:jvmTest app.fresence.ui.RoomTest.opens' why=master moved", out)

    def test_the_owner_clock_refuses_during_a_train_window_in_progress(self):
        self.red_by_one_commit()
        self.assertIn("why=a train window is in progress", self.act({"windows": {"3": {"state": "running"}}}))

    def test_the_owner_clock_never_reverts_a_commit_of_the_queue_itself(self):
        culprit = self.red_by_one_commit("test: quarantine FeedTest into the nightly set")
        self.assertIn(f"why=the culprit {culprit[:12]} is not a lane commit with a single parent", self.act())

    def signed_act(self):
        self.enable_signing()
        self.load_key()
        return self.act(dry_run=False)

    def commit_files(self, sha):
        return sh(self.main, "git", "diff-tree", "--no-commit-id", "--name-only", "-r", "--root", sha).splitlines()

    def test_past_the_owner_deadline_the_queue_lands_a_signed_revert_of_the_named_commit(self):
        culprit = self.red_by_one_commit()
        room = "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Room.kt"
        out = self.signed_act()
        reverted = self.head()
        self.assertNotEqual(reverted, culprit)
        self.assertEqual(sh(self.main, "git", "rev-parse", f"{reverted}^"), culprit)
        self.assertEqual(sh(self.main, "git", "log", "-1", "--format=%s", reverted), "revert: feat(ui): room")
        body = sh(self.main, "git", "log", "-1", "--format=%b", reverted)
        self.assertIn(f"Reverts: {culprit}", body)
        self.assertIn(":screens:jvmTest app.fresence.ui.RoomTest.opens is red on master since", body)
        self.assertIn("gpgsig -----BEGIN SSH SIGNATURE-----", sh(self.main, "git", "cat-file", "-p", reverted))
        self.assertEqual(self.commit_files(reverted), [room])
        self.assertFalse((self.main / room).exists())
        self.assertIn(f"event=queue_red_deadline_revert_landed check=':screens:jvmTest app.fresence.ui.RoomTest.opens' commit={reverted}", out)
        acted = self.red()["entries"][0]["acted"]
        self.assertEqual((acted["action"], acted["culprit"], acted["commit"], acted["error"]), ("revert", culprit, reverted, None))

    def test_an_entry_acted_on_is_not_acted_on_again(self):
        self.red_by_one_commit()
        self.signed_act()
        landed = self.head()
        self.act(dry_run=False)
        self.assertEqual(self.head(), landed)

    def red_room_conflicting_revert(self, log=None):
        self.loop(run=self.fake()).run()
        room = "client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Room.kt"
        culprit = self.land_file(room, "feat(ui): room")
        self.land_file(room, "feat(ui): room again")
        self.loop(run=self.fake([1, 1, 1], logs=[log or red_log("RoomTest")] * 3), clock=lambda: time.time() - train.OWNER_SECONDS - 60).run()
        self.assertEqual(self.red()["entries"][0]["bisect"]["culprit"], culprit)
        return culprit

    def test_a_revert_that_does_not_apply_quarantines_the_class_and_keeps_the_revert_error(self):
        self.red_room_conflicting_revert()
        before = self.head()
        out = self.signed_act()
        quarantined = self.head()
        self.assertEqual(sh(self.main, "git", "rev-parse", f"{quarantined}^"), before)
        self.assertEqual(sh(self.main, "git", "log", "-1", "--format=%s", quarantined), "test: quarantine RoomTest into the nightly set")
        self.assertIn("level=error event=queue_red_deadline_revert_failed", out)
        self.assertIn(f"event=queue_red_deadline_quarantine_landed check=':screens:jvmTest app.fresence.ui.RoomTest.opens' commit={quarantined}", out)
        acted = self.red()["entries"][0]["acted"]
        self.assertEqual((acted["action"], acted["commit"], acted["error"]), ("quarantine", quarantined, None))
        self.assertIn("git revert", acted["revert_error"])
        self.assertEqual(len(self.created_issues()), 1)
        self.assertEqual(sh(self.main, "git", "status", "--porcelain"), "")

    def test_a_revert_that_does_not_apply_of_a_class_without_a_nightly_list_lands_nothing_and_records_the_error(self):
        self.red_room_conflicting_revert()
        record = train.read_json(self.main / "unsynced/check/master/red.json")
        record["entries"][0]["kind"] = "task"
        (self.main / "unsynced/check/master/red.json").write_text(json.dumps(record))
        head = self.head()
        out = self.signed_act()
        self.assertEqual(self.head(), head)
        self.assertIn("level=error event=queue_red_deadline_failed action=revert", out)
        acted = self.red()["entries"][0]["acted"]
        self.assertTrue(acted["error"])
        self.assertNotIn("revert_error", acted)
        self.assertEqual(sh(self.main, "git", "status", "--porcelain"), "")

    def red_log_of(self, name, *methods):
        failing = "".join(f"app.fresence.ui.{name}[jvm] > {method}[jvm] FAILED\n    java.lang.AssertionError: boom\n\n" for method in methods)
        return f"> Task :screens:jvmTest\n{failing}> Task :screens:jvmTest FAILED\nBUILD FAILED in 9s\n"

    def red_class_with_methods_and_no_culprit(self, *methods):
        self.loop(run=self.fake()).run()
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/A.kt", "feat(ui): a")
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/B.kt", "feat(ui): b")
        self.loop(run=self.fake([1, 3], logs=[self.red_log_of("RoomTest", *methods)]), clock=lambda: time.time() - train.OWNER_SECONDS - 60).run()
        self.assertEqual([e["bisect"]["culprit"] for e in self.red()["entries"]], [None] * len(methods))

    def test_two_failing_methods_of_one_class_land_one_quarantine_commit_and_both_entries_ride_on_it(self):
        self.red_class_with_methods_and_no_culprit("opens", "closes")
        before = self.head()
        out = self.signed_act()
        quarantined = self.head()
        self.assertEqual(sh(self.main, "git", "rev-parse", f"{quarantined}^"), before)
        self.assertEqual(sh(self.main, "git", "log", f"{before}..{quarantined}", "--format=%s").splitlines(), ["test: quarantine RoomTest into the nightly set"])
        entries = self.red()["entries"]
        self.assertEqual(len(entries), 2)
        for entry in entries:
            acted = entry["acted"]
            self.assertEqual((acted["action"], acted["commit"], acted["error"]), ("quarantine", quarantined, None))
        self.assertEqual(sum(1 for entry in entries if entry["acted"].get("shared")), 1)
        self.assertEqual(out.count("event=queue_red_deadline_quarantine_landed"), 1)
        self.assertIn(f"event=queue_red_deadline_quarantine_shared check=':screens:jvmTest app.fresence.ui.RoomTest.closes' commit={quarantined}", out)
        self.assertEqual(len(self.created_issues()), 1)

    def test_a_class_already_in_the_nightly_list_at_head_gets_no_new_commit(self):
        nightly = self.main / "client/ui/screens/nightly-tests.txt"
        self.loop(run=self.fake()).run()
        nightly.parent.mkdir(parents=True, exist_ok=True)
        nightly.write_text(train.NIGHTLY_HEADER + "RoomTest\n")
        sh(self.main, "git", "add", "-A")
        sh(self.main, "git", "commit", "-q", "-m", "test: list room")
        listed = self.head()
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/A.kt", "feat(ui): a")
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/B.kt", "feat(ui): b")
        head = self.head()
        self.loop(run=self.fake([1, 3], logs=[self.red_log_of("RoomTest", "opens")]), clock=lambda: time.time() - train.OWNER_SECONDS - 60).run()
        out = self.signed_act()
        self.assertEqual(self.head(), head)
        acted = self.red()["entries"][0]["acted"]
        self.assertEqual((acted["action"], acted["commit"], acted["error"], acted["shared"]), ("quarantine", listed, None, True))
        self.assertIn(f"event=queue_red_deadline_quarantine_shared check=':screens:jvmTest app.fresence.ui.RoomTest.opens' commit={listed}", out)
        self.assertNotIn("quarantine_landed", out)

    def test_past_the_owner_deadline_the_queue_lands_a_signed_commit_moving_the_red_class_to_the_nightly_list(self):
        self.loop(run=self.fake()).run()
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/A.kt", "feat(ui): a")
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/B.kt", "feat(ui): b")
        self.loop(run=self.fake([1, 3], logs=[red_log("RoomTest")]), clock=lambda: time.time() - train.OWNER_SECONDS - 60).run()
        before = self.head()
        out = self.signed_act()
        quarantined = self.head()
        nightly = "client/ui/screens/nightly-tests.txt"
        self.assertEqual(sh(self.main, "git", "rev-parse", f"{quarantined}^"), before)
        self.assertEqual(sh(self.main, "git", "log", "-1", "--format=%s", quarantined), "test: quarantine RoomTest into the nightly set")
        self.assertIn("gpgsig -----BEGIN SSH SIGNATURE-----", sh(self.main, "git", "cat-file", "-p", quarantined))
        self.assertEqual(self.commit_files(quarantined), [nightly])
        listed = [line for line in (self.main / nightly).read_text().splitlines() if not line.startswith("#")]
        self.assertEqual(listed, ["RoomTest"])
        self.assertIn(f"event=queue_red_deadline_quarantine_landed check=':screens:jvmTest app.fresence.ui.RoomTest.opens' commit={quarantined}", out)
        self.assertIn("event=train_issue_created class=RoomTest", out)
        self.assertEqual(len(self.created_issues()), 1)
        acted = self.red()["entries"][0]["acted"]
        self.assertEqual((acted["action"], acted["class"], acted["commit"], acted["error"]), ("quarantine", "RoomTest", quarantined, None))

    def test_a_second_quarantine_keeps_the_classes_already_in_the_nightly_list(self):
        self.loop(run=self.fake()).run()
        nightly = self.main / "client/ui/screens/nightly-tests.txt"
        nightly.parent.mkdir(parents=True, exist_ok=True)
        nightly.write_text(train.NIGHTLY_HEADER + "FeedTest\n")
        sh(self.main, "git", "add", "-A")
        sh(self.main, "git", "commit", "-q", "-m", "test: list feed")
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/A.kt", "feat(ui): a")
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/B.kt", "feat(ui): b")
        self.loop(run=self.fake([1, 3], logs=[red_log("RoomTest")]), clock=lambda: time.time() - train.OWNER_SECONDS - 60).run()
        self.signed_act()
        listed = [line for line in nightly.read_text().splitlines() if not line.startswith("#")]
        self.assertEqual(listed, ["FeedTest", "RoomTest"])

    def test_a_stamp_with_other_checks_is_no_full_set_verdict(self):
        self.loop(run=self.fake()).run()
        self.land("lane")
        self.stamp(sh(self.main, "git", "rev-parse", "master^{tree}"), 0, checks=[":core:test"])
        self.loop(run=self.fake()).run()
        self.assertEqual(len(self.runs), 2)

    def test_green_moves_only_on_a_passed_set(self):
        first = self.head()
        self.loop(run=self.fake()).run()
        for status in (1, 2, 3, 4, 7, 124):
            with self.subTest(status=status):
                head = self.land(f"after-{status}")
                self.assertEqual(self.loop(run=self.fake([status])).run(), train.RED if status == train.MASTER_RED else status)
                self.assertEqual(self.green(), first)
                self.assertEqual(self.state()["checked"]["head"], head)
        self.assertEqual(self.state()["checked"]["verdict"], "timed out")

    def test_a_cancelled_cycle_leaves_green_and_no_verdict(self):
        self.loop(run=self.fake()).run()
        first = self.head()
        for status in train.CANCELLED:
            with self.subTest(status=status):
                self.land(f"after-{status}")
                self.assertEqual(self.loop(run=self.fake([status])).run(), status)
                self.assertEqual(self.green(), first)
                self.assertEqual(self.state()["checked"]["head"], first)

    def test_a_slept_cycle_runs_again_and_then_moves_green(self):
        head = self.head()
        self.assertEqual(self.loop(run=self.fake([train.SLEPT, 0])).run(), train.LANDED)
        self.assertEqual([r["head"] for r in self.runs], [head, head])
        self.assertEqual(self.green(), head)

    def test_a_head_that_slept_twice_is_left_without_a_verdict(self):
        self.assertEqual(self.loop(run=self.fake([train.SLEPT, train.SLEPT, 0])).run(), train.SLEPT)
        self.assertEqual(len(self.runs), 2)
        self.assertIsNone(self.green())
        self.assertIsNone(self.state()["checked"])

    def test_a_cycle_the_kernel_killed_at_the_memory_cap_is_recorded_as_an_oom_kill_not_as_a_sleep(self):
        oom = "tools/build/gradle: the build passed its memory cap (MemoryMax=10G, swap 4 GB total) and the kernel stopped it (oom-kill)\n"
        lost = "Gradle build daemon disappeared unexpectedly (it may have been killed or may have crashed)\n"
        for name, status, log in (("own-scope", 143, oom), ("reused-daemon", train.RED, oom + lost)):
            with self.subTest(name):
                head = self.land(name)
                err = io.StringIO()
                with contextlib.redirect_stderr(err):
                    result = self.loop(run=self.fake([status, status], logs=[log, log])).run()
                self.assertEqual(result, train.OOM)
                rows = [line.split("\t") for line in (self.main / "unsynced/board/build-runs.tsv").read_text().splitlines()]
                self.assertEqual([row[10] for row in rows if row[1] == "master" and row[12].startswith(head)], ["137", "137"])
                self.assertIn(f"the kernel killed the build of {head[:9]} at its memory cap (oom-kill), no verdict", err.getvalue())
                self.assertIn("ended without a verdict (the kernel's oom-kill)", err.getvalue())
                self.assertNotIn("machine sleep", err.getvalue())
                self.assertNotEqual((self.state()["checked"] or {}).get("head"), head)

    def test_a_green_cycle_whose_log_names_a_retried_oom_kill_keeps_its_verdict(self):
        head = self.head()
        log = "tools/build/gradle: the build passed its memory cap (MemoryMax=10G, swap 4 GB total) and the kernel stopped it (oom-kill)\n"
        self.assertEqual(self.loop(run=self.fake([0], logs=[log])).run(), train.LANDED)
        self.assertEqual(self.green(), head)

    def test_green_ahead_of_the_checked_commit_stays(self):
        newer = []

        def during(n):
            if n == 1:
                newer.append(self.land("newer"))
                sh(self.main, "git", "update-ref", "refs/heads/green", newer[0])

        self.loop(run=self.fake([0, 1], during=during)).run()
        self.assertEqual(len(self.runs), 2)
        self.assertEqual(self.green(), newer[0])

    def recorded(self):
        path = self.tmp / "recorded"
        return path.read_text().splitlines() if path.exists() else []

    def recorder(self):
        return ["sh", "-c", f'echo "$PWD $(git rev-parse HEAD)" >> {self.tmp / "recorded"}']

    def test_old_maps_are_recorded_after_a_green_cycle_in_a_tree_of_their_own_holding_no_master_lock(self):
        impact = self.main / "unsynced/impact"
        impact.mkdir(parents=True)
        for name in ("ui-jvmTest-a.json", "desktopApp-roborazzi-a.json"):
            (impact / name).write_text("{}")
            old = time.time() - 14 * 3600
            os.utime(impact / name, (old, old))
        lock = self.main / "unsynced/check/master/lock"
        gate = self.tmp / "gate"
        record = ["sh", "-c", f'for i in $(seq 60); do [ -e {gate} ] && break; sleep 0.05; done; '
                              f'echo "$PWD $(git rev-parse HEAD) $(flock -n {lock} true && echo free || echo held)" >> {self.tmp / "recorded"}']
        self.loop(run=self.fake(), record=record, live=True).run()
        gate.touch()
        for _ in range(200):
            if self.recorded():
                break
            time.sleep(0.05)
        self.assertEqual(self.recorded(), [f"{self.main / 'unsynced/wt/record'} {self.head()} free"])
        self.assertTrue(train.recorder_file(self.main).exists())

    def test_fresh_maps_are_not_recorded(self):
        impact = self.main / "unsynced/impact"
        impact.mkdir(parents=True)
        for name in ("ui-jvmTest-a.json", "desktopApp-roborazzi-a.json"):
            (impact / name).write_text("{}")
            fresh = time.time() - 3 * 3600
            os.utime(impact / name, (fresh, fresh))
        self.loop(run=self.fake(), record=self.recorder()).run()
        self.assertEqual(self.recorded(), [])

    def test_a_red_cycle_records_no_maps(self):
        self.loop(run=self.fake([1]), record=self.recorder()).run()
        self.assertEqual(self.recorded(), [])

    def land_file(self, path, subject):
        (self.main / path).parent.mkdir(parents=True, exist_ok=True)
        (self.main / path).write_text(subject)
        sh(self.main, "git", "add", "-A")
        sh(self.main, "git", "commit", "-q", "-m", subject)
        return self.head()

    def red(self):
        return json.loads((self.main / "unsynced/check/master/red.json").read_text())

    def flaky_notes(self):
        stamps = sorted((self.main / "unsynced/check/stamps").glob("*.json"))
        return [note for path in stamps for note in json.loads(path.read_text()).get("flaky", [])]

    def test_a_red_that_passes_again_at_head_is_a_flake_that_holds_neither_the_record_nor_green(self):
        self.loop(run=self.fake()).run()
        head = self.land("lane")
        self.assertEqual(self.loop(run=self.fake([1, 0, 0], logs=[red_log("RoomTest")])).run(), train.LANDED)
        self.assertEqual(self.green(), head)
        self.assertFalse((self.main / "unsynced/check/master/red.json").exists())
        listed = [line.split("\t")[1:4] for line in (self.main / train.FLAKE_CANDIDATES).read_text().splitlines()]
        self.assertEqual(listed, [[head, ":screens:jvmTest", "RoomTest"]])

    def test_twelve_failing_methods_of_one_class_at_one_head_are_one_flake_candidate_row(self):
        self.loop(run=self.fake()).run()
        head = self.land("lane")
        methods = "".join(f"app.fresence.ui.RoomTest[jvm] > method{n}[jvm] FAILED\n    java.lang.AssertionError: boom\n\n" for n in range(12))
        log = f"> Task :screens:jvmTest\n{methods}> Task :screens:jvmTest FAILED\nBUILD FAILED in 9s\n"
        self.assertEqual(self.loop(run=self.fake([1, 0, 0], logs=[log])).run(), train.LANDED)
        listed = [line.split("\t")[1:4] for line in (self.main / train.FLAKE_CANDIDATES).read_text().splitlines()]
        self.assertEqual(listed, [[head, ":screens:jvmTest", "RoomTest"]])

    def test_a_red_that_fails_again_at_head_keeps_master_red_and_green_where_it_was(self):
        first = self.head()
        self.loop(run=self.fake()).run()
        self.land("lane")
        self.assertEqual(self.loop(run=self.fake([1, 1], logs=[red_log("RoomTest")])).run(), train.RED)
        self.assertEqual(len(self.runs), 4)
        self.assertEqual(self.green(), first)
        self.assertEqual(self.flaky_notes(), [])
        self.assertTrue((self.main / "unsynced/check/master/red.json").exists())

    def test_a_lost_gradle_daemon_is_no_red_master_and_the_cycle_runs_again(self):
        head = self.head()
        lost = "* What went wrong:\nGradle build daemon disappeared unexpectedly (it may have been killed or may have crashed)\nBUILD FAILED in 9s\n"
        self.assertEqual(self.loop(run=self.fake([1, 0], logs=[lost])).run(), train.LANDED)
        self.assertEqual([r["command"] for r in self.runs], [["unused"], ["unused"]])
        self.assertFalse((self.main / "unsynced/check/master/red.json").exists())
        self.assertEqual(self.green(), head)

    def test_a_failed_check_makes_master_red(self):
        first = self.head()
        self.loop(run=self.fake()).run()
        head = self.land("lane")
        self.assertEqual(self.loop(run=self.fake([1, 1], logs=[red_log("RoomTest")])).run(), train.RED)
        self.assertEqual(self.green(), first)
        entry, = self.red()["entries"]
        self.assertEqual((entry["check"], entry["kind"], entry["first_red"], entry["last_pass"]),
                         (":screens:jvmTest app.fresence.ui.RoomTest.opens", "test", head, first))
        self.assertEqual(entry["line"], "RoomTest > opens: java.lang.AssertionError: boom")
        self.assertEqual(len(entry["logs"]), 1)
        self.assertEqual(entry["checked"], head)
        self.assertEqual(self.flaky_notes(), [])

    def test_a_set_with_every_failure_already_in_the_record_is_red_without_a_rerun(self):
        self.assertEqual(self.loop(run=self.fake([train.MASTER_RED, 0], logs=[red_log("RoomTest")])).run(), train.RED)
        self.assertEqual(len(self.runs), 1)

    def test_five_commits_the_third_touches_a_file_the_test_loaded(self):
        green = self.head()
        self.loop(run=self.fake()).run()
        impact = self.main / "unsynced/impact"
        impact.mkdir(parents=True)
        (impact / f"ui-jvmTest-{green}.json").write_text(json.dumps({"commit": green, "classes": {
            "app.fresence.ui.RoomTest": {"seconds": 1, "files": ["client/ui/screens/src/commonMain/kotlin/Room.kt"]},
            "app.fresence.ui.FeedTest": {"seconds": 1, "files": ["client/ui/screens/src/commonMain/kotlin/Feed.kt"]}}}))
        commits = [self.land("one"), self.land("two"), self.land_file("client/ui/screens/src/commonMain/kotlin/Room.kt", "feat(ui): room"),
                   self.land_file("client/ui/screens/src/commonMain/kotlin/Feed.kt", "feat(ui): feed"), self.land("five")]
        self.loop(run=self.fake([1, 1, 1], logs=[red_log("RoomTest")] * 3)).run()
        entry, = self.red()["entries"]
        self.assertEqual([c["sha"] for c in entry["commits"]], [commits[2], commits[0], commits[1], commits[3], commits[4]])
        self.assertEqual([c["touches"] for c in entry["commits"]], [True, None, None, False, None])
        self.assertEqual(entry["commits"][0]["subject"], "feat(ui): room")
        self.assertEqual(self.red()["first_red"], commits[-1])

    def test_the_tests_own_file_touches_it(self):
        self.loop(run=self.fake()).run()
        own = self.land_file("client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/RoomTest.kt", "test(ui): room")
        self.land("other")
        self.loop(run=self.fake([1, 1, 1], logs=[red_log("RoomTest")] * 3)).run()
        self.assertEqual([c["sha"] for c in self.red()["entries"][0]["commits"] if c["touches"]], [own])

    def test_a_test_the_red_cycle_before_never_reached_gets_no_last_pass_from_that_cycle(self):
        self.loop(run=self.fake()).run()
        green = self.head()
        breaker = self.land("one")
        self.loop(run=self.fake([1, 1, 1], logs=[red_log("RoomTest")] * 3)).run()
        first = self.red()["entries"][0]
        red_head = self.head()
        later = [self.land("two"), self.land("three")]
        self.assertEqual(self.loop(run=self.fake([1, 1, 1], logs=[red_log("RoomTest", "FeedTest")] + [red_log("FeedTest", "RoomTest")] * 2)).run(),
                         train.RED)
        record = self.red()
        self.assertEqual({**record["entries"][0], "checked": None, "confirmed": None}, {**first, "checked": None, "confirmed": None})
        self.assertEqual((first["checked"], record["entries"][0]["checked"]), (red_head, later[-1]))
        second = record["entries"][1]
        self.assertEqual((second["check"], second["first_red"], second["last_pass"]), (":screens:jvmTest app.fresence.ui.FeedTest.opens", later[-1], green))
        self.assertEqual([c["sha"] for c in second["commits"]], [breaker, *later])
        self.assertEqual(second["bisect"]["culprit"], breaker)
        self.assertEqual(record["first_red"], red_head)

    def test_a_class_left_out_as_known_red_while_green_moved_is_searched_again_from_its_own_last_pass(self):
        self.loop(run=self.fake()).run()
        green = self.head()
        impact = self.main / "unsynced/impact"
        impact.mkdir(parents=True)
        (impact / f"ui-jvmTest-{green}.json").write_text(json.dumps({"commit": green, "classes": {
            "app.fresence.ui.RoomTest": {"seconds": 1, "files": ["client/ui/screens/src/commonMain/kotlin/Room.kt"]}}}))
        room = self.land_file("client/ui/screens/src/commonMain/kotlin/Room.kt", "feat(ui): room")
        opens = self.red_log_of("RoomTest", "opens").replace("app.fresence.ui.", "")
        self.loop(run=self.fake([1, 1], logs=[opens] * 2)).run()
        feed = self.land_file("client/ui/screens/src/commonMain/kotlin/Feed.kt", "feat(ui): feed")
        self.assertEqual(self.loop(run=self.fake()).run(), train.LANDED)
        self.assertEqual(self.green(), feed)
        again = self.land_file("client/ui/screens/src/commonMain/kotlin/Room.kt", "feat(ui): room again")
        both = self.red_log_of("RoomTest", "opens", "closes").replace("app.fresence.ui.", "")
        self.loop(run=self.fake([1, 1], logs=[both] * 2)).run()
        second = self.red()["entries"][1]
        self.assertEqual((second["check"], second["last_pass"]), (":screens:jvmTest RoomTest.closes", green))
        self.assertEqual(sorted(c["sha"] for c in second["commits"]), sorted([room, feed, again]))

    def test_the_fix_lands_closes_the_entries_into_the_history_and_moves_green(self):
        self.loop(run=self.fake()).run()
        self.land("one")
        self.loop(run=self.fake([1, 1, 1], logs=[red_log("RoomTest")] * 3)).run()
        record = self.red()
        fix = self.land("fix")
        self.assertEqual(self.loop(run=self.fake([0])).run(), train.LANDED)
        self.assertFalse((self.main / "unsynced/check/master/red.json").exists())
        closed, = [json.loads(line) for line in (self.main / "unsynced/check/master/reds.jsonl").read_text().splitlines()]
        self.assertEqual((closed["check"], closed["green"], closed["opened"]), (record["entries"][0]["check"], fix, record["opened"]))
        self.assertIn("closed", closed)
        self.assertEqual(self.green(), fix)

    def test_a_green_cycle_closes_the_entries_it_ran_keeps_the_class_it_left_out_held_and_moves_green(self):
        self.loop(run=self.fake()).run()
        self.land("one")
        self.loop(run=self.fake([1, 1, 0, 1], logs=[red_log("RoomTest", "FeedTest")])).run()
        record = self.red()
        for entry in record["entries"]:
            entry["check"] = entry["check"].replace("app.fresence.ui.", "")
        (self.main / "unsynced/check/master/red.json").write_text(json.dumps(record))
        fix = self.land("two")
        with mock.patch.object(train.verify_stamps, "skip_red_since_checked", return_value=["RoomTest"]):
            self.assertEqual(self.loop(run=self.fake([0])).run(), train.LANDED)
        record = self.red()
        self.assertEqual([e["check"] for e in record["entries"]], [":screens:jvmTest RoomTest.opens"])
        closed, = [json.loads(line) for line in (self.main / "unsynced/check/master/reds.jsonl").read_text().splitlines()]
        self.assertEqual((closed["check"], closed["green"]), (":screens:jvmTest FeedTest.opens", fix))
        self.assertEqual(self.green(), fix)

    def held(self, *names, checked=None):
        checked = checked or self.head()
        entries = [{"check": f":screens:jvmTest {name}.opens", "kind": "test", "line": f"{name} > opens: boom", "first_red": checked, "checked": checked,
                    "time": i, "owner_deadline": 7200, "last_pass": None, "commits": [], "logs": []} for i, name in enumerate(names)]
        (self.main / "unsynced/check/master").mkdir(parents=True, exist_ok=True)
        (self.main / "unsynced/check/master/red.json").write_text(json.dumps({"opened": 1, "first_red": checked, "entries": entries}))

    def declare(self, *names, methods=("opens",)):
        for name in names:
            path = self.main / f"client/ui/screens/src/jvmTest/kotlin/{name}.kt"
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f"class {name} {{\n" + "".join(f"    fun {method}() {{}}\n" for method in methods) + "}\n")
        sh(self.main, "git", "add", "-A")
        sh(self.main, "git", "commit", "-q", "-m", "test(ui): classes")
        return self.head()

    def closed(self):
        history = self.main / "unsynced/check/master/reds.jsonl"
        return [(e["check"], e["recheck"]) for e in map(json.loads, history.read_text().splitlines())] if history.exists() else []

    def later(self, hours=7):
        return lambda: time.time() + hours * 3600

    def test_a_held_red_class_unchecked_for_6_hours_is_rechecked_at_the_next_head_and_closed_on_a_pass(self):
        self.loop(run=self.fake()).run()
        self.held("RoomTest", checked=self.declare("RoomTest"))
        head = self.land("next")
        self.assertEqual(self.loop(run=self.fake([0, 0]), clock=self.later()).run(), train.LANDED)
        self.assertEqual(self.runs[1]["command"], ["tools/test/verify", "--", ":screens:jvmTest", "--tests", "*.RoomTest*"])
        self.assertFalse((self.main / "unsynced/check/master/red.json").exists())
        self.assertEqual(self.closed(), [(":screens:jvmTest RoomTest.opens", "pass")])
        self.assertEqual(self.green(), head)

    BASELINE = {"seconds": {"TileTextFitTest": 1.9, "SlotFitTest": 14.7}, "compose": {}}

    def rise_repo(self):
        for source in ("ui/screens/src/jvmTest/kotlin/TileTextFitTest", "ui/screens/src/jvmTest/kotlin/SlotFitTest",
                       "testing/architecture/src/test/kotlin/SourceRulesTest"):
            path = self.main / f"client/{source}.kt"
            name = path.stem
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f"class {name} {{\n @Test fun a() {{}}\n}}\n")
        baseline = self.main / "tools/test/slow-test-baseline.json"
        baseline.parent.mkdir(parents=True, exist_ok=True)
        baseline.write_text(json.dumps(self.BASELINE))
        sh(self.main, "git", "add", "-A")
        sh(self.main, "git", "commit", "-q", "-m", "test(ui): timed classes")
        return self.head()

    def timed(self, run, *seconds_per_run, task=":screens:jvmTest"):
        pending = list(seconds_per_run)

        def timed_run(command, cwd, env, out_path, on_start, stop=None):
            status, stamp_log = run(command, cwd, env, out_path, on_start, stop)
            costs = self.main / "unsynced/check/costs.tsv"
            costs.parent.mkdir(parents=True, exist_ok=True)
            stamp, now = Path(stamp_log).stem, time.strftime("%Y-%m-%dT%H:%M:%S+00:00", time.gmtime())
            with costs.open("a") as handle:
                handle.write(f"{now}\t{stamp}\tload\t-\tcores=8 mem_available_mb=16000\t0.1\n")
                for name, seconds in (pending.pop(0) if pending else {}).items():
                    handle.write(f"{now}\t{stamp}\tclass\t{task}\t{name}[jvm]\t{seconds}\tpass\n")
            return status, stamp_log
        return timed_run

    def ratchet_entries(self):
        path = self.main / "unsynced/check/master/red.json"
        return {(e["subject"], e["rule"]): e for e in json.loads(path.read_text())["entries"] if e["kind"] == "ratchet"} if path.exists() else {}

    def test_a_class_a_master_run_timed_over_its_baseline_is_recorded_in_the_red_record_and_green_still_moves(self):
        self.rise_repo()
        self.assertEqual(self.loop(run=self.timed(self.fake(), {"TileTextFitTest": 15.5, "SlotFitTest": 14.8})).run(), train.LANDED)
        entry, = self.ratchet_entries().values()
        self.assertEqual((entry["subject"], entry["rule"], entry["seconds"]), ("TileTextFitTest", "class_grew_over_20_percent", 15.5))
        self.assertEqual(self.green(), self.head())

    def test_a_held_rise_leaves_the_record_when_a_later_master_run_times_the_class_fine_and_stays_when_it_does_not(self):
        self.rise_repo()
        self.loop(run=self.timed(self.fake(), {"TileTextFitTest": 15.5})).run()
        self.land("unrelated")
        self.loop(run=self.timed(self.fake(), {"SlotFitTest": 14.7})).run()
        self.assertEqual(list(self.ratchet_entries()), [("TileTextFitTest", "class_grew_over_20_percent")])
        self.land("again")
        self.loop(run=self.timed(self.fake(), {"TileTextFitTest": 1.9})).run()
        self.assertEqual(self.ratchet_entries(), {})
        self.assertFalse((self.main / "unsynced/check/master/red.json").exists())
        self.assertEqual([json.loads(line)["subject"] for line in (self.main / "unsynced/check/master/reds.jsonl").read_text().splitlines()],
                         ["TileTextFitTest"])

    def test_a_held_rise_timed_worse_in_a_later_master_run_updates_its_recorded_seconds_and_keeps_its_first_red(self):
        first = self.rise_repo()
        self.loop(run=self.timed(self.fake(), {"TileTextFitTest": 15.5})).run()
        self.land("again")
        self.loop(run=self.timed(self.fake(), {"TileTextFitTest": 18.9})).run()
        entry, = self.ratchet_entries().values()
        self.assertEqual((entry["seconds"], entry["first_red"]), (18.9, first))

    def test_a_held_rise_unchecked_for_6_hours_is_rechecked_by_running_its_class_and_leaves_the_record_when_it_is_fine(self):
        self.rise_repo()
        self.loop(run=self.timed(self.fake(), {"TileTextFitTest": 15.5})).run()
        self.land("next")
        self.assertEqual(self.loop(run=self.timed(self.fake([0, 0]), {"TileTextFitTest": 1.9}, {}), clock=self.later()).run(), train.LANDED)
        self.assertEqual(self.runs[1]["command"], ["tools/test/verify", "--", ":screens:jvmTest", "--tests", "*.TileTextFitTest*"])
        self.assertEqual(self.ratchet_entries(), {})

    def test_a_held_rise_of_a_module_the_tree_does_not_have_is_dropped_without_a_run_of_the_screens_tests(self):
        self.rise_repo()
        self.loop(run=self.timed(self.fake(), {"TileTextFitTest": 15.5})).run()
        path = self.main / "unsynced/check/master/red.json"
        record = json.loads(path.read_text())
        record["entries"][0]["subject"] = "no-such-module:SourceRulesTest"
        path.write_text(json.dumps(record))
        self.land("next")
        self.loop(run=self.timed(self.fake([0])), clock=self.later()).run()
        self.assertEqual([r["command"] for r in self.runs[1:]], [["unused"]])
        self.assertEqual(self.ratchet_entries(), {})

    def test_a_held_rise_recorded_under_an_old_module_name_is_rechecked_in_its_current_module_and_leaves_the_record(self):
        self.rise_repo()
        self.loop(run=self.timed(self.fake(), {"TileTextFitTest": 15.5})).run()
        path = self.main / "unsynced/check/master/red.json"
        record = json.loads(path.read_text())
        record["entries"][0]["subject"] = "arch-test:SourceRulesTest"
        path.write_text(json.dumps(record))
        self.land("next")
        self.loop(run=self.timed(self.fake([0, 0]), {"SourceRulesTest": 1.0}, {}, task=":architecture:test"), clock=self.later()).run()
        self.assertEqual(self.runs[1]["command"], ["tools/test/verify", "--", ":architecture:test", "--tests", "*.SourceRulesTest*"])
        self.assertEqual(self.ratchet_entries(), {})

    def test_a_held_rise_checked_within_6_hours_is_not_rechecked(self):
        self.rise_repo()
        self.loop(run=self.timed(self.fake(), {"TileTextFitTest": 15.5})).run()
        self.land("next")
        self.loop(run=self.timed(self.fake([0]))).run()
        self.assertEqual([r["command"] for r in self.runs[1:]], [["unused"]])
        self.assertEqual(len(self.ratchet_entries()), 1)

    def test_a_held_rise_of_a_class_gone_from_the_tree_is_dropped_at_the_recheck(self):
        self.rise_repo()
        self.loop(run=self.timed(self.fake(), {"TileTextFitTest": 15.5})).run()
        sh(self.main, "git", "rm", "-q", "client/ui/screens/src/jvmTest/kotlin/TileTextFitTest.kt")
        sh(self.main, "git", "commit", "-q", "-m", "test(ui): drop the class")
        self.loop(run=self.timed(self.fake([0])), clock=self.later()).run()
        self.assertEqual(self.ratchet_entries(), {})

    def test_a_ratchet_entry_is_not_a_red_test_class_so_nothing_is_left_out_of_a_run_for_it(self):
        self.rise_repo()
        self.loop(run=self.timed(self.fake(), {"TileTextFitTest": 15.5})).run()
        self.assertEqual(verify_stamps.skip_red(self.main, self.main, self.head(), ["client/ui/screens/src/jvmTest/kotlin/Other.kt"]), [])
        self.assertEqual(self.loop().unheld_red(), [])

    def flake_rows_listed(self):
        path = self.main / train.FLAKE_CANDIDATES
        return [line.split("\t")[1:4] for line in path.read_text().splitlines()] if path.exists() else []

    def test_a_held_red_class_passing_its_recheck_with_no_input_moved_is_a_flake_candidate_row(self):
        self.loop(run=self.fake()).run()
        self.held("RoomTest", checked=self.declare("RoomTest"))
        head = self.land_file("docs/note.md", "docs: note")
        self.assertEqual(self.loop(run=self.fake([0, 0]), clock=self.later()).run(), train.LANDED)
        self.assertEqual(self.closed(), [(":screens:jvmTest RoomTest.opens", "pass")])
        self.assertEqual(self.flake_rows_listed(), [[head, ":screens:jvmTest", "RoomTest"]])

    def test_a_held_red_class_passing_its_recheck_after_an_input_moved_is_no_flake_candidate(self):
        self.loop(run=self.fake()).run()
        self.held("RoomTest", checked=self.declare("RoomTest"))
        self.land_file("client/ui/screens/src/commonMain/kotlin/app/fresence/ui/Room.kt", "fix(ui): room")
        self.assertEqual(self.loop(run=self.fake([0, 0]), clock=self.later()).run(), train.LANDED)
        self.assertEqual(self.closed(), [(":screens:jvmTest RoomTest.opens", "pass")])
        self.assertEqual(self.flake_rows_listed(), [])

    def test_a_held_red_class_checked_within_6_hours_is_not_rechecked(self):
        self.loop(run=self.fake()).run()
        self.held("RoomTest", checked=self.declare("RoomTest"))
        self.land("next")
        with mock.patch.object(train.verify_stamps, "skip_red_since_checked", return_value=["RoomTest"]):
            self.loop(run=self.fake([0])).run()
        self.assertEqual([r["command"] for r in self.runs[1:]], [["unused"]])
        self.assertEqual(len(self.red()["entries"]), 1)

    def test_a_held_red_class_no_longer_in_the_tree_is_dropped_without_a_run(self):
        self.loop(run=self.fake()).run()
        self.held("TileTextFitMatrixTest")
        head = self.land("next")
        self.assertEqual(self.loop(run=self.fake([0]), clock=self.later()).run(), train.LANDED)
        self.assertEqual([r["command"] for r in self.runs[1:]], [["unused"]])
        self.assertEqual(self.closed(), [(":screens:jvmTest TileTextFitMatrixTest.opens", "gone")])
        self.assertEqual(self.green(), head)

    def test_a_held_red_class_failing_its_recheck_keeps_its_entry_and_owner_clock_and_green_moves_without_it(self):
        self.loop(run=self.fake()).run()
        self.held("RoomTest", checked=self.declare("RoomTest"))
        head = self.land("next")
        self.assertEqual(self.loop(run=self.fake([train.MASTER_RED, 0], logs=[red_log("RoomTest")]), clock=self.later()).run(), train.LANDED)
        entry, = self.red()["entries"]
        self.assertEqual((entry["checked"], entry["owner_deadline"]), (head, 7200))
        self.assertEqual(self.closed(), [])
        self.assertEqual(self.green(), head)

    def test_a_held_red_the_cycle_left_out_is_not_confirmed_by_a_red_of_another_class(self):
        self.loop(run=self.fake()).run()
        self.held("RoomTest", checked=self.declare("RoomTest", "FeedTest"))
        head = self.land("next")
        with mock.patch.object(train.verify_stamps, "skip_red_since_checked", return_value=["RoomTest"]):
            self.assertEqual(self.loop(run=self.fake([1, 1], logs=[red_log("FeedTest")])).run(), train.RED)
        confirmed = {entry["check"].split(".")[-2].split(" ")[-1]: entry.get("confirmed") for entry in self.red()["entries"]}
        self.assertEqual(confirmed, {"RoomTest": None, "FeedTest": head})

    def test_a_held_method_moved_out_of_its_class_is_dropped_without_waiting_for_the_recheck(self):
        self.loop(run=self.fake()).run()
        self.land_file("client/testing/architecture/src/test/kotlin/LogFieldsTest.kt", "class LogFieldsTest { fun opens() {} }")
        self.held("RoomTest", checked=self.declare("RoomTest", methods=("closes",)))
        self.land("next")
        with mock.patch.object(train.verify_stamps, "skip_red_since_checked", return_value=["RoomTest"]):
            self.assertEqual(self.loop(run=self.fake([0])).run(), train.LANDED)
        self.assertEqual([r["command"] for r in self.runs[1:]], [["unused"]])
        self.assertEqual(self.closed(), [(":screens:jvmTest RoomTest.opens", "gone")])

    def test_a_held_method_its_module_still_declares_in_a_base_class_stays_held(self):
        self.loop(run=self.fake()).run()
        self.declare("RoomBase")
        self.held("RoomTest", checked=self.declare("RoomTest", methods=()))
        self.land("next")
        with mock.patch.object(train.verify_stamps, "skip_red_since_checked", return_value=["RoomTest"]):
            self.loop(run=self.fake([0])).run()
        self.assertEqual([e["check"] for e in self.red()["entries"]], [":screens:jvmTest RoomTest.opens"])

    def test_a_new_red_over_a_held_red_class_keeps_green(self):
        self.loop(run=self.fake()).run()
        first = self.green()
        self.held("RoomTest", checked=self.declare("RoomTest"))
        self.land("next")
        with mock.patch.object(train.verify_stamps, "skip_red_since_checked", return_value=["RoomTest"]):
            self.assertEqual(self.loop(run=self.fake([1, 1], logs=[red_log("FeedTest")])).run(), train.RED)
        self.assertEqual(self.green(), first)
        self.assertEqual(len(self.red()["entries"]), 2)

    def test_a_flake_over_a_held_red_class_runs_the_cycle_again_and_moves_green(self):
        self.loop(run=self.fake()).run()
        self.held("RoomTest", checked=self.declare("RoomTest"))
        head = self.land("next")
        with mock.patch.object(train.verify_stamps, "skip_red_since_checked", return_value=["RoomTest"]):
            self.assertEqual(self.loop(run=self.fake([1, 0, 0], logs=[red_log("FeedTest")])).run(), train.LANDED)
        self.assertEqual(self.green(), head)
        self.assertEqual([e["check"] for e in self.red()["entries"]], [":screens:jvmTest RoomTest.opens"])

    def test_a_flake_beside_a_red_class_the_set_ran_again_stays_red(self):
        self.loop(run=self.fake()).run()
        first = self.green()
        self.held("RoomTest", checked=self.declare("RoomTest"))
        self.land("next")
        with mock.patch.object(train.verify_stamps, "skip_red_since_checked", return_value=[]):
            self.assertEqual(self.loop(run=self.fake([1, 0], logs=[red_log("FeedTest")])).run(), train.RED)
        self.assertEqual(self.green(), first)

    def test_a_passing_delta_beside_a_check_whose_unchanged_inputs_failed_keeps_green(self):
        self.loop(run=self.fake()).run()
        first = self.green()
        head = self.land_file("client/engine/core/src/commonMain/kotlin/Core.kt", "feat(core): core")
        key = train.input_keys(self.main, head, [":screens:jvmTest"])[":screens:jvmTest"]
        keys = json.loads((self.main / train.KEYS_FILE).read_text())
        keys[":screens:jvmTest"] = {key: {"result": "fail", "tree": "-", "time": 1}}
        (self.main / train.KEYS_FILE).write_text(json.dumps(keys))
        self.assertEqual(self.loop(run=self.fake([0])).run(), train.RED)
        self.assertNotIn(":screens:jvmTest", self.runs[1]["command"])
        self.assertEqual(self.green(), first)

    def test_recheck_red_rechecks_a_head_that_already_has_its_verdict(self):
        self.held("RoomTest", checked=self.declare("RoomTest"))
        head = self.head()
        self.loop(run=self.fake([train.MASTER_RED], logs=[red_log("RoomTest")])).run()
        self.assertEqual(self.state()["checked"]["head"], head)
        self.assertEqual(self.loop(run=self.fake([0, 0]), recheck=True).run(), train.LANDED)
        self.assertIn("*.RoomTest*", self.runs[1]["command"])
        self.assertFalse((self.main / "unsynced/check/master/red.json").exists())
        self.assertEqual(self.green(), head)

    def test_an_unreadable_red_set_still_makes_master_red(self):
        self.assertEqual(self.loop(run=self.fake([1])).run(), train.RED)
        entry, = self.red()["entries"]
        self.assertEqual(entry["kind"], "task")
        self.assertIn("no failure readable", entry["line"])
        self.assertEqual(len(self.runs), 1)

    def test_a_cycle_is_a_master_row_of_the_run_record_with_its_verify_runs_as_children(self):
        head = self.head()
        self.loop(run=self.fake([0])).run()
        sys.path.insert(0, str(Path(train.__file__).resolve().parent))
        import harness
        runs = list(harness.run_dump(1, runs=self.main / "unsynced/board/build-runs.tsv"))
        cycle, = [r for r in runs if r["command"] == "master"]
        self.assertEqual(cycle["args"].split()[0], head)
        self.assertEqual(cycle["status"], "0")
        self.assertEqual(len(cycle["children"]), 1)
        self.assertTrue(all(r["parent"] == cycle["id"] for r in runs if r["command"] == "verify"))


SNAPSHOT_RED_LOG = """> Task :desktopApp:test
app.fresence.ExtremeLayoutSnapshotTest > longName FAILED
    java.lang.AssertionError: text cut

> Task :desktopApp:test FAILED
BUILD FAILED in 9s
"""


def local_time(year, month, day, hour):
    return time.mktime((year, month, day, hour, 0, 0, 0, 0, -1))


EVERY_CLASS = ("app.Card", "app.AwaitingKeySnapshotTest", "app.ConnSnapshotTest")
EVERY_RUN = ["snapshots", *(arg for name in (*EVERY_CLASS, "*.ConnIconSnapshotTest", "*.ConnPanelSnapshotTest") for arg in ("--tests", name))]


class SnapshotLoopTest(LoopCase):
    def setUp(self):
        super().setUp()
        self.enable_signing()
        env = mock.patch.dict(os.environ, {"FRESENCE_SNAPSHOT_STORE": str(self.tmp / "store")})
        env.start()
        self.addCleanup(env.stop)
        self.manifest = self.main / train.snapshot_store.MANIFEST
        self.manifest.parent.mkdir(parents=True)
        self.manifest.write_text(train.snapshot_store.format_manifest({"Card/a.png": self.sha(b"one"), "AwaitingKeySnapshotTest/x.png": self.sha(b"x"),
                                                                       "ConnSnapshotTest/y.png": self.sha(b"y")}))
        source = self.main / train.snapshot_store.SNAPSHOT_SOURCES / "ConnSnapshotTest.kt"
        source.parent.mkdir(parents=True)
        source.write_text('abstract class ConnBase { val rule = SnapshotRule("ConnSnapshotTest") }\n'
                          "class ConnIconSnapshotTest : ConnBase()\nclass ConnPanelSnapshotTest : ConnBase()\n")
        self.green_at = self.land("goldens")
        sh(self.main, "git", "branch", "green")
        self.renders, self.snapshot_runs = [], []

    def sha(self, data):
        return train.snapshot_store.sha256_bytes(data)

    def fake_snapshots(self, statuses=(), during=None, logs=()):
        verify = self.fake(statuses, during, logs)

        def run(command, cwd, env, out_path, on_start, stop=None):
            if command[0] != "snapshots":
                return verify(command, cwd, env, out_path, on_start, stop)
            self.snapshot_runs.append({"command": command, "head": sh(cwd, "git", "rev-parse", "HEAD"), "env": env})
            status, images, log = self.renders.pop(0) if len(self.renders) > 1 else self.renders[0]
            goldens = Path(cwd) / train.snapshot_store.GOLDENS
            for name, data in images.items():
                (goldens / name).parent.mkdir(parents=True, exist_ok=True)
                (goldens / name).write_bytes(data)
            out_path.write_text(log)
            return status, str(out_path)
        return run

    def land_after_coalescing(self, now, later):
        now[0] += train.COALESCE_SECONDS + 1
        later.extend(self.land(f"later-{i}") for i in range(3))

    def snapshot_loop(self, classes=EVERY_CLASS, **fakes):
        return self.loop(run=self.fake_snapshots(**fakes), snapshots=["snapshots"], snapshot_select=lambda root, since: list(classes))

    def night_loop(self, now, statuses=(), **options):
        return self.loop(run=self.fake_snapshots(statuses), snapshots=["snapshots"], snapshot_select=lambda root, since: None,
                         night=True, clock=lambda: now[0], **options)

    def web_night(self, now, *results):
        """A night loop whose web check answers results in turn: an exit status and what it printed."""
        answers, snapshots, self.renders = list(results), self.fake_snapshots(), [(0, {}, "")]

        def run(command, cwd, env, out_path, on_start, stop=None):
            if command != ["web"]:
                return snapshots(command, cwd, env, out_path, on_start, stop)
            status, printed = answers.pop(0)
            out_path.parent.mkdir(parents=True, exist_ok=True)
            out_path.write_text(printed)
            return status, None

        return self.loop(run=run, snapshots=["snapshots"], snapshot_select=lambda root, since: None, night=True, web=["web"],
                         clock=lambda: now[0])

    def red_entries(self):
        record = train.read_json(self.main / train.MASTER_DIR / "red.json")
        return record["entries"] if record else []

    def test_a_web_demo_that_does_not_open_at_night_is_a_red_until_a_later_night_opens_it(self):
        self.load_key()
        now = [time.time()]
        self.land("lane")
        status, err = self.run_loop(self.web_night(now, (1, "web_demo_red uncaught NullPointerException\n")))
        self.assertEqual(status, train.LANDED, err)
        self.assertEqual([(e["check"], e["kind"], e["line"]) for e in self.red_entries()],
                         [("web demo", "web", "web demo: uncaught NullPointerException")], err)
        self.assertEqual(self.state()["night"]["status"], train.RED)
        now[0] += 86400
        self.land("fix")
        status, err = self.run_loop(self.web_night(now, (0, "web_demo_green\n")))
        self.assertEqual(self.red_entries(), [], err)
        self.assertEqual(self.state()["night"]["web_passed"], self.head())

    def test_a_web_check_with_no_verdict_leaves_the_night_due(self):
        self.load_key()
        self.land("lane")
        status, err = self.run_loop(self.web_night([time.time()], (75, "")))
        self.assertEqual(self.red_entries(), [], err)
        self.assertNotIn("night", self.state())

    def run_loop(self, loop):
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            status = loop.run()
        return status, err.getvalue()

    def manifest_at(self, ref):
        return train.snapshot_store.parse_manifest(sh(self.main, "git", "show", f"{ref}:{train.snapshot_store.MANIFEST.as_posix()}") + "\n")

    def test_lands_over_3_new_commits_as_one_signed_commit_of_the_manifest(self):
        self.load_key()
        head = self.land("lane")
        later = []
        self.renders = [(0, {"Card/a.png": b"two", "Card/b.png": b"new"}, "")]
        now = [0]
        status, err = self.run_loop(self.loop(run=self.fake_snapshots(during=lambda n: n == 1 and self.land_after_coalescing(now, later)),
                                              snapshots=["snapshots"], snapshot_select=lambda root, since: list(EVERY_CLASS),
                                              clock=lambda: now[0]))
        self.assertEqual(status, train.LANDED, err)
        commit = sh(self.main, "git", "log", "--format=%H", "--grep", "^test(snapshot): goldens of", "master")
        self.assertEqual(sh(self.main, "git", "log", "-1", "--format=%s%n%P", commit).splitlines(),
                         [f"test(snapshot): goldens of {self.green_at[:9]}..{head[:9]}", later[-1]])
        self.assertEqual(sh(self.main, "git", "diff-tree", "--no-commit-id", "--name-only", "-r", commit), train.snapshot_store.MANIFEST.as_posix())
        self.assertIn("gpgsig -----BEGIN SSH SIGNATURE-----", sh(self.main, "git", "cat-file", "-p", commit))
        self.assertEqual(self.manifest_at(commit), {"Card/a.png": self.sha(b"two"), "Card/b.png": self.sha(b"new")})
        self.assertEqual([r["command"] for r in self.snapshot_runs[:2]], [EVERY_RUN, ["snapshots", "--tests", "*.Card"]])
        self.assertEqual({r["head"] for r in self.snapshot_runs[:2]}, {head})
        self.assertEqual(self.snapshot_runs[0]["env"]["FRESENCE_GRADLE_LOOP"], "1")
        self.assertEqual(self.state()["snapshots"]["head"], self.head())
        self.assertEqual(self.green(), self.head())

    def test_a_change_no_snapshot_class_reaches_renders_no_snapshot(self):
        self.load_key()
        head = self.land("lane")
        self.renders = [(0, {"Card/a.png": b"two"}, "")]
        loop = self.loop(run=self.fake_snapshots(), snapshots=["snapshots"], snapshot_select=lambda root, since: [])
        status, err = self.run_loop(loop)
        self.assertEqual(status, train.LANDED, err)
        self.assertEqual(self.snapshot_runs, [])
        self.assertEqual(self.state()["snapshots"]["head"], head)

    def test_a_change_to_one_class_renders_that_class_and_keeps_the_manifest_lines_of_the_others(self):
        self.load_key()
        head = self.land("lane")
        self.renders = [(0, {"Card/a.png": b"two"}, "")]
        seen = []

        def select(root, since):
            seen.append(since)
            return ["*.Card"]
        status, err = self.run_loop(self.loop(run=self.fake_snapshots(), snapshots=["snapshots"], snapshot_select=select))
        self.assertEqual(status, train.LANDED, err)
        self.assertEqual(seen, [self.green_at])
        self.assertEqual([r["command"] for r in self.snapshot_runs], [["snapshots", "--tests", "*.Card"], ["snapshots", "--tests", "*.Card"]])
        self.assertEqual(self.manifest_at("master")["Card/a.png"], self.sha(b"two"))
        self.assertEqual(self.manifest_at("master")["AwaitingKeySnapshotTest/x.png"], self.sha(b"x"))
        self.assertEqual(self.state()["snapshots"]["head"], head)

    def test_a_change_the_map_answers_whole_suite_renders_nothing_and_closes_the_range(self):
        head = self.land("lane")
        self.renders = [(0, {"Card/a.png": b"two"}, "")]
        status, err = self.run_loop(self.loop(run=self.fake_snapshots(), snapshots=["snapshots"], snapshot_select=lambda root, since: None))
        self.assertEqual(status, train.LANDED, err)
        self.assertEqual(self.snapshot_runs, [])
        self.assertIn("left to the night run", err)
        self.assertEqual(self.state()["snapshots"]["head"], head)
        self.assertEqual(self.green(), head)

    def test_a_due_night_run_renders_the_whole_suite_after_the_cycle_and_commits_the_goldens(self):
        self.load_key()
        head = self.land("lane")
        self.renders = [(0, {"Card/a.png": b"two"}, "")]
        now = [local_time(2026, 12, 22, 4)]
        status, err = self.run_loop(self.night_loop(now))
        self.assertEqual(status, train.LANDED, err)
        self.assertEqual([r["command"] for r in self.snapshot_runs], [["snapshots"], ["snapshots", "--tests", "*.Card"]])
        self.assertEqual({r["head"] for r in self.snapshot_runs}, {head})
        self.assertEqual(self.manifest_at("master"), {"Card/a.png": self.sha(b"two")})
        self.assertEqual((self.state()["night"]["date"], self.state()["night"]["head"]), ("2026-12-22", head))
        self.assertEqual(self.green(), self.head())

    def test_a_night_run_with_a_verdict_starts_the_phone_bench_of_its_head_once(self):
        self.load_key()
        head = self.land("lane")
        self.renders = [(0, {"Card/a.png": b"two"}, "")]
        benched, now = [], [local_time(2026, 12, 22, 4)]
        for _ in range(2):
            status, err = self.run_loop(self.night_loop(now, night_bench=lambda main, at: benched.append((main, at))))
            self.assertEqual(status, train.LANDED, err)
        self.assertEqual(benched, [(self.main, head)])

    def test_a_night_run_already_done_today_is_not_run_again_until_3_of_the_next_day(self):
        self.renders = [(0, {"Card/a.png": b"one"}, "")]
        now = [local_time(2026, 12, 22, 4)]
        for name, when, runs in (("lane", now[0], 1), ("noon", local_time(2026, 12, 22, 12), 1), ("small-hours", local_time(2026, 12, 23, 2), 1),
                                 ("slept-past", local_time(2026, 12, 23, 9), 2)):
            now[0] = when
            self.land(name)
            status, err = self.run_loop(self.night_loop(now))
            self.assertEqual(status, train.LANDED, err)
            self.assertEqual(sum(r["command"] == ["snapshots"] for r in self.snapshot_runs), runs, name)

    def test_the_night_run_keeps_the_manifest_lines_of_a_red_class_it_left_out(self):
        self.load_key()
        self.land("lane")
        self.renders = [(0, {"Card/a.png": b"two", "ConnSnapshotTest/y.png": b"y"}, "")]
        with mock.patch.object(train.MasterLoop, "known_red_skips", return_value=["AwaitingKeySnapshotTest"]):
            status, err = self.run_loop(self.night_loop([local_time(2026, 12, 22, 4)]))
        self.assertEqual(status, train.LANDED, err)
        self.assertIn("AwaitingKeySnapshotTest/x.png", self.manifest_at("master"))

    def test_a_night_red_stays_held_through_a_green_cycle_that_did_not_render_its_class(self):
        self.load_key()
        self.land("lane")
        self.renders = [(1, {}, SNAPSHOT_RED_LOG)]
        now = [local_time(2026, 12, 22, 4)]
        status, err = self.run_loop(self.night_loop(now, statuses=[0, 1]))
        self.assertEqual(self.state()["night"]["status"], train.RED, err)
        self.land("unrelated")
        status, err = self.run_loop(self.snapshot_loop(classes=()))
        self.assertEqual(status, train.LANDED, err)
        entry, = json.loads((self.main / "unsynced/check/master/red.json").read_text())["entries"]
        self.assertEqual(entry["check"], ":desktopApp:test app.fresence.ExtremeLayoutSnapshotTest.longName")

    def test_no_key_skips_the_commit_with_a_line(self):
        head = self.land("lane")
        self.renders = [(0, {"Card/a.png": b"two", "AwaitingKeySnapshotTest/x.png": b"x"}, "")]
        status, err = self.run_loop(self.snapshot_loop())
        self.assertEqual(status, train.LANDED, err)
        self.assertIn(f"goldens of {self.green_at[:9]}..{head[:9]} not committed: no signing key reachable", err)
        self.assertEqual(self.head(), head)
        self.assertEqual(self.state()["snapshots"]["settled"][0]["after"], self.sha(b"two"))
        self.assertEqual(self.green(), head)

    def test_the_next_cycle_takes_the_verdict_of_the_checked_head_and_builds_nothing_for_the_goldens_commit(self):
        self.load_key()
        head = self.land("lane")
        self.renders = [(0, {"Card/a.png": b"two"}, "")]
        status, err = self.run_loop(self.snapshot_loop())
        self.assertEqual(status, train.LANDED, err)
        goldens = self.head()
        self.assertEqual(sh(self.main, "git", "rev-parse", f"{goldens}^"), head)
        self.assertEqual(([r["head"] for r in self.runs], [r["head"] for r in self.snapshot_runs]), ([head], [head, head]))
        self.assertEqual((self.state()["checked"]["head"], self.state()["checked"]["source"]), (goldens, "manifest"))
        self.assertEqual(self.green(), goldens)

    def test_a_head_with_a_lane_change_beside_the_manifest_is_built(self):
        checked = self.land("lane")
        self.renders = [(0, {"Card/a.png": b"one"}, "")]
        self.run_loop(self.snapshot_loop())
        self.manifest.write_text("")
        head = self.land("also-a-file")
        self.run_loop(self.snapshot_loop())
        self.assertEqual([r["head"] for r in self.runs], [checked, head])

    def test_an_image_of_a_removed_class_leaves_the_manifest_in_the_goldens_commit(self):
        self.load_key()
        self.land("lane")
        self.renders = [(0, {"Card/a.png": b"one"}, "")]
        status, err = self.run_loop(self.snapshot_loop())
        self.assertEqual(status, train.LANDED, err)
        self.assertEqual(self.manifest_at("master"), {"Card/a.png": self.sha(b"one")})
        self.assertEqual(len(self.snapshot_runs), 1)

    def test_an_assertion_in_the_comparison_makes_master_red_with_no_rerun_and_commits_no_goldens(self):
        self.load_key()
        head = self.land("lane")
        self.renders = [(1, {"Card/a.png": b"two"}, SNAPSHOT_RED_LOG)]
        status, err = self.run_loop(self.snapshot_loop())
        self.assertEqual(status, train.RED, err)
        self.assertEqual([r["command"] for r in self.snapshot_runs], [EVERY_RUN])
        entry, = json.loads((self.main / "unsynced/check/master/red.json").read_text())["entries"]
        self.assertEqual(entry["check"], ":desktopApp:test app.fresence.ExtremeLayoutSnapshotTest.longName")
        self.assertEqual(self.head(), head)
        self.assertEqual(self.green(), self.green_at)

    def test_a_snapshot_record_run_that_failed_every_cycle_on_a_known_red_class_leaves_the_class_out(self):
        self.load_key()
        self.land("lane")
        self.renders = [(0, {"Card/a.png": b"two"}, "")]
        with mock.patch.object(train.MasterLoop, "known_red_skips", return_value=["ExtremeLayoutSnapshotTest", "RoomSwipeTest"]):
            status, err = self.run_loop(self.snapshot_loop())
        self.assertEqual(status, train.LANDED, err)
        self.assertEqual([r["command"] for r in self.snapshot_runs],
                         [["snapshots", "-PskipTests=ExtremeLayoutSnapshotTest,RoomSwipeTest", *EVERY_RUN[1:]],
                          ["snapshots", "-PskipTests=ExtremeLayoutSnapshotTest,RoomSwipeTest", "--tests", "*.Card"]])

    def test_a_second_render_that_misses_an_image_still_closes_the_range_so_the_next_cycle_is_not_a_whole_suite_run(self):
        self.load_key()
        head = self.land("lane")
        self.renders = [(0, {"Card/a.png": b"two", "ConnSnapshotTest/y.png": b"moved"}, "")]
        run = self.fake_snapshots()

        def second_render_without_the_image(command, cwd, env, out_path, on_start, stop=None):
            status = run(command, cwd, env, out_path, on_start, stop)
            if command[0] == "snapshots" and len(self.snapshot_runs) == 2:
                (Path(cwd) / train.snapshot_store.GOLDENS / "ConnSnapshotTest/y.png").unlink()
            return status
        status, err = self.run_loop(self.loop(run=second_render_without_the_image, snapshots=["snapshots"],
                                              snapshot_select=lambda root, since: ["app.Card", "app.ConnSnapshotTest"]))
        self.assertEqual(status, train.LANDED, err)
        self.assertEqual(self.state()["snapshots"]["head"], head)
        self.assertEqual([m["name"] for m in self.state()["snapshots"]["unstable"]], ["ConnSnapshotTest/y.png"])
        self.assertIn("unstable images", err)
        self.assertEqual(self.manifest_at("master")["ConnSnapshotTest/y.png"], self.sha(b"y"))

    def test_the_second_render_of_a_split_class_names_its_classes_and_a_scoped_run_takes_the_siblings(self):
        self.load_key()
        self.land("lane")
        self.renders = [(0, {"ConnSnapshotTest/y.png": b"moved"}, "")]
        select = lambda root, since: ["app.fresence.desktop.snapshot.ConnPanelSnapshotTest"]
        status, err = self.run_loop(self.loop(run=self.fake_snapshots(), snapshots=["snapshots"], snapshot_select=select))
        self.assertEqual(status, train.LANDED, err)
        both = ["--tests", "*.ConnIconSnapshotTest", "--tests", "*.ConnPanelSnapshotTest"]
        self.assertEqual([r["command"] for r in self.snapshot_runs],
                         [["snapshots", "--tests", "app.fresence.desktop.snapshot.ConnPanelSnapshotTest", "--tests", "*.ConnIconSnapshotTest"], ["snapshots", *both]])
        self.assertEqual(self.manifest_at("master")["ConnSnapshotTest/y.png"], self.sha(b"moved"))



HOOK =Path(__file__).resolve().parent.parent / "hooks" / "reference-transaction"
HOOK_VERIFY = """#!/bin/sh
echo "$* root=$VERIFY_ROOT sock=$SSH_AUTH_SOCK git_dir=${GIT_DIR:-} index=${GIT_INDEX_FILE:-}" >> "$HOOK_CALLS"
sleep "${HOOK_SLEEP:-0}"
exit "${HOOK_STATUS:-0}"
"""


class ReferenceHookTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, True)
        gitconfig = self.tmp / "gitconfig"
        gitconfig.write_text("[user]\n\tname = hook test\n\temail = hook-test@example.invalid\n")
        self.calls = self.tmp / "calls"
        env = mock.patch.dict(os.environ, {"GIT_CONFIG_GLOBAL": str(gitconfig), "GIT_CONFIG_NOSYSTEM": "1", "HOOK_CALLS": str(self.calls),
                                           "SSH_AUTH_SOCK": "/run/agent.sock"})
        env.start()
        self.addCleanup(env.stop)
        self.main = self.tmp / "main"
        (self.main / "tools/test").mkdir(parents=True)
        sh(self.main, "git", "init", "-q", "-b", "master")
        (self.main / ".gitignore").write_text("unsynced/\n")
        (self.main / "tools/test/verify").write_text(HOOK_VERIFY)
        sh(self.main, "git", "add", "-A")
        sh(self.main, "git", "commit", "-q", "-m", "init")
        (self.main / ".git/hooks/reference-transaction").symlink_to(HOOK)

    def commit(self, root, name):
        (root / f"{name}.txt").write_text(name)
        sh(root, "git", "add", "-A")
        return subprocess.run(["git", "commit", "-q", "-m", name], cwd=root, capture_output=True, text=True)

    def started(self, count, timeout=5.0):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            lines = self.calls.read_text().splitlines() if self.calls.exists() else []
            if len(lines) >= count:
                return lines
            time.sleep(0.05)
        return self.calls.read_text().splitlines() if self.calls.exists() else []

    def test_a_commit_on_master_starts_the_loop_detached_with_the_agent_socket_and_no_git_variables(self):
        os.environ["HOOK_SLEEP"] = "5"
        started = time.monotonic()
        self.assertEqual(self.commit(self.main, "one").returncode, 0)
        self.assertLess(time.monotonic() - started, 3)
        self.assertEqual(self.started(1), [f"--master root={self.main} sock=/run/agent.sock git_dir= index="])

    def test_a_fast_forward_and_update_ref_each_start_one_loop_and_other_branches_none(self):
        wt = self.tmp / "lane"
        sh(self.main, "git", "worktree", "add", "-q", "-b", "lane", str(wt))
        self.commit(wt, "lane-commit")
        self.assertEqual(self.started(1, timeout=1), [])
        sh(self.main, "git", "merge", "-q", "--ff-only", "lane")
        self.assertEqual(len(self.started(1)), 1)
        self.commit(wt, "lane-second")
        sh(self.main, "git", "update-ref", "refs/heads/master", sh(wt, "git", "rev-parse", "HEAD"))
        self.assertEqual(len(self.started(2)), 2)
        sh(self.main, "git", "update-ref", "refs/heads/green", "HEAD")
        self.assertEqual(len(self.started(3, timeout=1)), 2)

    def test_a_failing_loop_or_hook_never_stops_the_ref_update(self):
        os.environ["HOOK_STATUS"] = "3"
        self.assertEqual(self.commit(self.main, "loop-fails").returncode, 0)
        self.started(1)
        shutil.rmtree(self.main / "unsynced/check/master")
        (self.main / "unsynced/check/master").write_text("not a directory")
        done = self.commit(self.main, "hook-fails")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(sh(self.main, "git", "log", "-1", "--format=%s"), "hook-fails")
        self.assertEqual(len(self.started(2, timeout=1)), 1)

    def test_no_loop_starts_while_a_live_loop_holds_its_lock(self):
        lock_dir = self.main / "unsynced/check/master"
        lock_dir.mkdir(parents=True)
        with (lock_dir / "loop.lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            self.assertEqual(self.commit(self.main, "busy").returncode, 0)
            self.assertEqual(self.started(1, timeout=1), [])

    def test_a_loop_starts_while_a_lane_script_holds_only_the_check_lock(self):
        lock_dir = self.main / "unsynced/check/master"
        lock_dir.mkdir(parents=True)
        with (lock_dir / "lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            self.assertEqual(self.commit(self.main, "busy").returncode, 0)
            self.assertEqual(len(self.started(1)), 1)


class ToolsCopyCase(unittest.TestCase):
    def test_agents_without_an_xdg_environment_share_the_desktop_queue(self):
        runtime = Path(f"/run/user/{os.getuid()}")
        if not runtime.is_dir() or runtime.stat().st_uid != os.getuid():
            self.skipTest("no login runtime directory")
        with mock.patch.dict(os.environ, {"FRESENCE_TRAIN_DIR": "", "XDG_RUNTIME_DIR": ""}):
            self.assertEqual(train.queue_dir(), runtime / "fresence-train")
            self.assertEqual(verify_stamps.runtime_dir(), runtime)

    def test_an_explicit_runtime_and_an_isolated_test_queue_take_precedence(self):
        with mock.patch.dict(os.environ, {"FRESENCE_TRAIN_DIR": "", "XDG_RUNTIME_DIR": "/tmp/other-runtime"}):
            self.assertEqual(train.queue_dir(), Path("/tmp/other-runtime/fresence-train"))
            os.environ["FRESENCE_TRAIN_DIR"] = "/tmp/isolated"
            self.assertEqual(train.queue_dir(), Path("/tmp/isolated"))

    def test_without_a_login_runtime_the_fallback_is_per_user(self):
        with mock.patch.dict(os.environ, {"FRESENCE_TRAIN_DIR": "", "XDG_RUNTIME_DIR": ""}), mock.patch("os.getuid", return_value=987654321):
            self.assertEqual(train.queue_dir(), Path("/tmp/fresence-train-987654321/fresence-train"))

    def test_train_started_from_the_tools_copy_of_dev_verify_imports(self):
        with tempfile.TemporaryDirectory() as tmp:
            tools = Path(__file__).resolve().parents[1]
            for script in tools.glob("*/*.py"):
                copy = Path(tmp) / script.relative_to(tools)
                copy.parent.mkdir(exist_ok=True)
                shutil.copy(script, copy)
            done = subprocess.run([sys.executable, "-I", "-c", f"import sys; sys.path.insert(0, {tmp + '/merge'!r}); import train"], capture_output=True, text=True, check=False)
            self.assertEqual(done.returncode, 0, done.stderr)


class DevOnlyTest(unittest.TestCase):
    def test_paths_that_are_all_dev_and_read_by_no_gradle_check_are_dev_only(self):
        self.assertTrue(train.dev_only(["tools/merge/train.py", "tools/test/verify", "tools/hooks/pre-commit", "dev/board/board.py"]))

    def test_a_head_that_adds_a_build_logic_notes_or_kotlin_path_is_not_dev_only(self):
        for other in ("client/build-logic/src/main/kotlin/TestPlugin.kt", "notes/app.md", "client/ui/screens/src/A.kt", "CLAUDE.md", "build.gradle.kts"):
            with self.subTest(other=other):
                self.assertFalse(train.dev_only(["tools/merge/train.py", other]))

    def test_no_paths_is_not_dev_only(self):
        self.assertFalse(train.dev_only([]))

    def test_a_rename_is_dev_only_only_when_both_paths_are_dev(self):
        self.assertTrue(train.dev_only(["dev/tools/old.py", "dev/tools/new.py"]))
        self.assertFalse(train.dev_only(["client/ui/screens/src/A.kt", "dev/tools/A.py"]))

    def test_a_path_that_climbs_out_of_dev_is_not_dev_only(self):
        self.assertFalse(train.dev_only(["dev/../app/x.kt"]))
        self.assertFalse(train.dev_only(["dev/tools/../../app/x.kt"]))
        self.assertFalse(train.dev_only(["dev"]))

    def test_a_file_gradle_reads_under_dev_is_not_dev_only(self):
        for path in ("dev/tools/skip-tests.init.gradle", "tools/test/test_shard.py", "tools/test/snapshot_store.py", "dev/admin/fixtures/x.json"):
            with self.subTest(path=path):
                self.assertFalse(train.dev_only([path]))

    SOURCES = {"dev/tools/a.py": "", "dev/tools/a_test.py": "import a\n", "dev/tools/b.py": "import a\n", "dev/tools/b_test.py": "import b\n",
               "dev/tools/c.py": "", "dev/tools/c_test.py": "from c import x\n", "dev/hooks/h_test.py": "run('dev/hooks/pre-x')\n"}

    def test_a_changed_test_file_runs_alone(self):
        self.assertEqual(train.affected_tests(["dev/tools/a_test.py"], self.SOURCES), ["dev/tools/a_test.py"])

    def test_a_changed_module_runs_the_tests_that_import_it_directly_or_through_another_module(self):
        self.assertEqual(train.affected_tests(["dev/tools/a.py"], self.SOURCES), ["dev/tools/a_test.py", "dev/tools/b_test.py"])
        self.assertEqual(train.affected_tests(["dev/tools/c.py"], self.SOURCES), ["dev/tools/c_test.py"])

    def test_a_changed_file_that_no_test_reaches_runs_the_whole_suite(self):
        suite = ["dev/hooks/h_test.py", "dev/tools/a_test.py", "dev/tools/b_test.py", "dev/tools/c_test.py"]
        self.assertEqual(train.affected_tests(["dev/tools/c.py", "dev/tools/orphan.py"], self.SOURCES), suite)
        self.assertEqual(train.affected_tests(["dev/tools/data.json"], self.SOURCES), suite)

    def test_a_non_python_file_runs_the_tests_that_name_it(self):
        self.assertEqual(train.affected_tests(["dev/hooks/pre-x"], self.SOURCES), ["dev/hooks/h_test.py"])

    def test_docs_and_deleted_tests_need_no_test_and_a_shell_file_nobody_names_needs_none(self):
        self.assertEqual(train.affected_tests(["dev/README.md", "dev/tools/gone_test.py"], self.SOURCES), [])
        self.assertEqual(train.affected_tests(["dev/hooks/x.sh"], self.SOURCES, shell=["dev/hooks/x.sh"]), [])

    def test_failed_names_reads_pytest_unittest_and_shellcheck_output(self):
        text = "FAILED dev/tools/a_test.py::A::test_x - boom\nFAIL: test_y (__main__.B.test_y)\nIn dev/hooks/x.sh line 3:\n"
        self.assertEqual(train.failed_names(text), "dev/tools/a_test.py::A::test_x, test_y (__main__.B.test_y), dev/hooks/x.sh line 3")

    def test_a_killed_or_slept_command_beats_a_red_one_in_the_status_of_the_lane(self):
        self.assertEqual(train.tools_status([0, 0]), train.LANDED)
        self.assertEqual(train.tools_status([0, 2, 1]), train.RED)
        self.assertEqual(train.tools_status([1, 75]), 75)
        self.assertEqual(train.tools_status([0, 143]), 143)


if __name__ == "__main__":
    unittest.main()
