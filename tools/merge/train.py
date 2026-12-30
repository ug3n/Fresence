"""Landing queue of tools/test/verify --submit and --train: a head whose own scoped set passed lands on master as soon as it applies to it.

python3 -I train.py enqueue --root <worktree>   queues the branch tip of the worktree and blocks until its verdict; the exit status is the verdict's
python3 -I train.py status                      prints the windows and entries of the queue
python3 -I train.py submitted --root <worktree>  starts one detached `submit` process per request of tools/test/verify --submit with no verdict yet
python3 -I train.py submit --root <worktree> --id <id>   puts one request on the queue like an enqueue and waits for its verdict

A request is <main checkout>/unsynced/check/submit/<id>.json. Its process holds the flock <id>.lock, so a second process for the same id
exits at once, and writes the verdict once to <id>.verdict.json (id, time, sha, branch, root, exit, message, log of the train; a red one
also "red", an entry in the shape of red.json's that the board's red card shows with the request id). The entry is the request's sha, not
a branch tip, labelled by the branch the request recorded (any local branch holding the sha when the lane switched). A request whose
worktree is gone or whose sha no branch holds any more is dropped with exit 2 and the reason; the master loop starts a `submit` for every
request with no verdict and no live lock when it starts; the checks of `enqueue` (merge commits, already on master, signing) give their own
statuses. A process that dies before its verdict leaves the request pending for the next `submitted`.

Before it joins the queue a request that is not dev_only runs its presubmit: FRESENCE_TRAIN_PRESUBMIT (default `tools/test/verify`) with the
request's paths, in the lane's worktree with the main stamps and FRESENCE_GRADLE_URGENT=1, into <id>.log and <id>.result.json
(verify_stamps.py submit-result). Exit 0 or 4 enqueues the entry as presubmit green, 1 is the verdict (exit 1, "presubmit red", never
enqueued), 124 too; a worktree off the request's sha or with an edit of a named path, or any other status, enqueues it unchecked.

The queue is $FRESENCE_TRAIN_DIR (default $XDG_RUNTIME_DIR/fresence-train): state.json under the flock "lock", changed only in short
transactions. Every `enqueue` process polls it. The first entry of a window is its leader; a window opened with no other window open or
running cuts its train once it has lasted FRESENCE_TRAIN_IDLE_WINDOW seconds (0: at once), at once when it holds a single entry, since there is
nothing to batch with; a window opened behind an unfinished one cuts as soon as every earlier window is done, since it collected its batch
while waiting; the train runs in the one persistent worktree
<main checkout>/unsynced/wt/train on the branch train (its gradle pool stays warm between trains): a stack of branches that descends
from master is taken as it is, otherwise the commits of each entry are cherry-picked onto master in arrival order. A commit that stops the
pick with a conflict while master holds a commit of the same patch-id (an earlier train cherry-picked it, and master changed its lines
since) is skipped; one that stops only on files train_merge merges per line or key (nightly-tests.txt, the
test-weights tsv files, slow-test-baseline.json) is merged and goes on. An entry that conflicts with master itself is told so and left out (exit 6); one that conflicts only with an earlier member of the train but applies to bare master
waits for the next train, due at once, once per head (the count is in state.json), then gets exit 6. A train of presubmit green members
lands with no run on the rebased tree; one with unchecked members that all name paths runs FRESENCE_TRAIN_VERIFY without --full on the
union of their paths there, and a red is localized as below. A train with an entry that names no paths (--train) runs FRESENCE_TRAIN_VERIFY (default
`tools/test/verify --full`; when :screens:jvmTest shards next to :core:test or :desktopApp:test those two run as a second tools/test/verify beside it, so
shard 1 carries no heavy extra) runs there with FRESENCE_GRADLE_URGENT=1 and FRESENCE_OFFLOAD_FIRST=1 (the primary offload host before this box), narrowed to the delta: of the checks of the master loop's last full set
(full_checks in its state.json) only those whose input key moved against master and has no verdict in the shared store unsynced/check/master/keys.json. The key
of a check is a sha256 over the paths and blobs of the tree that reach it (its module and the modules it depends on; build logic and paths
no module claims reach every check), so a batch of build files has the full set as its delta and a batch whose inputs all have verdicts
runs nothing, as does a batch of docs. The train records the checks that passed, in a red set too. A waiter whose leader's process is gone takes the window over: the old verify is
stopped and the train is cut again. An entry arriving while a window's set runs opens the next window, which cuts its train only after the
running one is done.

A head whose changed paths (git diff master...head, renames as both paths) are all dev/ paths that no gradle check reads (dev_only: the
paths verify_stamps.reach gives an empty set, so no build-read file of tools/test or dev/tools) takes the tools lane: its own window,
never joined and never waiting for the idle window, cut as soon as no train runs (it may pass an open window that is still collecting), and
instead of the gradle delta the train runs shellcheck of the changed shell files and, one process each, the test files its paths reach: the
test file itself, the tests that import a changed module directly or through another module that imports it (the whole suite of dev/ when
a changed file reaches no test; markdown and text files need none, a shell file that no test names has shellcheck at severity error). A test file with dependencies in its script header runs
by `uv run`, the others by pytest. A red is final for that submit: exit 1 naming the failing tests, no rerun at master, no halving. Green
fast-forwards master like any train; what only the full suite catches is left to the master loop's cycle and its red record. A head that
mixes dev/ with any other path takes the normal path.

A red set is not rerun as a whole. The leader reruns the failing tasks once at master's base (red there too: the failures of that rerun go to red.json through the master loop's open_red, checked at the base and not bisected, the
set's stamp is marked not reusable, and when every failure of the set is then held by the record the members land in the same pass; else
exit 4, nothing lands, and the next set of the same members is sorted against the record), then halves the members: the first half is
put on master and the failing tasks rerun there, a green half stays under the next one, a red half is halved again down to one member,
which gets exit 1 ("fails alone", or "fails together with" the members green under it), and after a culprit the members not yet checked
run as one group. A tree whose input keys of the failing tasks already have a verdict in this pass (master's, a half's) takes it without
a run. The green members land in the same pass; a member that no longer applies without a red one goes back to the queue. A set or rerun
ending with tools/test/verify's exit 4 (every failure is in the red master record) counts as passed: the train lands over a red master. A red set
whose members all pass is a flake: the train lands, the classes go to unsynced/check/master/flake-candidates.tsv, and the set's stamp is
marked not reusable, so tools/test/verify does not answer the same tree with it again. The set runs fail-fast (FRESENCE_VERIFY_FAIL_FAST=1,
each test task stops at its first red); the reruns do not. Before members of a red set land, the delta runs once more at the landing
commit without fail-fast and with --no-reuse (FRESENCE_RESULT_STORE=on, so the result store answers the classes that already ran and
no stamp of the cut-short set answers it): exit 0 or 4 lands, so does 1 whose failures the set already judged; a new failure is localized as above.

Exit statuses of a verdict: 0 landed (master was fast-forwarded to the train) or already on master, 1 red, 2 refused at the start
(dirty worktree, merge commits, no signing), 4 master itself is red (the failing tasks fail at master's head too, with failures the red
record does not hold), 5 green but not landed (foreign edits of
the main checkout overlap and do not merge three-way into the train's version of their files, another git process held the index lock
through every retry, or it is not on master: the message names the leader as the one to fast-forward), 6 conflict with master,
7 the train broke (also an unexpected status of the set, with the raw status in the message), 75 machine slept on both attempts (no verdict), 124 the set hit its time limit.

python3 -I train.py master --root <worktree>   the master loop of tools/test/verify --master and tools/hooks/reference-transaction
python3 -I train.py master --root <worktree> --act-red-deadline [--dry-run]   the owner clock below, once

The loop holds the flocks <main checkout>/unsynced/check/master/loop.lock and lock for its lifetime (a second loop exits at once, the
train's queue is never taken) and checks master's head until the head it last checked is master's. Any other holder of lock (a lane's
script driving a MasterLoop, --act-red-deadline) is outwaited: once it has held lock FRESENCE_MASTER_HOLD_SECONDS (default 900, counted
from holder.json beside it when the holder wrote one, else from the loop's first look; the holder's pid comes from /proc/locks) the loop
stops it (SIGTERM to it and the process group of its set, SIGKILL after 10 s) and takes the lock, then checks the heads it missed. A
holder whose command line is `train.py master` is a loop of an older version, and the new one exits. Only `train.py master` waits; a
MasterLoop of a script takes the lock when it is free or returns None. A cycle runs the delta of the head by input key (the
train's keys, the same keys.json): FRESENCE_MASTER_VERIFY (default `tools/test/verify --full --all`) narrowed to the checks whose key has no
verdict, with -PnightlyTests=skip and the known red classes left out, or whole when the delta is every check or no full set is known; no
build at all when every check has its verdict. It runs in its own worktree unsynced/wt/master, detached at the head, with the main
checkout's stamps, not urgent, under FRESENCE_GRADLE_LOOP=1 (tools/build/gradle leaves one local slot to other runs) and FRESENCE_OFFLOAD_FIRST=1
(the offload host first). A green or red cycle records the verdict of each check it ran under its key, so a train head the train passed
builds nothing here. Heads landing within 5 minutes of the first head of a run of cycles are one cycle: a set still running when master
moves in that window is stopped (stamp kept) and the newest head's cycle replaces it. Exit 0 of the set moves the branch green forward to
the head and, when an impact map is older than 12 hours, starts the recorder of the maps (FRESENCE_TRAIN_RECORD) in the background in
unsynced/wt/record at the head, the one recorder of the main checkout (guard and pid in unsynced/check/recorder.*), holding no lock of the loop; any other status leaves green. A slept cycle (75), or a red one whose log shows an outside cause (a lost daemon, a killed worker),
runs again once; so does one whose build the kernel killed at its memory cap, recorded as 137; 130 and 143 stop the loop with no verdict. state.json beside the lock holds the head being checked, the last verdict and
the checks of a full set.

The set runs fail-fast (FRESENCE_VERIFY_FAIL_FAST=1): a red cycle names the first red of each test task and gives the classes it did not
reach no verdict until an input of the red task moves; green never moves on it.
A red set (1, or 4 when every failure is already in the red record) is not rerun as a whole; a flaky class is counted from the stamps
(tools/merge/harness.py --flaky: failed on a tree another stamp passed). On a set red with exit 1 each new entry's "rerun" tasks run once
at the head first: a pass there with no input moved is a flake, the entry leaves red.json for flake-candidates.tsv ("bisect" says so in
the log), and a cycle whose every new entry was a flake ends with no verdict and runs again, so green moves on its next pass. The failures go to
red.json beside the lock (format: unsynced/docs/post-landing-checks-red-record.md): a failure an entry holds keeps it, a new one gets
its first line, the head, the commits since the last checked head that passed or was red (else green), those touching a file the failed
class loaded (newest impact map) or its own test file, or the failed check's module or paths, first. Every entry carries "checked", the
head its class last failed or was rechecked at. While red.json exists the full set leaves out its test classes none of whose inputs changed since "checked"
(verify_stamps.py skip-red --since-checked, which tools/test/verify --all applies itself). A green cycle appends the entries it ran to reds.jsonl
with closed, green and opened; the ones it left out stay held in red.json and do not hold green, and with none left red.json is deleted.
A cycle whose set passed but a check it did not run carries a failed verdict of its unchanged inputs (keys.json) is red.
Held entries are not final: before its set a cycle rechecks every entry whose "checked" commit is older than FRESENCE_RED_RECHECK_HOURS
(default 6), every entry with `master --recheck-red`, which also runs a cycle of a head that has its verdict. A class no *.kt or *.java of the
head declares is dropped without a run, and so is, at every cycle however fresh, a method its class's module declares no longer; a
whole-task entry whose key at head has a passing verdict is closed; the rest run once at head as
named tasks without fail-fast (the class store answers the classes it knows). A pass closes the entry into reds.jsonl ("recheck": gone, key
or pass), a failure keeps it and its owner clock with checked=head, and the failed key verdicts of the rechecked checks are forgotten, so
the set runs them again with the held classes left out. Each cycle appends a "master" row to unsynced/board/build-runs.tsv
(args: the full head sha, then "cycle N"); its tools/test/verify runs name it through FRESENCE_VERIFY_PARENT.

The slow-test ratchet (slow_test_ratchet.py) is not run by the full set of a cycle: after a built set that passed or failed, the loop judges
every class that set timed (its rows in costs.tsv by the stamp id) against master's baseline with nothing to narrow by and keeps each violation in
red.json as an entry of kind "ratchet" (subject, rule, seconds; no owner_deadline, no bisect, never closed by green). A timed class that no longer
violates leaves it into reds.jsonl, one not timed stays; the entries get the 6-hour recheck like the others (the class runs once at head, then it is judged on
its new rows). A presubmit leaves a subject the record holds out of its red (tools/test/verify exit 4).

A new red entry's "last_pass" is the previous cycle's head when that cycle passed, else green (a red cycle stops early, so it proves nothing
of a test), and no newer than that of a held entry of the same class (a held class is left out while green moves).

A new red entry that failed again at the head is bisected once, with its "rerun" tasks run at the prefixes of the commits since "last_pass" by
halving (entries that rerun the same way over the same range share the run); "bisect" keeps {culprit, head, runs, why}, culprit being null when no task reruns the entry, no
passing head is known, a rerun ended with an exit other than 0, 1 and 4, or no prefix passed and "last_pass", rerun then, is red too. The entry also gets "owner_deadline", 2 hours after it opened,
for the session that owns the culprit to fix it, and "confirmed", the head where it was last seen red. After each cycle, and by
`--act-red-deadline`, every entry past its deadline with no "acted" is acted on once, only while master is still at its "confirmed"
head and no train window runs. A pass that acts (no --dry-run, autoact on) first reruns at the current head each overdue entry
confirmed at an older one that would otherwise be acted on: red sets "confirmed" to it, a pass closes the entry, no verdict or a
master that moved during the rerun leaves it for the next pass.
A culprit that is a lane commit (one parent, not a commit of the queue, no "Reverts:" trailer) of a
class not flaky (client/flaky-quarantine.txt, or flaky in the stamps of the last 7 days), whose entry does not record "touches" false for it
(unknown is null and blocks nothing), is reverted by one signed `revert:` commit with a
"Reverts:" trailer; else a test class of a module with a nightly list is added to <module dir>/nightly-tests.txt by one signed
`test: quarantine` commit and its issue is created with `gh` (an open issue naming the class is not duplicated, a `gh` failure is logged as `train_issue_create_failed` and stops nothing; a dry run logs the command); else the entry is refused with its reason.
A class already in the nightly list at head, or quarantined earlier in the same pass, gets no second commit: its other entries (one per failing
method) are acted with that commit and "shared" (`queue_red_deadline_quarantine_shared`). A revert that does not apply (a later commit touched
the same lines) falls back to the quarantine in the same pass when the entry is a test of a module with a nightly list, and keeps the git error as
"revert_error" in "acted".
Every row of flake-candidates.tsv is a failure that passed again with no input moved (the train's members, a rerun at head, a held
red's recheck), so a class with one row in 7 days is quarantined the same way after each cycle with no red entry and no owner clock;
its issue names the rows (head, source, rerun result) and the way back: the commit that fixes the class removes its nightly line. A row
counts only while the module's test source sets and nightly list are as at its head, so a fix or a return from nightly ends it. A class 3 times in flake-candidates.tsv counts as flaky for the
revert decision. A landed quarantine is listed under "quarantined" in the master state.json. Both commits are made in the loop's tree
and fast-forwarded like a train. The outcome (action, commit, error) is stored in "acted", the board's red card shows it. The
owner clock acts by default; with FRESENCE_QUEUE_AUTOACT=0 it only logs each action as event=queue_red_deadline_planned (a flake
quarantine acts either way), and with --dry-run nothing is committed.

A built cycle also compares snapshots in its tree (snapshot_store.py has the steps) for the snapshot classes the commits since the last
comparison reach (impact_map.py select --suite desktopApp --base <last compared head, else green>, no time budget). None reached means no
render; no map, a change it cannot judge or no earlier head means the whole suite, which a cycle does not render: the night run does.
A comparison is a record run (FRESENCE_MASTER_SNAPSHOTS, default
`tools/build/gradle --no-reuse :desktopApp:recordRoborazziJvm -x :desktopApp:captureSnapshots`, with --tests of those classes and -PskipTests of the
red classes whose inputs did not move), whose failed assertions go to the red record like the full set's, then a second render of the
classes whose images moved, then settle. The record task owns the goldens folder, so a run whose inputs did not move is restored from the
build cache. Manifest lines of classes outside the run stay. The result stays in state.json under "snapshots" with the range from the last
compared head (else green) to the head; the settled lines, minus the lines of images that no longer render, become one signed commit
`test(snapshot): goldens of <G>..<H>` of the tracked manifest alone, made in the loop's tree on master's head of that moment with
FRESENCE_SNAPSHOT_LOOP=1 (tools/hooks/pre-commit refuses the manifest without it) and fast-forwarded like a train; with no signing key or a
failed fast-forward a line says so and the next comparison of those classes settles the same images again. A head that is a checked
head plus such a commit takes that head's verdict without a build.

The night run is the same loop (`train.py master` only, not a script's MasterLoop): once a day, the first time a loop has no head left to
check after 03:00 local, it renders the whole suite at the checked head, commits the goldens and records failed assertions; a box that
slept or a day with no loop catches up at the next one. Then it runs FRESENCE_MASTER_WEB (default `tools/run/web check`) at the head: the
web demo built and opened in headless Chromium, no other check running Kotlin/Wasm. A red is a red.json entry of kind "web" with the
commits since "night"."web_passed", the last head the demo opened at; it holds neither green nor a land. state.json "night" holds the date
of the 03:00 it answered, the head, the status and the log; a run with no verdict (sleep, outside cause, stop) stays due. A red snapshot
entry is closed only by a comparison that rendered its class, a web entry only by a passing web check.
"""
import concurrent.futures
import contextlib
import fcntl
import functools
import hashlib
import importlib.util
import itertools
import json
import math
import os
import posixpath
import re
import shlex
import shutil
import signal
import subprocess
import sys
import tempfile
import time
from pathlib import Path

sys.path[:0] = [str(Path(__file__).resolve().parents[1] / name) for name in ("merge", "test", "build")]
import build_digest  # noqa: E402
import impact_map  # noqa: E402
import slow_test_ratchet  # noqa: E402
import snapshot_store  # noqa: E402
import train_merge  # noqa: E402
import tree_gc  # noqa: E402
import verify_scope  # noqa: E402
import verify_stamps  # noqa: E402

LANDED, RED, USAGE, MASTER_RED, HANDBACK, CONFLICT, BROKEN, TIMED_OUT = 0, 1, 2, 4, 5, 6, 7, 124
STALE = 3
IDLE_WINDOW_SECONDS = 0
POLL_SECONDS = 5
REPORT_SECONDS = 300
IMPACT_MAX_AGE = 12 * 3600
LOG_PATH = re.compile(r"\blog (\S+\.log)\b")
OOM_KILLED = re.compile(r"^(?:tools/build|dev)/gradle: .*the kernel stopped it \(oom-kill\)$", re.M)
EMPTY = {"seq": 0, "wseq": 0, "tseq": 0, "windows": {}, "entries": {}}
NO_PROMPTS = {"SSH_ASKPASS_REQUIRE": "never", "GIT_TERMINAL_PROMPT": "0"}
SIGNING_HELP = "signing needs the agent: ssh-add. Ask the author to run `! ssh-add ~/.ssh/id_rsa`; continue other work instead of retrying."
HOLD_SECONDS = 15 * 60
HOLD_ENV = "FRESENCE_MASTER_HOLD_SECONDS"
TAKEOVER_SECONDS = 10
LOOP_LOCK = "loop.lock"
HOLDER_FILE = "holder.json"
MAX_DEFERRALS = 1
MAX_REBASES = 5
HANDBACK_KEEP_SECONDS = 24 * 3600
LOCK_WAITS = (0.2, 0.5, 1, 2, 3, 5, 8)
TRAIN = "train"
ON_MASTER = {"exit": LANDED, "message": "already on master, nothing to land"}
TRAIN_BRANCH = re.compile(r"^train-\d+$")
MASTER_DIR = Path("unsynced") / "check" / "master"
SLEPT = 75
OOM = 137
NO_VERDICT = (SLEPT, OOM)
CANCELLED = (130, 143)
NIGHT_HOUR = 3
NIGHT_BENCH = Path(__file__).resolve().parents[1] / "perf" / "night_bench.py"
MAX_SLEPT_CYCLES = 2
VERDICTS = {LANDED: "green", RED: "red", TIMED_OUT: "timed out"}
PATHS_BEFORE_TOOLS = {"tools/test/verify": "dev/verify", "tools/build/gradle": "dev/gradle"}
SNAPSHOT_RECORD = ("tools/build/gradle","--no-reuse", ":desktopApp:recordRoborazziJvm", "-x", ":desktopApp:captureSnapshots")
SNAPSHOT_LOOP_ENV = "FRESENCE_SNAPSHOT_LOOP"
WEB_CHECK = ("tools/run/web", "check")
WEB_KIND = "web"
WEB_RED_PREFIX = "web_demo_red "
LANE_TREE_ENV = ("VERIFY_ROOT", "VERIFY_COPY", "FRESENCE_GRADLE_TREE", "FRESENCE_GRADLE_HARNESS")
OUTER_RUN_ONLY = (*LANE_TREE_ENV, "FRESENCE_GRADLE_URGENT", "FRESENCE_BUILD_PARENT", "FRESENCE_BUILD_INFO")
KEYS_FILE = MASTER_DIR / "keys.json"
COSTS_FILE = Path("unsynced") / "check" / "costs.tsv"
KEYS_KEPT = 64
FLAKE_CANDIDATES = MASTER_DIR / "flake-candidates.tsv"
FLAKE_QUARANTINE_COUNT = 1
FLAKY_REVERT_COUNT = 3
HEAVY_UNIT = (":core:test", ":desktopApp:test")
BUILD_WIDE = tuple(f"{folder}/{name}" for folder in ("tools/test", "dev/tools")
                   for name in ("skip-tests.init.gradle", "test_shard.py", "snapshot_store.py"))
WHOLE_TREE_TASKS = ("detekt", ":architecture:test")
SUPERSEDED = 98
COALESCE_SECONDS = 300
TOOL_WORKERS = 4
PARALLEL_TEST_LINES = 800
TEST_WORKERS = 4
PYTEST_PINS = ("pytest==9.2.0", "pytest-xdist==3.9.0")
SHELLCHECK = ("shellcheck", "-x", "-S", "error")
DOC_SUFFIXES = (".md", ".txt")
SHELL_SHEBANG = re.compile(r"#!.*\b(?:ba|da)?sh\b")
DEPENDENCIES = re.compile(r"^# dependencies = \[.+\]", re.M)
FAILED_NAME = re.compile(r"^(?:FAILED (\S+)|(?:FAIL|ERROR): (\S+ \([^)]*\))|In (\S+ line \d+):)", re.M)
OWNER_SECONDS = 2 * 3600
RECHECK_HOURS_ENV = "FRESENCE_RED_RECHECK_HOURS"
RECHECK_HOURS = 6
AUTOACT_ENV = "FRESENCE_QUEUE_AUTOACT"
AUTOACT_OFF = ("0", "", "false", "off", "no")
FLAKY_DAYS = 7
SUBMIT_DIR = Path("unsynced") / "check" / "submit"
SUBMIT_ID = re.compile(r"^\d{8}T\d{6}Z-[0-9a-f]+-\d+$")
GH_TIMEOUT_SECONDS = 30
LOOP_SUBJECTS = ("test(snapshot): goldens of", "revert:", "test: quarantine")
NIGHTLY_HEADER = "# Tests the landing queue moved out of the full and scoped sets (-PnightlyTests=skip), run in `tools/test/verify --nightly`. One \"Class.method\" or \"Class\" per line.\n"


def log(text):
    print(f"tools/test/verify: train: {text}", file=sys.stderr, flush=True)


def master_log(text):
    print(f"tools/test/verify: master: {text}", file=sys.stderr, flush=True)


def gh(*args):
    try:
        return subprocess.run(["gh", *args], capture_output=True, text=True, stdin=subprocess.DEVNULL, timeout=GH_TIMEOUT_SECONDS)
    except (OSError, subprocess.SubprocessError) as error:
        return subprocess.CompletedProcess(["gh", *args], 1, "", str(error))


def sources_repo(main):
    """Where the queue files its issues: the remote `gh repo set-default` chose, else origin; without one gh refuses the placeholder instead of picking another remote."""
    chosen = re.search(r"^remote\.(\S+)\.gh-resolved base$", git(main, "config", "--get-regexp", r"\.gh-resolved$", check=False).stdout, re.M)
    return git(main, "remote", "get-url", chosen[1] if chosen else "origin", check=False).stdout.strip() or "no-origin-remote"


def autoact_enabled():
    return os.environ.get(AUTOACT_ENV, "1").strip().lower() not in AUTOACT_OFF


def git(cwd, *args, check=True, timeout=None, env=None):
    done = subprocess.run(["git", "-C", str(cwd), *args], capture_output=True, text=True, stdin=subprocess.DEVNULL,
                          env={**os.environ, **NO_PROMPTS, **(env or {})}, timeout=timeout)
    if check and done.returncode:
        raise RuntimeError(f"git {' '.join(args)} in {cwd}: {(done.stderr or done.stdout).strip()}")
    return done


def rev(cwd, name="HEAD"):
    return git(cwd, "rev-parse", name).stdout.strip()


def main_checkout(root):
    common = git(root, "rev-parse", "--path-format=absolute", "--git-common-dir").stdout.strip()
    return Path(common).parent


def pid_start(pid):
    try:
        stat = Path(f"/proc/{pid}/stat").read_text()
    except OSError:
        return None
    fields = stat[stat.rindex(")") + 2:].split()
    return None if fields[0] == "Z" else fields[19]


def process_alive(entry):
    return pid_start(entry["pid"]) == entry["start"]


def stop_group(pgid):
    if not pgid:
        return
    with contextlib.suppress(ProcessLookupError, PermissionError):
        os.killpg(pgid, signal.SIGTERM)
        for _ in range(100):
            time.sleep(0.1)
            os.killpg(pgid, 0)
        os.killpg(pgid, signal.SIGKILL)


def try_flock(handle):
    try:
        fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        return False
    return True


def flock_within(handle, seconds):
    deadline = time.monotonic() + seconds
    while not try_flock(handle):
        if time.monotonic() >= deadline:
            return False
        time.sleep(0.1)
    return True


def flock_holder(path):
    """The pid /proc/locks names for the flock on path; None when it is free or unreadable. /proc/locks names the superblock's device,
    which differs from st_dev on btrfs, so only the inode is matched."""
    try:
        inode = os.stat(path).st_ino
        lines = Path("/proc/locks").read_text().splitlines()
    except OSError:
        return None
    for line in lines:
        fields = line.split()
        if len(fields) >= 6 and fields[1] == "FLOCK" and fields[5].endswith(f":{inode}"):
            return int(fields[4])
    return None


def is_master_loop(pid):
    try:
        args = Path(f"/proc/{pid}/cmdline").read_bytes().decode(errors="replace").split("\0")
    except OSError:
        return False
    at = next((i for i, arg in enumerate(args) if arg.endswith("train.py")), None)
    return at is not None and args[at + 1:at + 2] == ["master"] and "--act-red-deadline" not in args


def stop_holder(pid, pgid=None):
    """SIGTERM to the holder and the process group of its set, SIGKILL after TAKEOVER_SECONDS."""
    start = pid_start(pid)
    stop_group(pgid)
    with contextlib.suppress(ProcessLookupError, PermissionError):
        os.kill(pid, signal.SIGTERM)
        deadline = time.monotonic() + TAKEOVER_SECONDS
        while start and pid_start(pid) == start and time.monotonic() < deadline:
            time.sleep(0.1)
        if start and pid_start(pid) == start:
            os.kill(pid, signal.SIGKILL)


def stop_train(train):
    for pgid in dict.fromkeys([(train or {}).get("pgid"), *(train or {}).get("pgids", ())]):
        stop_group(pgid)


def stop_child_group(proc):
    with contextlib.suppress(ProcessLookupError, PermissionError):
        os.killpg(proc.pid, signal.SIGTERM)
    try:
        proc.wait(timeout=10)
    except subprocess.TimeoutExpired:
        with contextlib.suppress(ProcessLookupError, PermissionError):
            os.killpg(proc.pid, signal.SIGKILL)
        proc.wait()


def status_paths(main):
    """Every path with an uncommitted change in the checkout, untracked files and both sides of a rename included."""
    parts = git(main, "status", "--porcelain=v1", "-z", "-uall").stdout.split("\0")
    paths, i = set(), 0
    while i < len(parts):
        if parts[i]:
            paths.add(parts[i][3:])
            if parts[i][0] in "RC":
                i += 1
                paths.add(parts[i])
        i += 1
    return paths


def test_class(failure):
    return failure.name.split(" > ")[0].split("$")[0]


def by_class(failure):
    return failure.kind == "test" and bool(verify_stamps.TEST_TASK.search(failure.task))


def rerun_task(failure, root):
    """The task that runs the failure again, None when no task names it."""
    if failure.kind == "go":
        return "go"
    if by_class(failure) and failure.task == ":desktopApp:test" and verify_stamps.declares_snapshot(root, test_class(failure)):
        return ":desktopApp:verifyRoborazziJvm"
    return failure.task or None


def tasks_of(found, root):
    """Task -> test classes that failed in it, None for a task that failed as a whole ("go" for the Go checks)."""
    tasks = {}
    for f in found:
        task = rerun_task(f, root)
        if not task:
            continue
        if by_class(f):
            if tasks.get(task, set()) is not None:
                tasks.setdefault(task, set()).add(test_class(f))
        else:
            tasks[task] = None
    return tasks


def failing_tasks(log_text, root):
    return tasks_of(build_digest.failures(log_text)[0], root)


def judged(stamp_log, judged_log, root):
    def tasks(path):
        return failing_tasks(Path(path).read_text(errors="replace"), root) if path and Path(path).exists() else {}
    new, old = tasks(stamp_log), tasks(judged_log)
    return bool(new) and all(t in old and (old[t] is None or (classes is not None and set(classes) <= set(old[t])))
                             for t, classes in new.items())


def rerun_args(tasks):
    out = []
    for task, classes in tasks.items():
        out.append(task)
        for name in sorted(classes or ()):
            out += ["--tests", f"*.{name}*"]
    return out


def held_task(entry):
    return entry.get("task") or build_digest.recorded_check(entry).split(" ")[0]


def held_class(entry):
    """The simple name of the test class a red entry holds, None for an entry of a whole task."""
    if entry.get("kind") != "test":
        return None
    name = entry.get("class") or build_digest.recorded_check(entry).partition(" ")[2]
    return next((part for part in name.split("$")[0].split(".") if part[:1].isupper()), None)


def ratchet_line(subject, old, new, rule):
    return f"{subject} {old if old is not None else 'none'} -> {new} s ({rule})"


def fails_entry(failure, entry):
    name = held_class(entry)
    if name:
        return by_class(failure) and failure.task == held_task(entry) and test_class(failure).rsplit(".", 1)[-1] == name
    return bool(failure.task) and failure.task == held_task(entry)


def rank_by_touch(commits, verdict):
    """A red entry's "commits", the touching ones first; "touches" is True when a file of the commit is, False when none can be, else None."""
    ranked = []
    for sha, subject, files in commits:
        verdicts = [verdict(path) for path in files]
        ranked.append({"sha": sha, "subject": subject, "touches": True if True in verdicts else None if None in verdicts else False})
    return [c for c in ranked if c["touches"]] + [c for c in ranked if not c["touches"]]


def rerun_of(entries, root):
    """Task -> classes (None: the whole task) that run the entries again."""
    tasks = {}
    for entry in entries:
        name = held_class(entry)
        found = entry.get("rerun") or (tasks_of([build_digest.Failure("test", held_task(entry), f"{name} > -")], root) if name
                                       else {held_task(entry): None})
        for task, classes in found.items():
            tasks[task] = None if classes is None or tasks.get(task, ()) is None else sorted({*tasks.get(task, ()), *classes})
    return tasks


def declares_class(repo, commit, name):
    pattern = rf"(class|object)[[:space:]]+{re.escape(name)}([^[:alnum:]_]|$)"
    return git(repo, "grep", "-q", "-E", pattern, commit, "--", "*.kt", "*.java", check=False).returncode == 0


NOT_A_METHOD = ("", "classMethod", "initializationError", "executionError")


def lost_method(repo, commit, entry):
    """The class of the entry is still declared and no source of its module declares the failed method."""
    name = held_class(entry)
    parts = build_digest.renamed_task(held_task(entry)).split(":")
    module = verify_scope.MODULE_DIRS.get(parts[1]) if len(parts) > 2 else None
    if not name or not module:
        return False
    case = build_digest.recorded_check(entry).partition(" ")[2]
    method = re.sub(r"\[.*$|\(\)$", "", case).rpartition(".")[2]
    if method in NOT_A_METHOD or method.split("$")[-1] == name or not declares_class(repo, commit, name):
        return False
    literal = re.sub(r"([.^$*+?()|{}\[\]\\])", r"\\\1", method)
    pattern = rf"(fun|void)[[:space:]]+`?{literal}`?[[:space:]]*\("
    return git(repo, "grep", "-q", "-E", pattern, commit, "--", f"{module}/*.kt", f"{module}/*.java", check=False).returncode != 0


def describe(tasks):
    return ", ".join(task if not classes else f"{task} ({', '.join(sorted(classes))})" for task, classes in tasks.items())


def train_tree_env():
    """The leader runs under `tools/test/verify --train`, whose VERIFY_ROOT would make a child tools/test/verify check the leader's tree, not the train's;
    a lane's FRESENCE_GRADLE_TREE would make the train's tools/build/gradle refuse its own worktree."""
    return {k: v for k, v in os.environ.items() if k not in LANE_TREE_ENV}


def in_tree(command, tree):
    old = PATHS_BEFORE_TOOLS.get(command[0])
    return [old, *command[1:]] if old and not (Path(tree) / command[0]).exists() else list(command)


def run_verify(command, cwd, env, out_path, on_start, stop=None):
    """Runs the set in its own process group; returns (exit status, the log path the summary line names or None).
    A stop that answers true stops the set: SUPERSEDED, its stamp stays."""
    out_path.parent.mkdir(parents=True, exist_ok=True)
    with out_path.open("w") as out:
        proc = subprocess.Popen(in_tree(command, cwd),cwd=cwd, env=env, stdout=out, stderr=subprocess.STDOUT, start_new_session=True)
        try:
            on_start(proc.pid)
            while True:
                try:
                    status = proc.wait(timeout=POLL_SECONDS)
                    break
                except subprocess.TimeoutExpired:
                    if stop and stop():
                        stop_child_group(proc)
                        status = SUPERSEDED
                        break
        finally:
            if proc.poll() is None:
                stop_child_group(proc)
    tail = out_path.read_text(errors="replace").splitlines()[-40:]
    found = [m[1] for line in tail if (m := LOG_PATH.search(line))]
    return status, found[-1] if found else None


def task_reached(task, reached):
    if reached is verify_stamps.EVERYTHING:
        return True
    if task in WHOLE_TREE_TASKS:
        return bool(reached - {"go"})
    return verify_stamps.reaches(task, reached)


def input_keys(repo, commit, tasks):
    """Task -> sha256 over the paths and blobs at commit that reach it (verify_stamps.reach: the module, the modules it depends on,
    build logic, BUILD_WIDE and unknown paths for all). A task key decides which tasks of a set run; inside :screens:jvmTest tools/build/gradle answers each
    class from the per-class result store (impact_map.py answer), whose keys reach finer than this one."""
    hashes = {task: hashlib.sha256() for task in tasks}
    for line in git(repo, "ls-tree", "-r", "--full-tree", commit).stdout.splitlines():
        meta, path = line.split("\t", 1)
        reached = verify_stamps.EVERYTHING if path in BUILD_WIDE else verify_stamps.reach(path)
        for task in tasks:
            if task_reached(task, reached):
                hashes[task].update(f"{path} {meta.split()[2]}\n".encode())
    return {task: h.hexdigest() for task, h in hashes.items()}


@contextlib.contextmanager
def key_store(main):
    path = Path(main) / KEYS_FILE
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.with_suffix(".lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        store = read_json(path) or {}
        yield store
        write_json(path, store)


def plan_set(main, commit, tasks):
    """(input keys, the tasks whose key has no recorded verdict): the delta a cycle or a train runs."""
    keys = input_keys(main, commit, tasks)
    store = read_json(Path(main) / KEYS_FILE) or {}
    return keys, [task for task in tasks if keys[task] not in store.get(task, {})]


def record_verdicts(main, keys, results, tree, now):
    with key_store(main) as store:
        for task, result in results.items():
            if task not in keys:
                continue
            known = store.setdefault(task, {})
            known[keys[task]] = {"result": result, "tree": tree, "time": now}
            for old in sorted(known, key=lambda k: known[k]["time"])[:-KEYS_KEPT]:
                del known[old]


def task_results(stamp_log, tasks, status):
    """Task -> "pass" or "fail" from the run's stamp; a passed run without one passes every task."""
    stamp = read_json(Path(stamp_log).with_suffix(".json")) if stamp_log else None
    found = (stamp or {}).get("results") or {}
    if found:
        return {task: found[task] for task in tasks if found.get(task) in ("pass", "fail")}
    return {task: "pass" for task in tasks} if status == LANDED else {}


def unreusable(stamp_log):
    """A red set whose failures passed at master is no final verdict: tools/test/verify must not reuse it for the same tree."""
    path = Path(stamp_log).with_suffix(".json") if stamp_log else None
    stamp = read_json(path) if path else None
    if stamp:
        stamp["reusable"] = False
        write_json(path, stamp)


def nightly_class(line):
    return line.strip().split(" ")[0].split(".")[0]


def nightly_list(module):
    return f"{verify_scope.MODULE_DIRS[module]}/nightly-tests.txt"


def add_flake_candidates(main, tasks, tip, now, why=""):
    path = Path(main) / FLAKE_CANDIDATES
    path.parent.mkdir(parents=True, exist_ok=True)
    known = {tuple(row.split("\t")[1:4]) for row in path.read_text().splitlines()} if path.exists() else set()
    why = " ".join(why.split())
    with path.open("a") as out:
        for task, classes in tasks.items():
            for name in sorted(classes or ("-",)):
                if (tip, task, name) not in known:
                    known.add((tip, task, name))
                    out.write(f"{int(now)}\t{tip}\t{task}\t{name}\t{why}\n")


def full_tasks(main, tree):
    """The check list of master's last full run; None, so the tree's own full set runs, when it names modules the tree renamed."""
    tasks = (read_json(Path(main) / MASTER_DIR / "state.json") or {}).get("full_checks")
    if tasks and ":ui:jvmTest" in tasks and (Path(tree) / "client" / "gradlew").is_file():
        return None
    return tasks


def delta_units(delta):
    """[the other tasks, the heavy unit tests] when :screens:jvmTest shards next to :core:test or :desktopApp:test, else None: shard 1 rides
    with the other tasks of its tools/test/verify run and would carry the heavy ones on top of its class share."""
    heavy = [task for task in delta if task in HEAVY_UNIT]
    rest = [task for task in delta if task not in HEAVY_UNIT]
    return [rest, heavy] if heavy and ":screens:jvmTest" in rest else None


def delta_command(full, tasks, skip=()):
    return [*(arg for arg in full if arg != "--full"), "--", "-PnightlyTests=skip", *([f"-PskipTests={','.join(skip)}"] if skip else []), *tasks]


def dev_only(paths):
    """A head whose every changed path is a harness path no gradle check reads: it takes the tools lane."""
    clean = [posixpath.normpath(path) for path in paths]
    return bool(clean) and all(path.startswith(("tools/", "dev/")) and verify_stamps.reach(path) == set() for path in clean)


def changed_paths(repo, head, base="master"):
    done = git(repo, "diff", "--name-only", "--no-renames", "-z", f"{base}...{head}", check=False)
    return [path for path in done.stdout.split("\0") if path] if done.returncode == 0 else []


def names_module(text, stems):
    pattern = "|".join(map(re.escape, stems))
    return re.search(rf"^\s*(?:import|from)\s+(?:{pattern})\b|\b(?:{pattern})\.py\b|[\"'](?:{pattern})[\"']", text, re.M) is not None


def reaching_tests(path, sources, suite):
    """The test files that import the module of path (through the modules that import it too) or name a non-python path."""
    if not path.endswith(".py"):
        pattern = f"{re.escape(path)}|[\"']{re.escape(Path(path).name)}[\"']"
        return [test for test in suite if re.search(pattern, sources[test])]
    stems = {Path(path).stem}
    modules = [source for source in sources if source not in suite]
    grew = True
    while grew:
        grew = False
        for module in modules:
            stem = Path(module).stem
            if stem not in stems and names_module(sources[module], stems):
                stems.add(stem)
                grew = True
    return [test for test in suite if names_module(sources[test], stems)]


def affected_tests(paths, sources, shell=()):
    """The test files to run for the changed harness paths: those a path reaches, the whole suite as soon as one path reaches none;
    a shell file that no test names has shellcheck as its check."""
    suite = sorted(path for path in sources if path.endswith("_test.py"))
    chosen = set()
    for path in paths:
        if path.endswith(DOC_SUFFIXES) or (path.endswith("_test.py") and path not in sources):
            continue
        found = [path] if path in suite else reaching_tests(path, sources, suite)
        if not found and path in shell:
            continue
        if not found:
            return suite
        chosen.update(found)
    return sorted(chosen)


def shell_files(root, paths):
    found = []
    for path in paths:
        file = Path(root) / path
        if file.is_file() and (path.endswith(".sh") or SHELL_SHEBANG.match(file.read_text(errors="replace").split("\n", 1)[0])):
            found.append(path)
    return found


@functools.lru_cache(maxsize=None)
def uv_offline_flags():
    probe = ["uv", "run", "--quiet", "--no-project", "--offline", *(arg for pin in PYTEST_PINS for arg in ("--with", pin)), "python", "-c", "pass"]
    try:
        return ["--offline"] if subprocess.run(probe, capture_output=True, timeout=60).returncode == 0 else []
    except (OSError, subprocess.TimeoutExpired):
        return []


def test_command(path, text):
    if DEPENDENCIES.search(text):
        return ["uv", "run", "--quiet", path]
    if text.count("\n") >= PARALLEL_TEST_LINES:
        pins = [arg for pin in PYTEST_PINS for arg in ("--with", pin)]
        return ["uv", "run", "--quiet", "--no-project", *uv_offline_flags(), *pins, "python", "-m", "pytest", "-q", "-p", "no:cacheprovider",
                "-n", str(TEST_WORKERS), "--dist", "load", "-rf", "--tb=short", path]
    return ["python3", "-m", "pytest", "-q", "-p", "no:cacheprovider", "-rf", "--tb=short", path]


def tool_commands(root, paths):
    sources = {path: (Path(root) / path).read_text(errors="replace") for path in git(root, "ls-files", "tools", "dev").stdout.split() if path.endswith(".py")}
    shell = shell_files(root, paths)
    return [*([[*SHELLCHECK, *shell]] if shell else []), *(test_command(test, sources[test]) for test in affected_tests(paths, sources, shell))]


def failed_names(text, limit=5):
    names = [next(group for group in found if group) for found in FAILED_NAME.findall(text)]
    return ", ".join(names[:limit]) + (f" and {len(names) - limit} more" if len(names) > limit else "")


def tools_status(statuses):
    odd = [status for status in statuses if status in (SLEPT, TIMED_OUT, SUPERSEDED) or status >= 128]
    return odd[0] if odd else RED if any(statuses) else LANDED


class Queue:
    def __init__(self, qdir, main, idle_window=IDLE_WINDOW_SECONDS, poll=POLL_SECONDS, command=("tools/test/verify", "--full"), clock=time.time,
                 sleep=time.sleep, alive=process_alive, run=None, record=("tools/test/verify", "--record-impact"), again=("tools/test/verify", "--"),
                 presubmit=("tools/test/verify",)):
        self.dir, self.main, self.idle_window, self.poll, self.command = Path(qdir), Path(main), idle_window, poll, list(command)
        self.clock, self.sleep, self.alive, self.record, self.presubmit = clock, sleep, alive, list(record), list(presubmit)
        self.again, self.reruns, self.unit_logs, self.cut_short = list(again), itertools.count(1), {}, {}
        self.run = run or self.run_default
        self.dir.mkdir(parents=True, exist_ok=True)

    @contextlib.contextmanager
    def locked(self):
        with (self.dir / "lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            path = self.dir / "state.json"
            state = json.loads(path.read_text()) if path.exists() else json.loads(json.dumps(EMPTY))
            yield state
            path.with_name("state.tmp").write_text(json.dumps(state, indent=1))
            os.replace(path.with_name("state.tmp"), path)

    def enqueue(self, worktree, branch, head, pid=None, start=None, presubmit=None, paths=None):
        pid = pid or os.getpid()
        fast = dev_only(changed_paths(self.main, head))
        with self.locked() as s:
            self.collect(s)
            s["seq"] += 1
            eid = str(s["seq"])
            open_windows = [w for w in s["windows"].values() if w["state"] == "open" and not w.get("fast")] if not fast else []
            if open_windows:
                w = max(open_windows, key=lambda w: w["id"])
            else:
                s["wseq"] += 1
                behind = any(o["state"] != "done" for o in s["windows"].values())
                w = {"id": s["wseq"], "opened": self.clock(), "state": "open", "leader": eid, "entries": [], "verdicts": {}, "train": None,
                     "behind": behind, "fast": fast}
                s["windows"][str(w["id"])] = w
            w["entries"].append(eid)
            s["entries"][eid] = {"id": eid, "pid": pid, "start": start or pid_start(pid), "worktree": str(worktree), "branch": branch,
                                 "head": head, "window": w["id"], "arrived": self.clock(), "presubmit": presubmit, "paths": list(paths or ())}
            return eid

    def leave(self, eid):
        with self.locked() as s:
            e = s["entries"].pop(eid, None)
            w = s["windows"].get(str(e["window"])) if e else None
            if not w:
                return
            w["entries"] = [i for i in w["entries"] if i != eid]
            if w["leader"] == eid and w["state"] == "open":
                w["leader"] = None
            if not w["entries"]:
                self.drop_window(s, w)

    def drop_window(self, s, w):
        stop_train(w.get("train"))
        s["windows"].pop(str(w["id"]), None)

    def collect(self, s):
        """Entries whose process is gone are dropped; a window nobody waits for goes with its stray train."""
        for eid, e in list(s["entries"].items()):
            if not self.alive(e):
                del s["entries"][eid]
                w = s["windows"].get(str(e["window"]))
                if w:
                    w["entries"] = [i for i in w["entries"] if i != eid]
        for w in list(s["windows"].values()):
            if not w["entries"]:
                self.drop_window(s, w)

    def wait(self, eid, report=log):
        last, said = None, 0
        try:
            while True:
                kind, value = self.step(eid)
                if kind == "verdict":
                    return value
                if value != last or self.clock() - said >= REPORT_SECONDS:
                    report(value)
                    last, said = value, self.clock()
                self.sleep(self.poll)
        finally:
            self.leave(eid)

    def step(self, eid):
        """One poll of an entry: ("verdict", dict) once there is one, else ("wait", status text). The leader whose time has come runs the set here."""
        with self.locked() as s:
            self.collect(s)
            e = s["entries"].get(eid)
            if not e:
                return "verdict", {"exit": BROKEN, "message": "the entry is gone from the queue: enqueue again"}
            w = s["windows"][str(e["window"])]
            verdict = w["verdicts"].get(eid)
            if verdict:
                self.consume(s, w, eid)
                return "verdict", verdict
            if w["state"] == "done":
                return "verdict", {"exit": BROKEN, "message": "the window ended without a verdict for this entry: enqueue again"}
            leader = s["entries"].get(w["leader"])
            if w["leader"] != eid and not (leader and self.alive(leader)):
                log(f"window {w['id']}: the leader process is gone, taking over")
                if w["state"] == "running":
                    stop_train(w["train"])
                    w["state"] = "open"
                w["leader"] = eid
            if w["leader"] != eid or w["state"] != "open":
                return "wait", self.status_line(s, w)
            waiting = self.clock() < w["opened"] + self.idle_window and not self.lone(s, w) and not w.get("behind") and not w.get("fast")
            if waiting or self.blocking(s, w):
                return "wait", self.status_line(s, w)
            members = [s["entries"][i] for i in w["entries"] if i not in w["verdicts"]]
            if w["train"]:
                stop_train(w["train"])
            w["state"] = "running"
            w["train"] = {**self.new_train(s), "leader": e["branch"], "fast": bool(w.get("fast"))}
        try:
            self.execute(w["id"], members)
        except BaseException:
            with self.locked() as s:
                current = s["windows"].get(str(w["id"]))
                if current and current["state"] == "running":
                    stop_train(current["train"])
                    current.update(state="open", leader=None, train=None)
            raise
        return self.step(eid)

    def consume(self, s, w, eid):
        s["entries"].pop(eid, None)
        w["entries"] = [i for i in w["entries"] if i != eid]
        if not w["entries"]:
            self.drop_window(s, w)

    def blocking(self, s, w):
        """The windows the train tree is busy with: a running one, and for a window that is not fast every unfinished earlier one."""
        return [o["id"] for o in s["windows"].values()
                if o is not w and (o["state"] == "running" or (not w.get("fast") and o["id"] < w["id"] and o["state"] != "done"))]

    def lone(self, s, w):
        return len(w["entries"]) == 1 and all(o is w or o["state"] == "done" for o in s["windows"].values())

    def status_line(self, s, w):
        left = 0 if self.lone(s, w) or w.get("behind") or w.get("fast") else max(0, int(w["opened"] + self.idle_window - self.clock()))
        blocking = self.blocking(s, w)
        timing = f"closes in {-(-left // 60)}m" if left else f"waits for window {min(blocking)}" if blocking else "closing"
        leader = s["entries"].get(w["leader"])
        return f"window {w['id']} {w['state']}, {len(w['entries'])} entries, {timing}, leader pid {leader['pid'] if leader else 'none'}"

    def new_train(self, s):
        s["tseq"] += 1
        return {"n": s["tseq"], "dir": str(self.main / "unsynced" / "wt" / TRAIN), "branch": TRAIN, "pgid": None}

    def place(self, train, target):
        """The persistent train tree on its branch at target; a tree that is gone is made again."""
        wt = Path(train["dir"])
        listed = {line.split(" ", 1)[1] for line in git(self.main, "worktree", "list", "--porcelain").stdout.splitlines() if line.startswith("worktree ")}
        if str(wt) in listed and wt.exists():
            git(wt, "cherry-pick", "--abort", check=False)
            git(wt, "switch", "-q", "-C", TRAIN, "--discard-changes", target)
            return
        git(self.main, "worktree", "prune", check=False)
        if wt.exists():
            subprocess.run(["rm", "-rf", str(wt)], check=False)
        git(self.main, "worktree", "add", "-q", "-B", TRAIN, str(wt), target)

    def drop_stale(self, known):
        """Trees train-<n> of older versions; branches train-<n> on master, or handbacks older than HANDBACK_KEEP_SECONDS that nobody waits for."""
        root = str(self.main / "unsynced" / "wt") + "/"
        for line in git(self.main, "worktree", "list", "--porcelain").stdout.splitlines():
            path = line.split(" ", 1)[1] if line.startswith("worktree ") else ""
            if path.startswith(root) and TRAIN_BRANCH.match(Path(path).name):
                git(self.main, "worktree", "remove", "--force", path, check=False)
                subprocess.run(["rm", "-rf", path], check=False)
        git(self.main, "worktree", "prune", check=False)
        refs = git(self.main, "for-each-ref", "--format=%(refname:short) %(committerdate:unix)", "refs/heads/train-*").stdout.splitlines()
        for name, committed in (line.split() for line in refs):
            if not TRAIN_BRANCH.match(name) or name in known:
                continue
            landed = git(self.main, "merge-base", "--is-ancestor", name, "master", check=False).returncode == 0
            if landed or self.clock() - int(committed) > HANDBACK_KEEP_SECONDS:
                git(self.main, "branch", "-D", name, check=False)

    def reclaim_disk(self):
        try:
            done = tree_gc.reclaim(self.main)
        except (OSError, subprocess.SubprocessError) as error:
            log(f"event=reclaim_failed error={error}")
            return
        if done:
            log(f"event=reclaim entries={len(done)}")

    def publish(self, wid, verdicts):
        with self.locked() as s:
            w = s["windows"].get(str(wid))
            for eid, verdict in verdicts.items():
                if w:
                    w["verdicts"].setdefault(eid, verdict)

    def finish(self, wid, verdicts, requeue=()):
        """Verdicts are set once; the entries of requeue go to the open window after this one, which is due at once."""
        with self.locked() as s:
            w = s["windows"].get(str(wid))
            if not w:
                return
            for eid, verdict in verdicts.items():
                w["verdicts"].setdefault(eid, verdict)
            moved = [i for i in requeue if i in s["entries"]]
            if moved:
                later = [o for o in s["windows"].values() if o["state"] == "open" and o["id"] > w["id"]]
                if later:
                    target = max(later, key=lambda o: o["id"])
                else:
                    s["wseq"] += 1
                    target = {"id": s["wseq"], "opened": w["opened"], "state": "open", "leader": moved[0], "entries": [], "verdicts": {}, "train": None,
                              "behind": True}
                    s["windows"][str(target["id"])] = target
                w["entries"] = [i for i in w["entries"] if i not in moved]
                for eid in moved:
                    target["entries"].append(eid)
                    s["entries"][eid]["window"] = target["id"]
            w["state"] = "done"
            w["train"] = None

    def count_deferral(self, entry):
        with self.locked() as s:
            deferrals = s.setdefault("deferrals", {})
            deferrals[entry["head"]] = deferrals.get(entry["head"], 0) + 1
            return deferrals[entry["head"]]

    def execute(self, wid, members):
        with self.locked() as s:
            train = dict(s["windows"][str(wid)]["train"])
            known = {v["branch"] for w in s["windows"].values() for v in w["verdicts"].values() if v.get("branch")}
        try:
            self.drop_stale(known)
            self.reclaim_disk()
            base = rev(self.main, "master")
            self.place(train, base)
            wt = Path(train["dir"])
            picked, verdicts, deferred = self.cut(wt, base, members)
            self.publish(wid, verdicts)
            if not picked:
                return self.finish(wid, {}, deferred)
            outcome = self.settle(wid, train, wt, base, picked)
            self.finish(wid, outcome["verdicts"], [*deferred, *outcome.get("requeue", ())])
        except Exception as error:
            return self.finish(wid, {e["id"]: {"exit": BROKEN, "message": f"the train broke: {error}"} for e in members})
        if outcome.get("record"):
            self.start_recorder(train)

    def cut(self, wt, base, members):
        """([(entry, commit of the train with its changes in)], verdicts of the members left out, ids of the members that wait for the next train);
        the tree ends at the last commit."""
        verdicts, live, deferred = {}, [], []
        for e in members:
            if git(wt, "merge-base", "--is-ancestor", e["head"], base, check=False).returncode == 0:
                verdicts[e["id"]] = dict(ON_MASTER)
            else:
                live.append(e)
        if live and self.stacked(wt, base, live):
            git(wt, "switch", "-q", "-C", TRAIN, "--discard-changes", live[-1]["head"])
            return [(e, e["head"]) for e in live], verdicts, deferred
        picked = []
        for e in live:
            before = rev(wt)
            if verdict := self.pick(wt, base, e):
                if verdict.pop("only_with_earlier_members", False) and self.count_deferral(e) <= MAX_DEFERRALS:
                    deferred.append(e["id"])
                else:
                    verdicts[e["id"]] = verdict
            elif rev(wt) == before:
                verdicts[e["id"]] = dict(ON_MASTER)
            else:
                picked.append((e, rev(wt)))
        return picked, verdicts, deferred

    def stacked(self, wt, base, members):
        below = base
        for e in members:
            if git(wt, "merge-base", "--is-ancestor", below, e["head"], check=False).returncode:
                return False
            below = e["head"]
        return True

    def pick(self, wt, base, entry):
        commits = git(wt, "rev-list", "--reverse", "--no-merges", f"{base}..{entry['head']}").stdout.split()
        if not commits:
            return None
        if error := signing_error(wt):
            return {"exit": USAGE, "message": error}
        before = rev(wt)
        done = git(wt, "cherry-pick", "--empty=drop", *commits, check=False)
        landed = None
        while done.returncode:
            stopped_at = git(wt, "rev-parse", "-q", "--verify", "CHERRY_PICK_HEAD", check=False).stdout.strip()
            if landed is None:
                landed = landed_patches(wt, base, entry["head"])
            if stopped_at and stopped_at in landed:
                log(f"event=train_pick_skipped_landed_patch branch={entry['branch']} commit={stopped_at[:9]}")
                done = git(wt, "cherry-pick", "--skip", check=False)
            elif stopped_at and (files := merge_listed_files(wt)):
                log(f"event=train_pick_merged_listed_files branch={entry['branch']} commit={stopped_at[:9]} files={','.join(files)}")
                done = continue_pick(wt)
            else:
                break
        if done.returncode == 0:
            return None
        files = git(wt, "diff", "--name-only", "--diff-filter=U", check=False).stdout.split()
        subject = git(wt, "log", "-1", "--format=%h %s", "CHERRY_PICK_HEAD", check=False).stdout.strip()
        git(wt, "cherry-pick", "--abort", check=False)
        if rev(wt) != before:
            raise RuntimeError(f"cherry-pick --abort left {wt} off {before[:9]}")
        if not files:
            return {"exit": BROKEN, "message": f"cherry-pick of {entry['branch']} failed without a conflict: {(done.stderr or done.stdout).strip()}"}
        return {"exit": CONFLICT, "conflicts": files, "only_with_earlier_members": before != base and self.applies_on(wt, base, commits, before),
                "message": f"conflict: rebase on master and enqueue again ({subject}: {', '.join(files)})"}

    def applies_on(self, wt, base, commits, back_to):
        """Whether the commits cherry-pick onto bare master; the tree is put back on the train branch at back_to."""
        git(wt, "switch", "-q", "--detach", "--discard-changes", base)
        clean = git(wt, "cherry-pick", "--empty=drop", *commits, check=False).returncode == 0
        git(wt, "cherry-pick", "--abort", check=False)
        git(wt, "switch", "-q", "-C", TRAIN, "--discard-changes", back_to)
        return clean

    def exec(self, command, wt, wid, out_path, fail_fast=False, fresh=False):
        env = {**train_tree_env(), "FRESENCE_VERIFY_STAMPS": str(self.main / "unsynced" / "check" / "stamps"), "FRESENCE_GRADLE_URGENT": "1",
               "FRESENCE_OFFLOAD_FIRST": "1", "FRESENCE_VERIFY_FAIL_FAST": "1" if fail_fast else "0"}
        if fresh:
            command, env["FRESENCE_RESULT_STORE"] = [command[0], "--no-reuse", *command[1:]], "on"

        def on_start(pgid):
            with self.locked() as s:
                if str(wid) in s["windows"] and s["windows"][str(wid)]["train"]:
                    train = s["windows"][str(wid)]["train"]
                    train["pgid"] = pgid
                    train["pgids"] = [*train.get("pgids", ()), pgid]

        result = self.run(command, wt, env, out_path, on_start)
        if result[0] == 75:
            log("machine slept during verification, rerunning once")
            result = self.run(command, wt, env, out_path.with_suffix(".retry.log"), on_start)
        return result

    def log_path(self, train, suffix=""):
        return self.main / "unsynced" / "check" / "train" / f"train-{train['n']}{suffix}.log"

    def rerun(self, wid, train, wt, tasks, where):
        """(status, stamp log) of the failing tasks run again at the tree's head."""
        out_path = self.log_path(train, f"-rerun-{next(self.reruns)}")
        log(f"train {train['n']}: rerunning {describe(tasks)} {where}")
        return self.exec(self.again + rerun_args(tasks), wt, wid, out_path)

    def record_master_red(self, train, wt, base, rerun_log):
        """The failures the rerun at master's base reproduced go to the red master record the way a red cycle of the master loop puts them,
        so the next set of the same members is sorted against them (tools/test/verify exit 4) and lands. Returns the count of new entries."""
        failures = read_failures(rerun_log)
        if not failures:
            return 0
        loop = MasterLoop(self.main, queue=self.dir, clock=self.clock)
        return len(loop.open_red(base, loop.state().get("checked"), failures, [rerun_log], root=wt, recorded_by=f"the landing queue (train {train['n']})"))

    def check(self, train, wid, wt, out_path, base, members):
        """(status, log) of the members at the tree's head: a member whose own presubmit passed is landed without a run on the rebased
        tree; the others run the scoped set of their paths there, or the delta for an entry with no paths (--train)."""
        if train.get("fast"):
            return self.check_tools(wid, wt, out_path, base)
        unchecked = [e for e in members if e.get("presubmit") != "green"]
        if not unchecked:
            log(f"event=train_presubmit_trusted train={train['n']} at={rev(wt)[:9]} members={len(members)}")
            return LANDED, None
        if all(e.get("paths") for e in unchecked):
            paths = sorted({path for e in unchecked for path in e["paths"]})
            command = [arg for arg in self.command if arg != "--full"] + paths
            log(f"event=train_scoped_set train={train['n']} at={rev(wt)[:9]} members={len(unchecked)} log={out_path}")
            return self.exec(command, wt, wid, out_path)
        return self.check_delta(wid, wt, out_path, base)

    def check_tools(self, wid, wt, out_path, base):
        """(status, log) of the tools lane of a dev-only head: shellcheck of its shell files and the tests its paths reach, each in a process
        of its own, side by side; no gradle set."""
        paths = changed_paths(wt, rev(wt), base)
        commands = tool_commands(wt, paths)
        log(f"tools lane at {rev(wt)[:9]}: {'; '.join(shlex.join(command) for command in commands) or 'nothing to run'}")
        outs = [out_path.with_name(f"{out_path.stem}-tool{i}.log") for i in range(len(commands))]
        if not commands:
            return LANDED, None
        with concurrent.futures.ThreadPoolExecutor(min(TOOL_WORKERS, len(commands))) as pool:
            done = list(pool.map(lambda job: self.exec(job[0], wt, wid, job[1]), zip(commands, outs)))
        out_path.write_text("".join(f"$ {shlex.join(command)}\n{out.read_text(errors='replace')}\n" for command, out in zip(commands, outs)))
        return tools_status([status for status, _ in done]), str(out_path)

    def red_tools(self, train, tip, stamp_log, common):
        names = failed_names(Path(stamp_log).read_text(errors="replace"))
        return {"exit": RED, "message": f"red at {tip[:9]} (train {train['n']}): {names or 'a check of the tools lane failed'}; log {stamp_log}", **common}

    def check_delta(self, wid, wt, out_path, base):
        """(status, stamp log) of the delta at the tree's head: the tasks whose input key moved against master and has no verdict;
        the passes are recorded, of a red set too. A set the kernel killed at its memory cap runs once more, once its units are done.
        The set is fail-fast: a red one stopped each failing test task at its first red, so it is marked cut short for land_members."""
        status, stamp_log = self.run_delta(wid, wt, out_path, base, fail_fast=True)
        if status not in (LANDED, RED, MASTER_RED) and oom_killed(stamp_log):
            log(f"event=train_set_requeued reason=oom_kill attempt=1 status={status} log={stamp_log}")
            status, stamp_log = self.run_delta(wid, wt, out_path.with_name(f"{out_path.stem}-requeued.log"), base, fail_fast=True)
        self.cut_short[wid] = stamp_log if status in (RED, MASTER_RED) else None
        return status, stamp_log

    def complete(self, wid, train, wt, base, sha):
        """(status, stamp log) of the delta at sha run without fail-fast and without a stamp answering it: the classes the cut-short set did not
        reach run, the result store answers the ones that ran."""
        self.place(train, sha)
        out_path = self.log_path(train, f"-complete-{next(self.reruns)}")
        log(f"event=train_set_completion train={train['n']} at={sha[:9]} log={out_path}")
        return self.run_delta(wid, wt, out_path, base, fresh=True)

    def run_delta(self, wid, wt, out_path, base, fail_fast=False, fresh=False):
        tip, tasks = rev(wt), full_tasks(self.main, wt)
        keys, delta = plan_set(self.main, tip, tasks) if tasks else ({}, tasks)
        if delta:
            at_base = input_keys(self.main, base, delta)
            delta = [task for task in delta if keys[task] != at_base[task]]
        if delta == []:
            log(f"no input of a check moved at {tip[:9]} against master or without a verdict, nothing to run")
            return LANDED, None
        units = delta_units(delta) if tasks else None
        if not units:
            command = self.command if not tasks or delta == tasks else delta_command(self.command, delta)
            status, stamp_log = self.exec(command, wt, wid, out_path, fail_fast, fresh)
            if keys and status in (LANDED, MASTER_RED, RED):
                passed = {task: result for task, result in task_results(stamp_log, delta, status).items() if result == "pass"}
                record_verdicts(self.main, keys, passed, rev(wt, "HEAD^{tree}"), self.clock())
            return status, stamp_log
        outs = [out_path, *(out_path.with_name(f"{out_path.stem}-unit{i}.log") for i in range(1, len(units)))]
        log(f"the delta runs as {len(units)} units: {'; '.join(' '.join(unit) for unit in units)}")
        with concurrent.futures.ThreadPoolExecutor(len(units)) as pool:
            done = list(pool.map(lambda args: self.exec(delta_command(self.command, args[0]), wt, wid, args[1], fail_fast, fresh), zip(units, outs)))
        tree = rev(wt, "HEAD^{tree}")
        for unit, (status, stamp_log) in zip(units, done):
            if keys and status in (LANDED, MASTER_RED, RED):
                passed = {task: result for task, result in task_results(stamp_log, unit, status).items() if result == "pass"}
                record_verdicts(self.main, keys, passed, tree, self.clock())
        return self.merge_units(done, out_path)

    def merge_units(self, done, out_path):
        statuses = [status for status, _ in done]
        odd = [unit for unit in done if unit[0] not in (LANDED, RED, MASTER_RED)]
        if odd:
            return odd[0]
        status = RED if RED in statuses else MASTER_RED if MASTER_RED in statuses else LANDED
        red = [stamp_log for unit_status, stamp_log in done if stamp_log and unit_status in (RED, MASTER_RED)]
        if len(red) < 2:
            return status, (red or [stamp_log for _, stamp_log in done if stamp_log] or [None])[0]
        merged = out_path.with_name(f"{out_path.stem}-merged.log")
        merged.write_text("\n".join(Path(path).read_text(errors="replace") for path in red))
        self.unit_logs[str(merged)] = red
        return status, str(merged)

    def unreusable(self, stamp_log):
        for path in self.unit_logs.get(str(stamp_log), [stamp_log]):
            unreusable(path)

    def settle(self, wid, train, wt, base, picked):
        """{"verdicts", "requeue", "record"} of the delta on the train tip."""
        tip = rev(wt)
        log(f"train {train['n']}: {len(picked)} branches ({', '.join(e['branch'] for e, _ in picked)}), one set in {wt}")
        out_path = self.log_path(train)
        status, stamp_log = self.check(train, wid, wt, out_path, base, [e for e, _ in picked])
        common = {"train": tip, "branch": train["branch"], "log": stamp_log or str(out_path), "leader": train["leader"]}
        if status == 0:
            return self.land_members(wid, train, wt, base, picked, tip, common)
        if status == MASTER_RED:
            return self.land_members(wid, train, wt, base, picked, tip, common, "; every failure of its set is in the red master record")
        if status == RED and train.get("fast"):
            verdict = self.red_tools(train, tip, stamp_log, common)
            return {"verdicts": {e["id"]: verdict for e, _ in picked}}
        if status == RED:
            return self.localize(wid, train, wt, base, picked, tip, stamp_log, common)
        return self.stopped(status, [e for e, _ in picked], train, tip, common)

    def stopped(self, status, entries, train, tip, common):
        where = f"train {train['n']} at {tip[:9]}"
        if status == TIMED_OUT:
            message = f"{where}: the set hit its time limit, nothing is verified"
        elif status == 75:
            message = f"{where}: machine slept again on retry, no verdict; rerun"
        elif oom_killed(common["log"]):
            message = f"{where}: the kernel killed the build at its memory cap (oom-kill, exit {status}), nothing landed; tools/test/verify --submit again"
        else:
            message = f"{where}: the set ended with exit {status}, nothing landed"
        verdict = {"exit": status if status in (75, TIMED_OUT) else BROKEN, "message": message, **common}
        return {"verdicts": {e["id"]: verdict for e in entries}}

    def land_members(self, wid, train, wt, base, picked, sha, common, note=""):
        """A cut-short set lands only after its completion at sha holds no new red; a red completion is localized like a red set."""
        entries = [e for e, _ in picked]
        cut_log = self.cut_short.pop(wid, None)
        if cut_log:
            status, stamp_log = self.complete(wid, train, wt, base, sha)
            if status == RED and not judged(stamp_log, cut_log, wt):
                log(f"event=train_completion_red train={train['n']} at={sha[:9]} members={len(entries)} log={stamp_log}")
                return self.localize(wid, train, wt, base, picked, sha, stamp_log, {**common, "log": stamp_log or common["log"]})
            if status not in (LANDED, MASTER_RED, RED):
                return self.stopped(status, entries, train, sha, common)
        landed, why = self.land(sha)
        if landed:
            return self.landed(train, entries, sha, common, note)
        if why.startswith("master moved"):
            return self.rebase(wid, train, wt, base, entries, common)
        return self.handback(train, entries, sha, why, common)

    def landed(self, train, entries, sha, common, note=""):
        names = ", ".join(e["branch"] for e in entries)
        message = f"landed in {sha[:9]} (train {train['n']}, {len(entries)} branches: {names}){note}"
        verdict = {"exit": LANDED, "message": message, **{**common, "train": sha}}
        record = self.impact_old()
        if record:
            self.place(train, sha)
        return {"verdicts": {e["id"]: verdict for e in entries}, "record": record}

    def handback(self, train, entries, sha, why, common):
        branch = f"train-{train['n']}"
        git(self.main, "branch", "-f", branch, sha)
        names = ", ".join(e["branch"] for e in entries)
        message = (f"green at {sha[:9]} (branch {branch}, {len(entries)} branches: {names}), {why}: the session of {common['leader']} (the train's leader) "
                   f"fast-forwards (merge skill, step 4): git merge --ff-only {branch}; the others check `git merge-base --is-ancestor {sha[:9]} master`")
        verdict = {"exit": HANDBACK, "message": message, **{**common, "train": sha, "branch": branch}}
        return {"verdicts": {e["id"]: verdict for e in entries}}

    def rebase(self, wid, train, wt, base, entries, common, turn=1):
        """Master moved during the set: the members go onto the new master, the delta of the new tip runs, then it lands.
        A master that moves again during that check starts the next round, up to MAX_REBASES."""
        new_base = rev(self.main, "master")
        self.place(train, new_base)
        picked, verdicts, deferred = self.cut(wt, new_base, entries)
        if not picked:
            return {"verdicts": verdicts, "requeue": deferred}
        tip = rev(wt)
        log(f"train {train['n']}: master moved to {new_base[:9]}, rebased onto it, checking the delta at {tip[:9]}")
        common = {**common, "train": tip}
        out_path = self.log_path(train, "-rebased" if turn == 1 else f"-rebased-{turn}")
        status, stamp_log = self.check(train, wid, wt, out_path, new_base, [e for e, _ in picked])
        common["log"] = stamp_log or str(out_path)
        names = [e for e, _ in picked]
        if status in (0, MASTER_RED):
            landed, why = self.land(tip)
            note = f"; rebased onto master {new_base[:9]}, checked the delta there"
            if landed:
                outcome = self.landed(train, names, tip, common, note)
            elif why.startswith("master moved") and turn < MAX_REBASES:
                outcome = self.rebase(wid, train, wt, new_base, names, common, turn + 1)
            else:
                outcome = self.handback(train, names, tip, why, common)
        elif status == RED:
            verdict = self.red_tools(train, tip, stamp_log, common) if train.get("fast") else {
                "exit": RED, "message": f"train {train['n']} rebased onto master {new_base[:9]}: the delta failed at {tip[:9]}, nothing landed", **common}
            outcome = {"verdicts": {e["id"]: verdict for e in names}}
        else:
            outcome = self.stopped(status, names, train, tip, common)
        return {**outcome, "verdicts": {**verdicts, **outcome["verdicts"]}, "requeue": [*deferred, *outcome.get("requeue", ())]}

    def localize(self, wid, train, wt, base, picked, tip, stamp_log, common):
        """The failing tasks rerun at master; passed there, the members are halved: a half runs on the members found green so far, a red
        half halves again down to one member, the culprit, and the members left after a culprit run as one group. Every tree whose input
        keys of the failing tasks have a verdict takes it without a run. The green members land in the same pass."""
        entries = [e for e, _ in picked]
        text = Path(stamp_log).read_text(errors="replace") if stamp_log and Path(stamp_log).exists() else ""
        tasks = failing_tasks(text, wt)
        if not tasks:
            verdict = {"exit": RED, "message": f"red at {tip[:9]} (train {train['n']}), the failing tasks are not readable from {stamp_log}: needs a human", **common}
            return {"verdicts": {e["id"]: verdict for e in entries}}
        failed = describe(tasks)
        self.place(train, base)
        status, rerun_log = self.rerun(wid, train, wt, tasks, f"at master {base[:9]}")
        if status == RED:
            recorded = self.record_master_red(train, wt, base, rerun_log)
            self.unreusable(stamp_log)
            red_path = self.main / MASTER_DIR / "red.json"
            log(f"event=queue_master_red train={train['n']} base={base[:9]} tasks={shlex.quote(failed)} recorded={recorded} record={red_path}")
            if self.all_in_record(stamp_log):
                note = f"; every failure of its set also fails at master {base[:9]} and is in the red master record, {recorded} new"
                return self.land_members(wid, train, wt, base, picked, tip, common, note)
            verdict ={"exit": MASTER_RED, "message": f"train {train['n']} at {tip[:9]}: master itself is red, {failed} also fail at its base "
                       f"{base[:9]}; nothing landed, {recorded} new failures went to {red_path}: tools/test/verify --submit again, a set whose "
                       "failures are all in the record lands", **common}
            return {"verdicts": {e["id"]: verdict for e in entries}}
        if status not in (0, MASTER_RED):
            return self.stopped(status, entries, train, tip, common)
        known = {self.tasks_key(base, tasks): LANDED}
        green, green_at, verdicts, requeue = [], base, {}, []
        groups = [(entries, True)]
        while groups:
            group, red_in_set = groups.pop()
            if red_in_set and len(group) > 1:
                built = [(e, None) for e in group]
            else:
                built, apart = self.build(train, wt, base, green_at, group)
                requeue += [e["id"] for e in apart]
                if not built:
                    continue
                at = built[-1][1]
                key = self.tasks_key(at, tasks)
                if key not in known:
                    names = ", ".join(e["branch"] for e, _ in green + built)
                    status = self.rerun(wid, train, wt, tasks, f"at {at[:9]} ({names} on master {base[:9]})")[0]
                    if status not in (0, MASTER_RED, RED):
                        self.unreusable(stamp_log)
                        return self.stopped(status, entries, train, tip, common)
                    known[key] = RED if status == RED else LANDED
                if known[key] != RED:
                    green, green_at = green + built, at
                    continue
            if len(built) == 1:
                bad, at = built[0]
                how = f"fails together with {', '.join(e['branch'] for e, _ in green)}" if green else "fails alone"
                verdicts[bad["id"]] = {"exit": RED, "message": f"red at {at[:9]} (train {train['n']}): {failed} {how}", **common}
                rest = [e for group, _ in reversed(groups) for e in group]
                groups = [(rest, False)] if rest else []
                continue
            half = (len(built) + 1) // 2
            groups += [([e for e, _ in built[half:]], False), ([e for e, _ in built[:half]], False)]
        self.unreusable(stamp_log)
        if requeue:
            log(f"train {train['n']}: {', '.join(e['branch'] for e in entries if e['id'] in requeue)} apply only with a red member, back to the queue")
        if not verdicts and not requeue:
            log(f"train {train['n']}: {failed} passed at master {base[:9]} and on the members, a flake")
            add_flake_candidates(self.main, tasks, tip, self.clock(),
                                 f"train {train['n']}: failed in the set at {tip[:9]}, passed again at master {base[:9]} and on its members")
            note = f"; {failed} failed in the set and passed again at master {base[:9]} and on its members: a flake, listed in {FLAKE_CANDIDATES}"
            return self.land_members(wid, train, wt, base, green, green_at, common, note)
        outcome = {"verdicts": verdicts, "requeue": requeue}
        if green:
            left = ", ".join(e["branch"] for e in entries if e["id"] in verdicts)
            note = f"; {left} left out as red" if left else ""
            landed = self.land_members(wid, train, wt, base, green, green_at, common, note)
            outcome = {**landed, "verdicts": {**landed["verdicts"], **verdicts}, "requeue": [*requeue, *landed.get("requeue", ())]}
        return outcome

    def tasks_key(self, commit, tasks):
        return tuple(sorted(input_keys(self.main, commit, list(tasks)).items()))

    def build(self, train, wt, base, onto, group):
        """([(member, commit)] of the group put onto onto in order, the members that do not apply there); a stack member is taken as it is."""
        self.place(train, onto)
        built, apart = [], []
        for e in group:
            if git(wt, "merge-base", "--is-ancestor", "HEAD", e["head"], check=False).returncode == 0:
                git(wt, "switch", "-q", "-C", TRAIN, "--discard-changes", e["head"])
            elif self.pick(wt, base, e):
                apart.append(e)
                continue
            built.append((e, rev(wt)))
        return built, apart

    def all_in_record(self, stamp_log):
        failures = read_failures(stamp_log)
        record = read_json(self.main / MASTER_DIR / "red.json") or {}
        return bool(failures) and all(any(build_digest.held_by(f, entry) for entry in record.get("entries", [])) for f in failures)

    def land(self, sha):
        return fast_forward(self.main, sha, "the train", "the train was cut", self.sleep)

    def impact_old(self):
        return bool(self.record) and impact_old(self.main, self.clock())

    def start_recorder(self, train):
        out = self.main / "unsynced" / "check" / "train" / f"train-{train['n']}-impact.log"
        return self.record_impact(rev(Path(train["dir"])), out, train_tree_env(), f"train {train['n']}")

    def record_impact(self, head, out, env, label):
        """The maps are recorded in the background from a tree of its own at head, holding no lock of the queue or the master loop, so the
        next cut or cycle leaves it running; one recorder runs at a time for the main checkout: every queue and loop on it, whatever its
        queue directory, shares the tree unsynced/wt/record, so the guard lives beside the tree."""
        guard_dir = self.main / "unsynced" / "check"
        guard_dir.mkdir(parents=True, exist_ok=True)
        with (guard_dir / "recorder.lock").open("a") as guard:
            fcntl.flock(guard, fcntl.LOCK_EX)
            running = running_recorder(self.main)
            if running:
                log(f"{label}: the impact recorder (pid {running}) still runs, no second one")
                return None
            out.parent.mkdir(parents=True, exist_ok=True)
            tree = self.main / "unsynced" / "wt" / "record"
            place_detached(self.main, tree, head)
            with out.open("w") as handle:
                proc = subprocess.Popen(in_tree(self.record, tree), cwd=tree, env=env, stdout=handle, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                                        start_new_session=True)
            recorder_file(self.main).write_text(f"{proc.pid} {pid_start(proc.pid)}\n")
        log(f"{label}: recording the impact map in the background, log {out}")
        return proc

    def run_default(self, command, cwd, env, out_path, on_start):
        return run_verify(command, cwd, env, out_path, on_start)

    def describe_state(self):
        with self.locked() as s:
            self.collect(s)
            lines = []
            for w in sorted(s["windows"].values(), key=lambda w: w["id"]):
                age = int(self.clock() - w["opened"])
                lines.append(f"window {w['id']} {w['state']}, opened {age // 60}m ago, leader entry {w['leader']}"
                             f"{', train ' + w['train']['branch'] if w['train'] else ''}")
                for i in w["entries"]:
                    e = s["entries"][i]
                    lines.append(f"  entry {i} pid {e['pid']} {e['branch']} {e['head'][:9]}{' verdict ' + str(w['verdicts'][i]['exit']) if i in w['verdicts'] else ''}")
            return lines or ["no windows"]


def merge_listed_files(wt):
    """The files of a stopped cherry-pick merged by train_merge when every conflicted file has such a merge, staged; else an empty list."""
    unmerged = git(wt, "diff", "--name-only", "--diff-filter=U", check=False).stdout.split()
    if not unmerged or not all(train_merge.merges(path) for path in unmerged):
        return []
    merged = {}
    for path in unmerged:
        stages = [git(wt, "show", f":{stage}:{path}", check=False) for stage in (1, 2, 3)]
        if any(shown.returncode for shown in stages):
            return []
        text = train_merge.merge_text(path, *(shown.stdout for shown in stages))
        if text is None:
            return []
        merged[path] = text
    for path, text in merged.items():
        (Path(wt) / path).write_text(text)
        git(wt, "add", "--", path)
    return unmerged


def continue_pick(wt):
    if git(wt, "diff", "--cached", "--quiet", check=False).returncode == 0:
        return git(wt, "cherry-pick", "--skip", check=False)
    staged = git(wt, "diff", "--cached", "--name-only", check=False).stdout.split()
    return git(wt, "-c", "core.editor=true", "cherry-pick", "--continue", check=False, env={"COMMIT_PATHS": " ".join(staged)})


def landed_patches(repo, base, head):
    """The commits of base...head on head's side whose patch-id a commit of master's side has: an earlier train cherry-picked them."""
    marked = git(repo, "rev-list", "--cherry-mark", "--right-only", "--no-merges", f"{base}...{head}").stdout.split()
    return {line[1:] for line in marked if line.startswith("=")}


def recorder_file(main):
    return main / "unsynced" / "check" / "recorder.pid"


def running_recorder(main):
    """The pid of the live impact recorder of the main checkout, or None."""
    try:
        pid, start = recorder_file(main).read_text().split()
    except (OSError, ValueError):
        return None
    return int(pid) if pid_start(int(pid)) == start else None


def place_detached(main, wt, head):
    """The worktree wt of the main checkout detached at head; a tree that is gone is made again."""
    listed = {line.split(" ", 1)[1] for line in git(main, "worktree", "list", "--porcelain").stdout.splitlines() if line.startswith("worktree ")}
    if str(wt) in listed and wt.exists():
        git(wt, "checkout", "-q", "-f", "--detach", head)
        git(wt, "clean", "-fdq")
        return
    git(main, "worktree", "prune", check=False)
    if wt.exists():
        subprocess.run(["rm", "-rf", str(wt)], check=False)
    git(main, "worktree", "add", "-q", "--detach", str(wt), head)


def fast_forward(main, sha, what, since, sleep=time.sleep):
    """Fast-forwards master of the main checkout to sha; (True, "") or (False, why not). A foreign edit of a path the fast-forward changes
    is carried over by a three-way merge of its file; one that does not merge cleanly refuses. A merge stopped by another git process's
    index.lock is retried over LOCK_WAITS."""
    head = git(main, "symbolic-ref", "-q", "HEAD", check=False).stdout.strip()
    if head != "refs/heads/master":
        return False, f"the main checkout is on {head.removeprefix('refs/heads/') or 'a detached HEAD'}, not master"
    if git(main, "merge-base", "--is-ancestor", "master", sha, check=False).returncode:
        return False, f"master moved to {rev(main, 'master')[:9]} since {since}"
    base = rev(main, "master")
    changed = set(git(main, "diff", "--name-only", "--no-renames", base, sha).stdout.split("\n")) - {""}
    overlap = sorted(changed & status_paths(main))
    carried = carry_edits(main, base, sha, overlap)
    if carried is None:
        return False, f"foreign edits in the main checkout overlap {what}: {', '.join(overlap[:6])}{' and more' if len(overlap) > 6 else ''}"
    waits = iter(LOCK_WAITS)
    while True:
        if any((main / path).read_bytes() != edited for path, (edited, _, _) in carried.items()):
            return False, f"a foreign edit of a path of {what} changed while it landed"
        for path, (_, _, at_base) in carried.items():
            (main / path).write_bytes(at_base)
        done = git(main, "merge", "--ff-only", sha, check=False)
        landed = not done.returncode
        for path, (edited, merged, _) in carried.items():
            (main / path).write_bytes(merged if landed else edited)
        if landed:
            if carried:
                log(f"event=fast_forward_carried_edits to={sha[:9]} paths={','.join(carried)}")
            return True, ""
        why = (done.stderr or done.stdout).strip()
        wait = next(waits, None)
        if wait is None or "index.lock" not in why:
            return False, f"the fast-forward failed: {why.splitlines()[0]}"
        log(f"event=fast_forward_index_locked to={sha[:9]} retry_in={wait}")
        sleep(wait)


def carry_edits(main, base, sha, paths):
    """{path: (edited, merged, at base)} for the foreign unstaged edits of paths, merged three-way onto sha's version; None when one is
    staged, not a tracked file on both sides, or does not merge cleanly."""
    carried = {}
    for path in paths:
        file = main / path
        if not file.is_file() or file.is_symlink() or git(main, "diff", "--cached", "--quiet", base, "--", path, check=False).returncode:
            return None
        at_base, at_sha = blob(main, base, path), blob(main, sha, path)
        if at_base is None or at_sha is None:
            return None
        edited = file.read_bytes()
        with tempfile.TemporaryDirectory() as tmp:
            sides = [Path(tmp) / name for name in ("edited", "base", "sha")]
            for side, data in zip(sides, (edited, at_base, at_sha)):
                side.write_bytes(data)
            merged = subprocess.run(["git", "merge-file", "-p", *map(str, sides)], capture_output=True, stdin=subprocess.DEVNULL)
        if merged.returncode:
            return None
        carried[path] = (edited, merged.stdout, at_base)
    return carried


def blob(main, commit, path):
    done = subprocess.run(["git", "-C", str(main), "show", f"{commit}:{path}"], capture_output=True, stdin=subprocess.DEVNULL)
    return None if done.returncode else done.stdout


def impact_old(main, now):
    directory = Path(main) / "unsynced" / "impact"
    return any(not any(now - p.stat().st_mtime < IMPACT_MAX_AGE for p in directory.glob(f"{prefix}*.json"))
               for prefix in ("ui-jvmTest-", "desktopApp-roborazzi-"))


def loop_env(main, cycle_id):
    return {**{k: v for k, v in os.environ.items() if k not in OUTER_RUN_ONLY},
            "FRESENCE_VERIFY_STAMPS": str(Path(main) / "unsynced" / "check" / "stamps"), "FRESENCE_GRADLE_LOOP": "1",
            "FRESENCE_OFFLOAD_FIRST": "1", "FRESENCE_VERIFY_PARENT": cycle_id}


def read_json(path):
    try:
        return json.loads(Path(path).read_text())
    except (OSError, ValueError):
        return None


def write_json(path, data):
    tmp = Path(path).with_suffix(".tmp")
    tmp.write_text(json.dumps(data, indent=1))
    os.replace(tmp, path)


def update_red(path, change):
    """change(record or None) -> the record to write, None to delete it, under red.lock: the loop and the queue both write it."""
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.with_suffix(".lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        record = change(read_json(path))
        if record is None:
            path.unlink(missing_ok=True)
        else:
            write_json(path, record)
        return record


def same_entry(a, b):
    return (a.get("check"), a.get("first_red"), a.get("time")) == (b.get("check"), b.get("first_red"), b.get("time"))


def carry_fields(record, done, *fields):
    """The record read now with the fields of the entries worked on since an earlier read."""
    for entry in (record or {}).get("entries", []):
        for worked in done:
            if same_entry(worked, entry):
                entry.update({field: worked[field] for field in fields if field in worked})
    return record


def board_module(main, name):
    """A board module, from the main checkout, else from the checkout of this file; None when neither has it."""
    if name in sys.modules:
        return sys.modules[name]
    for checkout in (Path(main), Path(__file__).resolve().parents[2]):
        for board in (checkout / "tools/merge", checkout / "dev/board"):
            path = board / f"{name}.py"
            if path.exists():
                if str(board) not in sys.path:
                    sys.path.append(str(board))
                # by path: this file's own directory, first on sys.path, holds a module of the same name
                spec = importlib.util.spec_from_file_location(name, path)
                module = sys.modules[name] = importlib.util.module_from_spec(spec)
                spec.loader.exec_module(module)
                return module
    return None


def outside_cause(log_path):
    text = Path(log_path).read_text(errors="replace") if Path(log_path).exists() else ""
    return bool(verify_stamps.OUTSIDE_CAUSES.search(text))


def oom_killed(log_path):
    text = Path(log_path).read_text(errors="replace") if log_path and Path(log_path).exists() else ""
    return bool(OOM_KILLED.search(text))


def killed_for_memory(status, log_path):
    """A red with no outside cause stands: the killed build was retried and the retry gave the verdict."""
    return status != LANDED and oom_killed(log_path) and (status not in (RED, MASTER_RED) or outside_cause(log_path))


def read_failures(log_path):
    if not log_path or not Path(log_path).exists():
        return []
    found = build_digest.failures(Path(log_path).read_text(errors="replace"))[0]
    return list({build_digest.check_name(f): f for f in found}.values())


class MasterLoop:
    def __init__(self, main, command=("tools/test/verify", "--full", "--all"), record=("tools/test/verify", "--record-impact"), run=run_verify,
                 clock=time.time, snapshots=SNAPSHOT_RECORD, snapshot_select=None, again=("tools/test/verify", "--"), queue=None,
                 recheck_hours=RECHECK_HOURS, recheck=False, live=False, hold_seconds=HOLD_SECONDS, sleep=time.sleep, night=False,
                 night_bench=None, web=None):
        self.main, self.command, self.record, self.run_set, self.clock = Path(main), list(command), list(record), run, clock
        self.live, self.hold_seconds, self.sleep = live, hold_seconds, sleep
        self.snapshots, self.snapshot_select, self.skipped = list(snapshots), snapshot_select, []
        self.again, self.queue = list(again), Path(queue) if queue else queue_dir()
        self.ran, self.pending, self.chain_start = None, None, None
        self.night, self.night_bench, self.night_tried, self.rendered = night, night_bench, False, set()
        self.web = list(web or ())
        self.recheck_hours, self.recheck = recheck_hours, recheck
        self.dir = self.main / MASTER_DIR
        self.wt = self.main / "unsynced" / "wt" / "master"
        self.stamps = self.main / "unsynced" / "check" / "stamps"
        self.red_path = self.dir / "red.json"

    def state(self):
        try:
            return json.loads((self.dir / "state.json").read_text())
        except (OSError, ValueError):
            return {"cycle": 0, "running": None, "checked": None, "full_checks": None}

    def save(self, state):
        tmp = self.dir / "state.tmp"
        tmp.write_text(json.dumps(state, indent=1))
        os.replace(tmp, self.dir / "state.json")

    def update(self, **fields):
        self.save({**self.state(), **fields})

    def head(self):
        return rev(self.main, "refs/heads/master")

    def run(self):
        """None when another loop holds the lock, else the status of the last cycle (0 when the head already had a verdict).
        A head that moved between the last look and the locks' release is picked up here: the hook of that move saw loop.lock held."""
        self.dir.mkdir(parents=True, exist_ok=True)
        status = LANDED
        while True:
            with contextlib.ExitStack() as held:
                if not self.take(held):
                    return None
                status, looked_at = self.cycles(status)
            if status in CANCELLED or self.head() == looked_at:
                return status

    def take(self, held):
        """Whether this process now holds the lock. The live loop (train.py master) first takes loop.lock, which the hook reads, then
        outwaits any other holder of the lock; any other caller takes the lock only when it is free."""
        if self.live and not try_flock(held.enter_context((self.dir / LOOP_LOCK).open("a"))):
            return False
        lock = held.enter_context((self.dir / "lock").open("a"))
        if not try_flock(lock) and not (self.live and self.outwait(lock)):
            return False
        write_json(self.dir / HOLDER_FILE, {"pid": os.getpid(), "start": pid_start(os.getpid()), "since": self.clock(), "live": self.live})
        return True

    def outwait(self, lock):
        """Waits for a holder that is not a master loop until it has held the lock hold_seconds (from holder.json when it wrote one,
        else from the first look), then stops it and takes the lock. False when a master loop holds it or the holder is not found."""
        first_seen = {}
        while not try_flock(lock):
            pid = flock_holder(self.dir / "lock")
            if pid == os.getpid() or (pid and is_master_loop(pid)):
                return False
            holder = read_json(self.dir / HOLDER_FILE) or {}
            own_record = pid and holder.get("pid") == pid and holder.get("start") == pid_start(pid) and "since" in holder
            if pid not in first_seen:
                first_seen[pid] = self.clock()
                master_log(f"event=master_lock_wait holder={pid} limit_seconds={self.hold_seconds}")
            held_for = self.clock() - (holder["since"] if own_record else first_seen[pid])
            if held_for < self.hold_seconds:
                self.sleep(POLL_SECONDS)
                continue
            if not pid:
                master_log(f"event=master_lock_holder_unknown held_seconds={int(held_for)}")
                return False
            running = self.state().get("running") or {}
            master_log(f"event=master_lock_holder_stopped holder={pid} held_seconds={int(held_for)} limit_seconds={self.hold_seconds}")
            stop_holder(pid, running.get("pgid") if running.get("pid") == pid else None)
            if not flock_within(lock, TAKEOVER_SECONDS):
                master_log(f"event=master_lock_takeover_failed holder={pid}")
                return False
        return True

    def cycles(self, status):
        slept = 0
        while True:
            head = self.head()
            if (self.state().get("checked") or {}).get("head") == head and not self.recheck:
                if not self.night_due():
                    return status, head
                ran = self.night_run(head)
                if ran in CANCELLED:
                    return ran, head
                self.act_red_deadline(dry_run=not autoact_enabled(), act_flakes=True)
                continue
            if self.chain_start is None:
                self.chain_start = self.clock()
            status = self.cycle(head)
            if status == SUPERSEDED:
                continue
            self.chain_start = None
            if status in CANCELLED:
                return status, head
            self.act_red_deadline(dry_run=not autoact_enabled(), act_flakes=True)
            slept = slept + 1 if status in NO_VERDICT else 0
            cause = "the kernel's oom-kill" if status == OOM else "machine sleep or an outside cause"
            if slept >= MAX_SLEPT_CYCLES:
                master_log(f"{slept} cycles of {head[:9]} in a row ended without a verdict ({cause}); "
                           "the next move of master or tools/test/verify --master runs it")
                return status, head
            if slept:
                master_log(f"the cycle of {head[:9]} ended without a verdict ({cause}), running it again")

    def cycle(self, head):
        tree = rev(self.main, f"{head}^{{tree}}")
        state = self.state()
        n = state.get("cycle", 0) + 1
        started = self.clock()
        cycle_id = f"master-{n}-{int(started)}"
        self.update(cycle=n, running={"pid": os.getpid(), "start": pid_start(os.getpid()), "head": head, "since": started, "pgid": None})
        settled, snapshot_since = None, self.snapshot_since()
        self.ran, self.pending, self.rendered = None, None, set()
        try:
            rechecked = self.recheck_red(head, force=self.recheck)
            self.recheck_ratchet(head, state.get("checked"), force=self.recheck)
            self.recheck = False
            self.skipped = self.known_red_skips(head)
            taken = None if rechecked else self.manifest_verdict(head, state.get("checked"))
            if taken:
                status, log_path, source = taken
            else:
                status, log_path, source = self.build(head, n, cycle_id)
            if status == SUPERSEDED:
                master_log(f"cycle {n}: master moved to {self.head()[:9]} within {COALESCE_SECONDS // 60} minutes of the first head, "
                           f"its cycle replaces this one, the stamp of {head[:9]} stays")
                return SUPERSEDED
            if source == "build" and status in (LANDED, RED) and log_path:
                self.record_ratchet(head, state.get("checked"), log_path)
            snapshot_log = compared_log = None
            if source != "manifest" and status in (LANDED, RED, MASTER_RED) and self.snapshots:
                classes = self.snapshot_classes(head, snapshot_since)
                if not classes:
                    settled = {"settled": [], "unstable": [], "gone": []}
                    if classes is None:
                        master_log(f"cycle {n}: the change of {head[:9]} needs the whole snapshot suite, left to the night run")
                else:
                    self.rendered = {simple_class(pattern) for pattern in classes} - {simple_class(name) for name in self.skipped}
                    compared, compared_log, settled = self.compare(head, n, cycle_id, classes)
                    snapshot_log = compared_log
                    if compared not in (LANDED, RED):
                        status, snapshot_log = compared, None
            red_logs = [path for path in (log_path if status in (RED, MASTER_RED) else None, snapshot_log) if path]
            set_logs = (log_path, compared_log) if source == "build" else (compared_log,)
            if killed := next((path for path in set_logs if killed_for_memory(status, path)), None):
                master_log(f"cycle {n}: the kernel killed the build of {head[:9]} at its memory cap (oom-kill), no verdict, log {killed}")
                status = OOM
            elif source == "build" and any(map(outside_cause, red_logs)):
                master_log(f"cycle {n}: the full set of {head[:9]} ended for an outside cause (lost daemon, killed worker), no verdict")
                status = SLEPT
            elif red_logs and source != "manifest":
                status = self.settle_red(head, n, cycle_id, state.get("checked"), log_path if status in (RED, MASTER_RED) else None, snapshot_log,
                                         retry=status == RED)
        finally:
            self.update(running=None)
        if status in (LANDED, RED) and self.pending:
            record_verdicts(self.main, *self.pending, tree, self.clock())
        if status == LANDED:
            self.close_red(head)
            if carried := self.carried_fail(head):
                master_log(f"cycle {n}: {head[:9]} carries the failed verdict of {' '.join(carried)}, its inputs did not move")
                status = RED
        self.record_cycle(cycle_id, n, head, status, started)
        if status not in (*NO_VERDICT, *CANCELLED):
            verdict = VERDICTS.get(status, f"no verdict (exit {status})")
            self.update(checked={"head": head, "tree": tree, "status": status, "verdict": verdict, "log": log_path, "source": source,
                                 "cycle": n, "time": self.clock()})
            carried = " (every check carries the verdict of its unchanged inputs)" if source == "keys" else ""
            master_log(f"cycle {n}: {head[:9]} {verdict}{carried}, log {log_path}")
        if status == LANDED:
            self.move_green(head)
            if self.record and impact_old(self.main, self.clock()):
                self.record_maps(head, n, cycle_id)
        if settled is not None and status not in (*NO_VERDICT, *CANCELLED):
            self.publish_snapshots(head, settled, snapshot_since)
        return status

    def night_slot(self):
        """The date of the latest NIGHT_HOUR o'clock that has passed, local time."""
        return time.strftime("%Y-%m-%d", time.localtime(self.clock() - NIGHT_HOUR * 3600))

    def night_due(self):
        if not (self.night and self.snapshots) or self.night_tried:
            return False
        return (self.state().get("night") or {}).get("date", "") < self.night_slot()

    def night_run(self, head):
        """The whole snapshot suite at a checked head, once a day. A run with no verdict (sleep, outside cause, stop) stays due for the
        next loop."""
        state, started, slot = self.state(), self.clock(), self.night_slot()
        n = state.get("cycle", 0) + 1
        cycle_id = f"master-{n}-{int(started)}"
        since = (state.get("night") or {}).get("head")
        self.night_tried, self.ran, self.pending = True, None, None
        self.update(cycle=n, running={"pid": os.getpid(), "start": pid_start(os.getpid()), "head": head, "since": started, "pgid": None})
        try:
            master_log(f"cycle {n}: night run of the whole snapshot suite at {head[:9]}")
            self.place(head)
            self.skipped = self.known_red_skips(head)
            status, log_path, settled = self.compare(head, n, cycle_id)
            if killed_for_memory(status, log_path):
                master_log(f"cycle {n}: the kernel killed the night run of {head[:9]} at its memory cap (oom-kill), log {log_path}")
                status = OOM
            elif status in (LANDED, RED) and log_path:
                if outside_cause(log_path):
                    status = SLEPT
                else:
                    previous = {"head": since, "status": LANDED} if since else None
                    status = self.settle_red(head, n, cycle_id, previous, snapshot_log=log_path)
            web_passed = (state.get("night") or {}).get("web_passed")
            if self.web and status not in (*NO_VERDICT, *CANCELLED):
                web = self.check_web(head, n, cycle_id, web_passed)
                if web != LANDED:
                    status = web
                else:
                    web_passed = head
        finally:
            self.update(running=None)
        self.record_cycle(cycle_id, n, head, status, started)
        if status in (*NO_VERDICT, *CANCELLED):
            master_log(f"cycle {n}: the night run of {head[:9]} ended without a verdict, it stays due")
            return status
        self.update(night={"date": slot, "head": head, "status": status, "log": log_path, "time": self.clock(), "web_passed": web_passed})
        master_log(f"cycle {n}: night run of {head[:9]} {VERDICTS.get(status, f'no verdict (exit {status})')}")
        if settled is not None:
            self.rendered = None
            self.close_red(head, only="snapshot")
            self.publish_snapshots(head, settled, since)
        if self.night_bench:
            self.night_bench(self.main, head)
        return status

    def check_web(self, head, n, cycle_id, passed):
        """The web demo of head built and opened once. A red is a record entry of WEB_KIND with the commits since the head it last
        opened at; only a later passing check closes it."""
        out_path = self.dir / f"cycle-{n}-web.log"
        master_log(f"cycle {n}: web demo check of {head[:9]}, log {out_path}")
        self.place(head)
        status, build_log = self.run_set(self.web, self.wt, loop_env(self.main, cycle_id), out_path, self.on_start)
        if killed_for_memory(status, build_log):
            return OOM
        if status == LANDED:
            if any(entry.get("kind") == WEB_KIND for entry in (read_json(self.red_path) or {}).get("entries", [])):
                self.close_red(head, only=WEB_KIND)
            return LANDED
        if status != RED:
            return status if status in CANCELLED else SLEPT
        if build_log and outside_cause(build_log):
            return SLEPT
        output = out_path.read_text(errors="replace").splitlines() if out_path.exists() else []
        reasons = [line.removeprefix(WEB_RED_PREFIX) for line in output if line.startswith(WEB_RED_PREFIX)]
        failure = build_digest.Failure(WEB_KIND, "", "web demo", reasons[0] if reasons else "the check failed with no reason printed")
        previous = {"head": passed, "status": LANDED} if passed else None
        self.open_red(head, previous, [failure], [str(out_path), *([build_log] if build_log else [])])
        return RED

    def manifest_verdict(self, head, checked):
        """The verdict of the checked head for a head that is it plus the loop's commit of the tracked manifest alone."""
        if not checked or checked.get("status") not in (LANDED, RED):
            return None
        parents = git(self.main, "rev-list", "--parents", "-n", "1", head).stdout.split()[1:]
        if parents != [checked["head"]]:
            return None
        files = git(self.main, "diff-tree", "--no-commit-id", "--name-only", "-r", head).stdout.split()
        if files != [snapshot_store.MANIFEST.as_posix()]:
            return None
        return checked["status"], checked["log"], "manifest"

    def compare(self, head, n, cycle_id, classes=None):
        """The snapshot comparison in the loop's tree: a record run of the classes the change reaches (all of them for None), the moves,
        a second render of their classes, settle. (status, log of a red record run or None, the settle result or None); RED is an assertion
        that failed. The record task owns the goldens folder, so a run with unmoved inputs restores the images from the build cache."""
        out_path = self.dir / f"cycle-{n}-snapshots.log"
        master_log(f"cycle {n}: snapshot comparison of {head[:9]}, log {out_path}")
        only = [arg for pattern in classes or () for arg in ("--tests", pattern)]
        status, run_log = self.run_set(self.snapshot_command(only), self.wt, loop_env(self.main, cycle_id), out_path, self.on_start)
        if status != LANDED:
            return status, run_log or str(out_path), None
        first = snapshot_store.moves(self.wt, None if classes is None else {simple_class(pattern) for pattern in classes})
        skipped = snapshot_store.directories(self.wt, {simple_class(name) for name in self.skipped})
        first["gone"] = [line for line in first["gone"] if line["name"].split("/", 1)[0] not in skipped]
        if first["moves"]:
            again = self.snapshot_command([arg for test in first["tests"] for arg in ("--tests", test)])
            out_path = self.dir / f"cycle-{n}-snapshots-second.log"
            master_log(f"cycle {n}: {len(first['moves'])} images moved, rendering {len(first['tests'])} classes again, log {out_path}")
            status, run_log = self.run_set(again, self.wt, loop_env(self.main, cycle_id), out_path, self.on_start)
            if status != LANDED:
                return status, run_log or str(out_path), None
        return LANDED, None, snapshot_store.settle(self.wt, first)

    def snapshot_command(self, extra=()):
        skip = [f"-PskipTests={','.join(self.skipped)}"] if self.skipped else []
        return [self.snapshots[0], *skip, *self.snapshots[1:], *extra]

    def snapshot_classes(self, head, since):
        """The --tests patterns of the snapshot classes the commits since the last comparison reach, [] when none does, None for the whole
        suite (no map, a change the map cannot judge, no earlier comparison)."""
        if self.snapshot_select is None or not since:
            return None
        patterns = self.snapshot_select(self.wt, since)
        if not patterns:
            return patterns
        siblings = snapshot_store.group_siblings(self.wt, {simple_class(pattern) for pattern in patterns})
        return [*patterns, *(f"*.{name}" for name in sorted(siblings))]

    def snapshot_since(self):
        """The head of the last snapshot comparison, else green: the start of the range a cycle's moves are credited to."""
        since = (self.state().get("snapshots") or {}).get("head")
        return since or git(self.main, "rev-parse", "-q", "--verify", "refs/heads/green", check=False).stdout.strip() or None

    def publish_snapshots(self, head, settled, since):
        """Records the comparison in the state and commits the moved manifest lines onto master's head of this moment."""
        commit_range = f"{since[:9]}..{head[:9]}" if since and since != head else f"{head[:9]}^..{head[:9]}"
        self.update(snapshots={"head": head, "range": commit_range, "settled": settled["settled"], "unstable": settled["unstable"],
                               "gone": settled["gone"], "at": self.clock()})
        if settled["unstable"]:
            master_log(f"unstable images of {commit_range}, two renders differ, their manifest lines stay: "
                       f"{' '.join(m['name'] for m in settled['unstable'])}")
        lines = {m["name"]: m["after"] for m in settled["settled"]}
        gone = [m["name"] for m in settled["gone"]]
        if lines or gone:
            self.commit_goldens(commit_range, lines, gone)

    def commit_goldens(self, commit_range, lines, gone):
        """One signed commit of the tracked manifest on master's head, made in the loop's tree and fast-forwarded; skipped with a line."""
        skipped = f"goldens of {commit_range} not committed"
        if signing_error(self.wt):
            master_log(f"{skipped}: no signing key reachable. {SIGNING_HELP}")
            return
        base = self.head()
        self.place(base)
        entries = snapshot_store.read_manifest(self.wt)
        entries.update(lines)
        for name in gone:
            entries.pop(name, None)
        snapshot_store.write_manifest(self.wt, entries)
        manifest = snapshot_store.MANIFEST.as_posix()
        if not git(self.wt, "status", "--porcelain", "--", manifest).stdout.strip():
            master_log(f"goldens of {commit_range}: master {base[:9]} already holds them")
            return
        commit, error = self.loop_commit([manifest], f"test(snapshot): goldens of {commit_range}", {SNAPSHOT_LOOP_ENV: "1"})
        if error:
            master_log(f"{skipped}: {error}")
            return
        landed, why = fast_forward(self.main, commit, "the goldens commit", f"the goldens commit was made on {base[:9]}")
        master_log(f"goldens of {commit_range} {'landed as ' + commit[:9] if landed else 'not landed: ' + why}")

    def loop_commit(self, paths, message, env=None):
        """(commit, None) of one signed commit of paths in the loop's tree, or (None, why not)."""
        env = {**os.environ, **NO_PROMPTS, **(env or {}), "COMMIT_PATHS": " ".join(paths)}
        try:
            done = subprocess.run(["git", "-C", str(self.wt), "commit", "-q", "-S", "-m", message, "--", *paths],
                                  capture_output=True, text=True, stdin=subprocess.DEVNULL, env=env, timeout=60)
        except subprocess.TimeoutExpired:
            return None, f"the signed commit timed out. {SIGNING_HELP}"
        if done.returncode:
            return None, (done.stderr or done.stdout).strip()
        return rev(self.wt), None

    def act_red_deadline(self, dry_run, act_flakes=False):
        """Each red entry past its owner_deadline is acted on once: a revert of the one commit its bisect named, unless the class is
        flaky or the commit cannot have touched it, else its class moves into the module's nightly list once per class, and a revert that does not apply falls back to that
        quarantine. A class with FLAKE_QUARANTINE_COUNT flake-candidates rows is
        quarantined the same way with no red entry, also under dry_run when act_flakes. Returns the planned or done actions."""
        if not dry_run:
            self.confirm_overdue(self.head())
        record = read_json(self.red_path)
        now, head, actions, quarantined_now = self.clock(), self.head(), [], {}
        entries = [*(record or {}).get("entries", []), *self.flake_entries(head)]
        for entry in entries:
            if entry.get("acted") or now < entry.get("owner_deadline", float("inf")):
                continue
            plan = self.deadline_plan(entry, head)
            actions.append(plan)
            fields = " ".join(f"{k}={v}" for k, v in plan.items() if k not in ("action", "issue", "note") and v)
            if plan["action"] == "refuse":
                master_log(f"event=queue_red_deadline_refused check={shlex.quote(entry['check'])} {fields}")
                continue
            if dry_run and not (act_flakes and entry.get("flake")):
                master_log(f"event=queue_red_deadline_planned action={plan['action']} check={shlex.quote(entry['check'])} {fields} dry_run=1"
                           + (f" issue={shlex.quote(plan['issue'])}" if plan.get("issue") else ""))
                continue
            extra, shared = {}, None
            if plan["action"] == "revert":
                commit, error = self.revert(entry, plan)
                fallback = self.quarantine_plan(entry) if error else None
                if fallback and fallback["action"] == "quarantine":
                    master_log(f"level=error event=queue_red_deadline_revert_failed check={shlex.quote(entry['check'])} "
                               f"culprit={plan['culprit']} why={shlex.quote(error)}")
                    extra, plan = {"revert_error": error}, fallback
                    fields = " ".join(f"{k}={v}" for k, v in plan.items() if k not in ("action", "issue", "note") and v)
            if plan["action"] == "quarantine":
                shared = self.quarantine_landed(plan, head, quarantined_now)
                commit, error = (shared, None) if shared else self.quarantine(entry, plan)
            check = shlex.quote(entry["check"])
            entry["acted"] = {**plan, **extra, "commit": commit, "error": error, "time": now, **({"shared": True} if shared else {})}
            if error:
                master_log(f"level=error event=queue_red_deadline_failed action={plan['action']} check={check} "
                           f"commit={commit or '-'} {fields} why={shlex.quote(error)}")
            elif shared:
                master_log(f"event=queue_red_deadline_quarantine_shared check={check} commit={commit} {fields}")
            else:
                master_log(f"event=queue_red_deadline_{plan['action']}_landed check={check} commit={commit} {fields}")
                if plan["action"] == "quarantine":
                    quarantined_now[plan["class"]] = commit
                    self.update(quarantined={**self.state().get("quarantined", {}), plan["class"]: {
                        "check": entry["check"], "nightly": plan["nightly"], "commit": commit, "head": head, "time": now, "issue": plan["issue"]}})
            if plan.get("issue") and not error and not (shared and shared in quarantined_now.values()):
                self.open_issue(plan, entry["check"])
        if record:
            update_red(self.red_path, lambda now_record: carry_fields(now_record, record["entries"], "acted"))
        return actions

    def confirm_overdue(self, head):
        now = self.clock()
        overdue = [entry for entry in (read_json(self.red_path) or {}).get("entries", [])
                   if not entry.get("acted") and now >= entry.get("owner_deadline", float("inf")) and entry.get("confirmed") != head
                   and self.deadline_plan({**entry, "confirmed": head}, head)["action"] != "refuse"]
        if not overdue:
            return
        self.update(running={"pid": os.getpid(), "start": pid_start(os.getpid()), "head": head, "since": now, "pgid": None})
        try:
            self.recheck_red(head, only=overdue)
        finally:
            self.update(running=None)

    def open_issue(self, plan, check):
        """Creates the quarantine issue unless an open one already names the class; a gh failure is logged and never stops the queue."""
        name, argv = plan["class"], shlex.split(plan["issue"])
        title = argv[argv.index("--title") + 1]
        done = gh("issue", "list", "--repo", sources_repo(self.main), "--state", "open", "--search", f"{name} in:title", "--json", "title")
        titles = []
        if done.returncode == 0:
            try:
                titles = [issue["title"] for issue in json.loads(done.stdout or "[]")]
            except (ValueError, TypeError, KeyError):
                done = subprocess.CompletedProcess(done.args, 1, "", "issue list answered with no json")
        if done.returncode == 0 and any(t == title or (t.startswith(f"{name} ") and "quarantined into" in t) for t in titles):
            master_log(f"event=train_issue_exists class={name} check={shlex.quote(check)}")
            return
        if done.returncode == 0:
            done = gh(*argv[1:])
            if done.returncode == 0:
                master_log(f"event=train_issue_created class={name} url={done.stdout.strip() or '-'}")
                return
        master_log(f"level=error event=train_issue_create_failed class={name} check={shlex.quote(check)} "
                   f"why={shlex.quote((done.stderr or done.stdout or f'exit {done.returncode}').strip())}")

    def flake_rows(self):
        """{(task, class): [{"time", "tip", "why"}]} of the flake-candidates.tsv rows of the last FLAKY_DAYS days."""
        try:
            rows = (self.main / FLAKE_CANDIDATES).read_text().splitlines()
        except OSError:
            return {}
        cutoff, found = self.clock() - FLAKY_DAYS * 24 * 3600, {}
        for row in rows:
            fields = row.split("\t")
            if len(fields) >= 4 and fields[3] != "-" and fields[0].isdigit() and int(fields[0]) >= cutoff:
                found.setdefault((fields[2], fields[3]), []).append({"time": int(fields[0]), "tip": fields[1], "why": "\t".join(fields[4:])})
        return found

    def flake_counts(self):
        return {key: len(rows) for key, rows in self.flake_rows().items()}

    def flake_entries(self, head):
        """Red-entry-shaped quarantine candidates: classes no nightly list holds with FLAKE_QUARANTINE_COUNT flake rows recorded at heads
        whose module test sources and nightly list are as at head, so a fix or a return from nightly ends the count."""
        found, fixed = [], {}
        for (task, name), rows in sorted(self.flake_rows().items()):
            module = task.split(":")[1] if task.startswith(":") and task.count(":") >= 2 else None
            if module not in verify_scope.DIRECT_DEPS:
                continue
            nightly = nightly_list(module)
            listed = git(self.main, "show", f"{head}:{nightly}", check=False).stdout.splitlines()
            if any(nightly_class(line) == name for line in listed if not line.startswith("#")):
                continue
            rows = [row for row in rows if not self.tests_moved(fixed, module, row["tip"], head)]
            if len(rows) < FLAKE_QUARANTINE_COUNT:
                continue
            found.append({"check": f"{task} {name}", "kind": "test", "task": task, "class": name, "first_red": rows[-1]["tip"],
                          "confirmed": head, "line": f"failed with no input moved {len(rows)} times in {FLAKY_DAYS} days", "flake": rows,
                          "logs": [str(self.main / FLAKE_CANDIDATES)], "owner_deadline": 0})
        return found

    def tests_moved(self, memo, module, tip, head):
        """Whether a test source set of the module or its nightly list changed between tip and head (an unknown tip counts as moved)."""
        if (module, tip) not in memo:
            sources = f"{verify_scope.MODULE_DIRS[module]}/src/"
            done = git(self.main, "diff", "--name-only", tip, head, "--", sources, nightly_list(module), check=False)
            memo[module, tip] = done.returncode != 0 or any(
                path == nightly_list(module) or "test" in path.removeprefix(sources).split("/")[0].lower() for path in done.stdout.split())
        return memo[module, tip]

    def deadline_plan(self, entry, head):
        def refuse(why):
            return {"action": "refuse", "why": why}
        if entry.get("confirmed") != head:
            return refuse("master moved since the class was last known red")
        if self.window_running():
            return refuse("a train window is in progress")
        culprit, name = (entry.get("bisect") or {}).get("culprit"), entry.get("class")
        if culprit and not (name and self.flaky(name, head)):
            if any(commit["sha"] == culprit and commit["touches"] is False for commit in entry.get("commits", [])):
                why = f"it names {culprit[:12]}, which does not touch what the check reads"
                return self.quarantine_plan({**entry, "bisect": {**entry["bisect"], "why": why}})
            if not self.lane_commit(culprit):
                return refuse(f"the culprit {culprit[:12]} is not a lane commit with a single parent")
            return {"action": "revert", "culprit": culprit}
        return self.quarantine_plan(entry)

    def quarantine_plan(self, entry):
        """The plan moving the entry's test class into its module's nightly list, or a refusal when the entry is no test of such a module."""
        name = entry.get("class")
        module = (entry.get("task") or "").split(":")[1] if (entry.get("task") or "").startswith(":") else None
        if entry.get("kind") != "test" or not name or module not in verify_scope.DIRECT_DEPS:
            return {"action": "refuse", "why": "no single commit to revert and no test class to quarantine"}
        nightly, name = nightly_list(module), name.rsplit(".", 1)[-1]
        if entry.get("flake"):
            rows = entry["flake"]
            title = f"{name} failed with no input moved at {rows[-1]['tip'][:9]}, quarantined into {nightly}"
            note = f"# failed with no input moved at {rows[-1]['tip'][:12]} and passed again: {rows[-1]['why'] or 'a flake'}\n"
            evidence = "; ".join(f"{row['tip'][:12]} at {time.strftime('%Y-%m-%d %H:%M', time.localtime(row['time']))}: "
                                 f"{row['why'] or 'failed and passed again with no input moved'}" for row in rows)
            body = (f"{entry['check']} failed in the landing queue with no input moved since its last pass and passed on the rerun, "
                    f"so it left the full and scoped sets at once. Evidence ({FLAKE_CANDIDATES}): {evidence}. "
                    f"The way back: the commit that fixes the class removes its line from {nightly}; flake rows recorded before a change "
                    f"of the module's test sources or of that list no longer count. Until then it runs in tools/test/verify --nightly.")
        else:
            title = f"{name} red on master since {entry['first_red'][:9]}, quarantined into {nightly}"
            note = f"# red on master since {entry['first_red'][:12]}, the 2 h owner clock ran out with no single commit to revert\n"
            body = f"{entry['check']}: {entry['line']}. Bisect: {(entry.get('bisect') or {}).get('why') or 'flaky class'}. Logs: {' '.join(entry.get('logs', []))}"
        issue = shlex.join(["gh", "issue", "create", "--repo", sources_repo(self.main), "--title", title, "--body", body])
        return {"action": "quarantine", "class": name, "nightly": nightly, "issue": issue, "note": note}

    def window_running(self):
        state = read_json(self.queue / "state.json") or {}
        return any(w.get("state") == "running" for w in state.get("windows", {}).values())

    def lane_commit(self, sha):
        parents, subject, body = (git(self.main, "log", "-1", f"--format={part}", sha).stdout.strip() for part in ("%P", "%s", "%b"))
        return len(parents.split()) == 1 and not subject.startswith(LOOP_SUBJECTS) and "Reverts:" not in body

    def flaky(self, name, head):
        simple = name.rsplit(".", 1)[-1]
        listed = git(self.main, "show", f"{head}:client/flaky-quarantine.txt", check=False).stdout
        if any(line.split(" ")[0].split("$")[0] == simple for line in listed.splitlines() if not line.startswith("#")):
            return True
        if any(count >= FLAKY_REVERT_COUNT and found == simple for (_, found), count in self.flake_counts().items()):
            return True
        harness = board_module(self.main, "harness")
        if harness is None:
            return False
        ranked = harness.flaky_tests(FLAKY_DAYS, now=self.clock(), stamps=self.stamps)
        return any(harness.simple_class(t["test"]) == simple and t["green_same_tree"] + t["retried"] for t in ranked)

    def revert(self, entry, plan):
        culprit = plan["culprit"]
        self.place(self.head())
        subject = git(self.main, "log", "-1", "--format=%s", culprit).stdout.strip()
        done = git(self.wt, "revert", "--no-commit", culprit, check=False)
        if done.returncode:
            git(self.wt, "revert", "--abort", check=False)
            return None, f"git revert: {(done.stderr or done.stdout).strip()}"
        paths = git(self.wt, "diff", "--cached", "--name-only", "--no-renames").stdout.split()
        message = (f"revert: {subject}\n\n{entry['check']} is red on master since {entry['first_red'][:12]}; the bisect names {culprit[:12]} "
                   f"alone and the 2 h owner clock ran out.\n\nReverts: {culprit}")
        return self.land_loop_commit(paths, message)

    def quarantine_landed(self, plan, head, quarantined_now):
        """The commit that already holds the plan's class in its nightly list: one of this pass, else the one that listed it at head."""
        name = plan["class"]
        if name in quarantined_now:
            return quarantined_now[name]
        listed = git(self.main, "show", f"{head}:{plan['nightly']}", check=False).stdout.splitlines()
        if not any(nightly_class(line) == name for line in listed if not line.startswith("#")):
            return None
        adder = git(self.main, "log", "-1", "--format=%H", f"-S{name}", head, "--", plan["nightly"], check=False).stdout.strip()
        return adder or head

    def quarantine(self, entry, plan):
        self.place(self.head())
        path = self.wt / plan["nightly"]
        text = path.read_text() if path.exists() else NIGHTLY_HEADER
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text + ("" if text.endswith("\n") else "\n") + plan["note"] + plan["class"] + "\n")
        git(self.wt, "add", "--", plan["nightly"])
        message = f"test: quarantine {plan['class']} into the nightly set\n\n{entry['check']}: {entry['line']}"
        return self.land_loop_commit([plan["nightly"]], message)

    def land_loop_commit(self, paths, message):
        base = self.head()
        commit, error = self.loop_commit(paths, message)
        if error:
            return None, error
        landed, why = fast_forward(self.main, commit, "the landing queue's commit", f"the commit was made on {base[:9]}")
        return commit, None if landed else why

    def on_start(self, pgid):
        self.update(running={**self.state()["running"], "pgid": pgid})

    def build(self, head, n, cycle_id):
        """(status, log, source) of the delta at head: "keys" when every check carries the verdict of its unchanged inputs."""
        self.place(head)
        tasks = self.state().get("full_checks")
        keys, delta = plan_set(self.main, head, tasks) if tasks else ({}, None)
        self.ran = delta
        if delta == []:
            master_log(f"cycle {n}: no input of a check moved at {head[:9]}, nothing to build")
            return LANDED, None, "keys"
        partial = delta is not None and delta != tasks
        command = delta_command(self.command, delta, self.skipped) if partial else self.command
        out_path = self.dir / f"cycle-{n}.log"
        what = f"{len(delta)} of {len(tasks)} checks ({' '.join(delta)})" if partial else "the full set"
        master_log(f"cycle {n}: {what} of {head[:9]} in {self.wt}, log {out_path}")
        env = {**loop_env(self.main, cycle_id), "FRESENCE_VERIFY_FAIL_FAST": "1"}
        status, stamp_log = self.run_set(command, self.wt, env, out_path, self.on_start, stop=self.superseded(head))
        if status in (LANDED, RED, MASTER_RED) and stamp_log and not partial:
            with contextlib.suppress(OSError, ValueError, KeyError):
                self.update(full_checks=json.loads(Path(stamp_log).with_suffix(".json").read_text())["checks"])
            tasks = self.state().get("full_checks")
            keys = input_keys(self.main, head, tasks) if tasks else {}
        ran = delta if partial else tasks or []
        self.pending = (keys, task_results(stamp_log, ran, status)) if keys else None
        return status, stamp_log or str(out_path), "build"

    def superseded(self, head):
        """Whether master moved within COALESCE_SECONDS of the first head of this run of cycles: the newer head's cycle replaces it."""
        return lambda: self.chain_start is not None and self.clock() - self.chain_start < COALESCE_SECONDS and self.head() != head

    def settle_red(self, head, n, cycle_id, previous, set_log=None, snapshot_log=None, retry=False):
        """The failed checks of the full set and of the snapshot comparison go to the red record. With retry (a set red outside the record)
        a new failure of the set is rerun once at head and one that passes there is a flake; a cycle whose every new failure was a flake
        ends with no verdict, so it runs again."""
        found, shots = read_failures(set_log), read_failures(snapshot_log)
        logs = [path for path in (set_log, snapshot_log) if path]
        unreadable = [build_digest.Failure("gradle", "", "", f"the {what} failed with no failure readable from {path}")
                      for what, path, got in (("full set", set_log, found), ("snapshot comparison", snapshot_log, shots)) if path and not got]
        new = self.open_red(head, previous, unreadable + found + shots, logs, retry={build_digest.check_name(f) for f in found} if retry else (),
                            snapshot={build_digest.check_name(f) for f in shots})
        if new and all(entry["bisect"].get("flake") for entry in new) and not self.unheld_red():
            master_log(f"cycle {n}: every failure of {head[:9]} passed again there, a flake: the cycle runs again with no verdict")
            return SLEPT
        return RED

    def known_red_skips(self, head):
        """The red classes whose inputs did not move since they last ran: the full set leaves them out (tools/test/verify --all does the same sum)."""
        if not self.red_path.exists():
            return []
        self.place(head)
        return verify_stamps.skip_red_since_checked(self.main, self.wt, head)

    def held_back(self, entry):
        if entry.get("kind") in (slow_test_ratchet.RECORD_KIND, WEB_KIND):
            return True
        if entry.get("suite") == "snapshot":
            name = simple_class(entry.get("class") or "")
            return name in map(simple_class, self.skipped) or (self.rendered is not None and name not in self.rendered)
        task = held_task(entry)
        if self.ran is not None and task in (self.state().get("full_checks") or ()) and task not in self.ran:
            return True
        _, _, case = build_digest.recorded_check(entry).partition(" ")
        found = verify_stamps.RED_CLASS.match(case)
        return entry.get("kind") == "test" and bool(found) and found.group() in self.skipped

    def last_pass(self, previous, head):
        passed = previous["head"] if previous and previous.get("status") == LANDED and previous.get("head") != head else None
        return passed or git(self.main, "rev-parse", "-q", "--verify", "refs/heads/green", check=False).stdout.strip() or None

    def before_red_class(self, last_pass, held, name, task):
        """last_pass, or the older one of a held entry of the same class: green moves while a known red class is left out."""
        for entry in held:
            other = entry.get("last_pass")
            if name and other and (entry.get("class"), entry.get("task")) == (name, task):
                if not last_pass or verify_stamps.is_ancestor(self.main, other, last_pass):
                    last_pass = other
        return last_pass

    def ratchet_entries(self):
        return [entry for entry in slow_test_ratchet.renamed_entries(read_json(self.red_path)) if entry.get("kind") == slow_test_ratchet.RECORD_KIND]

    def record_ratchet(self, head, previous, stamp_log):
        """The classes the full set run of stamp_log measured, judged by the ratchet's time rules with nothing to narrow by: a violation is a
        "ratchet" entry of the red record, an entry of a measured class that no longer violates leaves it."""
        found, measured = slow_test_ratchet.master_violations(self.wt, self.main / COSTS_FILE, stamp_id=Path(stamp_log).stem)
        self.apply_ratchet(head, previous, found, measured, [stamp_log])

    def recheck_ratchet(self, head, previous, force=False):
        """Ratchet entries last checked over recheck_hours ago (every one with force) run their classes once at head and are judged on the
        rows of that run; a class gone from the tree leaves the record."""
        now = self.clock()
        due = [entry for entry in self.ratchet_entries() if force or self.stale(entry, now)]
        if not due:
            return
        gone, tasks = set(), {}
        for entry in due:
            task, name = slow_test_ratchet.subject_task(entry["subject"])
            if task and declares_class(self.main, head, name):
                tasks.setdefault(task, set()).add(name)
            else:
                gone.add(entry["subject"])
        logs = []
        if tasks:
            self.place(head)
            out_path = self.dir / f"recheck-ratchet-{head[:9]}.log"
            self.run_set(self.again + rerun_args({task: sorted(names) for task, names in tasks.items()}), self.wt,
                         loop_env(self.main, f"recheck-ratchet-{head[:9]}"), out_path, self.on_start)
            logs = [str(out_path)]
        live = {entry["subject"] for entry in due} - gone
        found, measured = slow_test_ratchet.master_violations(self.wt, self.main / COSTS_FILE, subjects=live) if live else ([], set())
        self.apply_ratchet(head, previous, found, measured | gone, logs)
        master_log(f"event=master_ratchet_rechecked head={head[:9]} due={len(due)} gone={len(gone)} measured={len(measured)} violating={len(found)}")

    def apply_ratchet(self, head, previous, found, measured, logs):
        """Upserts an entry per violation (new seconds, checked=head) and closes into reds.jsonl the entries of a measured subject whose
        (subject, rule) is not violating now; the first red of a new entry gets the commits since the last pass, the touching ones first."""
        now = self.clock()
        violating = {(subject, rule): (old, new) for subject, old, new, rule in found}
        recorded = {(entry["subject"], entry["rule"]) for entry in self.ratchet_entries()}
        created = []
        if violating.keys() - recorded:
            last_pass, maps = self.last_pass(previous, head), {}
            commits = self.range_files(last_pass, head)
            for (subject, rule), (old, new) in violating.items():
                task, name = slow_test_ratchet.subject_task(subject)
                touches = self.touches(build_digest.Failure("test", task, f"{name} > -"), maps)
                created.append({"check": f"slow_test_ratchet {subject} {rule}", "kind": slow_test_ratchet.RECORD_KIND, "subject": subject,
                                "rule": rule, "seconds": new, "line": ratchet_line(subject, old, new, rule), "first_red": head,
                                "last_pass": last_pass, "commits": rank_by_touch(commits, touches),
                                "logs": logs, "time": now, "checked": head})
        closed = []

        def judge(record):
            if record is None and not created:
                return None
            record = record or {"opened": now, "first_red": head, "entries": []}
            kept = []
            for entry in slow_test_ratchet.renamed_entries(record):
                key = (entry.get("subject"), entry.get("rule"))
                if entry.get("kind") != slow_test_ratchet.RECORD_KIND:
                    kept.append(entry)
                elif key in violating:
                    old, new = violating[key]
                    entry.update(seconds=new, line=ratchet_line(entry["subject"], old, new, entry["rule"]), checked=head)
                    kept.append(entry)
                elif entry["subject"] in measured:
                    closed.append(entry)
                else:
                    kept.append(entry)
            held = {(entry.get("subject"), entry.get("rule")) for entry in kept if entry.get("kind") == slow_test_ratchet.RECORD_KIND}
            record["entries"] = kept + [entry for entry in created if (entry["subject"], entry["rule"]) not in held]
            with (self.dir / "reds.jsonl").open("a") as history:
                for entry in closed:
                    history.write(json.dumps({**entry, "closed": now, "green": head, "opened": record.get("opened")}) + "\n")
            return record if record["entries"] else None

        if not violating and not recorded:
            return
        update_red(self.red_path, judge)
        master_log(f"event=master_ratchet_recorded head={head[:9]} violating={len(violating)} opened={len(created)} closed={len(closed)}")

    def open_red(self, head, previous, failures, logs, root=None, recorded_by=None, retry=(), snapshot=()):
        """Known failures keep their entries; a new one gets the commits since the last head where it passed, the touching ones first.
        recorded_by names an outside run (the queue's rerun at master): only its new entries are checked at head, none is bisected.
        Returns the new entries. snapshot names the checks the snapshot comparison failed: their entries carry "suite"."""
        now, root = self.clock(), root or self.wt
        passed = self.last_pass(previous, head)
        held = (read_json(self.red_path) or {}).get("entries", [])
        ranges, maps, found = {}, {}, []
        for f in failures:
            touches = self.touches(f, maps)
            rerun ={task: sorted(classes) if classes else None for task, classes in tasks_of([f], root).items()}
            task, name = rerun_task(f, root), test_class(f) if by_class(f) else None
            last_pass = self.before_red_class(passed, held, name, task)
            if last_pass not in ranges:
                ranges[last_pass] = self.range_files(last_pass, head)
            found.append((f, {"check": build_digest.check_name(f), "kind": build_digest.record_kind(f), "line": f.line(), "first_red": head,
                              "last_pass": last_pass, "commits": rank_by_touch(ranges[last_pass], touches),
                              "logs": logs, "time": now, "task": task, "class": name,
                              "rerun": rerun, "owner_deadline": now + OWNER_SECONDS,
                              **({"suite": "snapshot"} if build_digest.check_name(f) in snapshot else {})}))
        new = []

        def add(record):
            record = record or {"opened": now, "first_red": head, "entries": []}
            new.extend(entry for f, entry in found if not any(build_digest.held_by(f, known) for known in record["entries"]))
            if recorded_by:
                for entry in new:
                    entry.update(checked=head, bisect={"culprit": None, "head": head, "runs": [], "why": f"recorded by {recorded_by}, not bisected"})
            record["entries"] += new
            ran_here = new + ([] if recorded_by else [entry for entry in record["entries"]
                                                      if entry not in new and any(fails_entry(f, entry) for f, _ in found)])
            for entry in ran_here:
                entry["checked"] = entry["confirmed"] = head
            return record

        record = update_red(self.red_path, add)
        if not recorded_by:
            master_log(f"master red since {record['first_red'][:9]}: {len(record['entries'])} failed checks, record {self.red_path}")
        if new and not recorded_by:
            self.diagnose(new, {last_pass: [sha for sha, _, _ in commits] for last_pass, commits in ranges.items()}, head, retry)
            update_red(self.red_path, lambda record: carry_fields(record, new, "bisect"))
            self.drop_flakes(new, head)
        return new

    def unheld_red(self):
        return [entry for entry in (read_json(self.red_path) or {}).get("entries", []) if not self.held_back(entry)]

    def drop_flakes(self, entries, head):
        """Entries whose failure passed again at head leave the record for flake-candidates.tsv: a flake holds neither a land nor green."""
        flakes = [entry for entry in entries if (entry.get("bisect") or {}).get("flake")]
        if not flakes:
            return
        for entry in flakes:
            add_flake_candidates(self.main, entry["rerun"], head, self.clock(),
                                 f"master set red at {head[:9]}, the rerun at {head[:9]} passed with no input moved")

        def drop(record):
            if record:
                record["entries"] = [e for e in record["entries"] if not any(same_entry(e, flake) for flake in flakes)]
            return record if record and record["entries"] else None
        update_red(self.red_path, drop)

    def diagnose(self, entries, ranges, head, retry=()):
        """One prefix bisection per new entry, shared by the entries that rerun the same way over the same range; the result stays in the
        entry. ranges maps a last_pass to the commits after it. An entry named in retry is rerun at head first."""
        found = {}
        for entry in entries:
            key = json.dumps([entry["rerun"], entry["last_pass"], entry["check"] in retry], sort_keys=True)
            if key not in found:
                found[key] = self.bisect(entry, ranges[entry["last_pass"]], head, entry["check"] in retry)
            entry["bisect"] = found[key]
        if any(result["runs"] for result in found.values()):
            self.place(head)

    def bisect(self, entry, shas, head, retry=False):
        """{"culprit", "head", "runs", "why"}: the first commit of last_pass..head whose prefix fails the entry's rerun, by halving.
        With retry the rerun at head comes first, and a pass there is a flake: {"flake": True}, no culprit. Every prefix passing leaves head
        as the culprit only when the rerun at head fails too; a pass there is the same flake. With no prefix passing the first commit is
        the culprit only when the rerun at last_pass passes."""
        result = {"culprit": None, "head": head, "runs": [], "why": ""}
        if entry["kind"] == "snapshot" or not entry["rerun"]:
            return {**result, "why": "no task reruns it"}
        if retry:
            flake = self.retry_at_head(entry, head, result)
            if flake:
                return flake
        if not entry["last_pass"] or not shas:
            return {**result, "why": "no passing head known"}
        good, bad = 0, len(shas)
        while bad - good > 1:
            mid = (good + bad) // 2
            status = self.rerun_at(entry, shas[mid - 1], head, result, len(result["runs"]) + 1)
            if status in (RED, MASTER_RED):
                bad = mid
            elif status == LANDED:
                good = mid
            else:
                return {**result, "why": f"a rerun at {shas[mid - 1][:9]} ended with exit {status}"}
        if not good:
            last_pass = entry["last_pass"]
            status = self.rerun_at(entry, last_pass, head, result, "last-pass")
            if status in (RED, MASTER_RED):
                return {**result, "why": f"red at {last_pass[:9]} too, the last head taken as passing: no commit since broke it"}
            if status != LANDED:
                return {**result, "why": f"a rerun at {last_pass[:9]} ended with exit {status}"}
        if bad == len(shas) and good and not retry:
            confirmed = self.retry_at_head(entry, head, result)
            if confirmed:
                return confirmed
        master_log(f"bisect of {entry['check']}: first red at {shas[bad - 1][:9]} after {len(result['runs'])} reruns")
        return {**result, "culprit": shas[bad - 1]}

    def retry_at_head(self, entry, head, result):
        """None when the entry's rerun fails again at head; otherwise the final bisect result."""
        status = self.rerun_at(entry, head, head, result, "head")
        if status == LANDED:
            master_log(f"event=master_red_flake check={shlex.quote(entry['check'])} head={head[:9]}")
            return {**result, "why": f"passed again at {head[:9]} with no input moved: a flake", "flake": True}
        if status not in (RED, MASTER_RED):
            return {**result, "why": f"a rerun at {head[:9]} ended with exit {status}"}
        return None

    def rerun_at(self, entry, sha, head, result, label):
        """The exit of the entry's rerun at sha, added to the result's runs."""
        self.place(sha)
        status, _ = self.run_set(self.again + rerun_args(entry["rerun"]), self.wt, loop_env(self.main, f"bisect-{head[:9]}"),
                                 self.dir / f"bisect-{sha[:9]}-{label}.log", self.on_start)
        result["runs"].append({"sha": sha, "status": status})
        return status

    def range_files(self, last_pass, head):
        """[(sha, subject, files)] of last_pass..head in commit order, head alone without last_pass."""
        shas = git(self.main, "rev-list", "--reverse", f"{last_pass}..{head}" if last_pass else f"{head}^!").stdout.split()
        out = []
        for sha in shas:
            subject = git(self.main, "log", "-1", "--format=%s", sha).stdout.strip()
            files = git(self.main, "diff-tree", "--no-commit-id", "--name-only", "-r", "--root", sha).stdout.split("\n")
            out.append((sha, subject, [f for f in files if f]))
        return out

    def touches(self, failure, maps):
        """A verdict on repo paths. True: the file is one the failed class loaded or its own, else one of the failed check's module or paths.
        False: the file cannot reach the failed task, or the class's impact map lists other sources and not this one. None: unknown, which
        neither clears a commit nor blames it."""
        parts = failure.task.split(":")
        module = parts[1] if failure.task.startswith(":") and len(parts) > 2 else None
        loaded = set()
        if failure.kind == "test":
            name = failure.qualified or failure.name.split(" > ")[0]
            simple = name.rsplit(".", 1)[-1].split("$")[0]
            loaded = self.loaded_files(failure, name, simple, maps)
            directories = tuple(path for path in loaded if path.endswith("/"))

            def own(path):
                return Path(path).stem == simple or path in loaded or path.startswith(directories)
        elif failure.kind == "go":
            module = "go"

            def own(path):
                return path.startswith(verify_stamps.GO_PREFIXES) or path in verify_stamps.GO_FILES
        else:
            named = failure.name.split(":")[0] if failure.kind in ("compile", "ktlint", "lint") else ""

            def own(path):
                return bool(named and (path == named or named.endswith("/" + path))) or bool(module and verify_scope.module_of(path) == module)

        def verdict(path):
            if own(path):
                return True
            if loaded and path.endswith(impact_map.SOURCE_EXT):
                return False
            reached = None if failure.task in verify_stamps.WHOLE_TREE_TASKS else verify_stamps.reach(path)
            if reached is not None and (module == "go" or module in verify_scope.DIRECT_DEPS) and module not in reached:
                return False
            return None

        return verdict

    def loaded_files(self, failure, name, simple, maps):
        suite = "desktopApp" if failure.task.startswith(":desktopApp:") else "ui" if failure.task.startswith(":screens:") else None
        if not suite:
            return set()
        if suite not in maps:
            maps[suite] = impact_map.load_map(str(self.main / "unsynced" / "impact"), str(self.main), suite)[0] or {"classes": {}}
        classes = maps[suite].get("classes", {})
        return {path for key, entry in classes.items() if key == name or key.rsplit(".", 1)[-1] == simple for path in entry.get("files", [])}

    def close_red(self, head, only=None):
        """A green set closes the entries it ran; the classes it left out stay held and do not hold green. only: entries of that kind."""
        now, closing = self.clock(), []

        def close(record):
            if record is None:
                return None
            def ran_now(entry):
                if only == WEB_KIND:
                    return entry.get("kind") == WEB_KIND
                return (not only or entry.get("suite") == only) and not self.held_back(entry)

            ran = [entry for entry in record.get("entries", []) if ran_now(entry)]
            closing.extend(ran)
            with (self.dir / "reds.jsonl").open("a") as history:
                for entry in closing:
                    history.write(json.dumps({**entry, "closed": now, "green": head, "opened": record.get("opened")}) + "\n")
            record["entries"] = [entry for entry in record.get("entries", []) if entry not in ran]
            return record if record["entries"] else None

        if not self.red_path.exists():
            return
        record = update_red(self.red_path, close)
        if record:
            master_log(f"master green at {head[:9]} with {len(record['entries'])} red entries held since {record['first_red'][:9]}, left out of the set: "
                       f"{len(closing)} closed into {self.dir / 'reds.jsonl'}")
            return
        master_log(f"master green at {head[:9]}, {len(closing)} red entries closed into {self.dir / 'reds.jsonl'}")

    def carried_fail(self, head):
        """The checks this cycle did not run whose unchanged inputs carry a failed verdict."""
        tasks = [task for task in self.state().get("full_checks") or () if self.ran is not None and task not in self.ran]
        if not tasks:
            return []
        keys, store = input_keys(self.main, head, tasks), read_json(self.main / KEYS_FILE) or {}
        return [task for task in tasks if (store.get(task, {}).get(keys[task]) or {}).get("result") == "fail"]

    def stale(self, entry, now):
        done = git(self.main, "log", "-1", "--format=%ct", entry.get("checked") or entry.get("first_red") or "", check=False)
        return done.returncode != 0 or now - int(done.stdout.strip() or 0) >= self.recheck_hours * 3600

    def recheck_red(self, head, force=False, only=None):
        """Held entries whose "checked" head is older than recheck_hours (every one with force, those of only instead) are judged once at head: a class gone from
        the tree is dropped, a whole-task entry whose key at head has a passing verdict is closed, the rest run once (named tasks, so the
        class store answers what it knows) and close on a pass; a failing one stays with checked=head. The failed key verdicts of the
        rechecked tasks are forgotten, so the cycle runs them again with the held classes left out. True when an entry was judged."""
        record = read_json(self.red_path)
        now = self.clock()
        held = [entry for entry in (record or {}).get("entries", []) if entry.get("kind") != "snapshot"
                and (held_class(entry) or re.match(r"^(:\S+|go)$", held_task(entry)))
                and (only is None or any(same_entry(entry, wanted) for wanted in only))]
        lost = [entry for entry in held if lost_method(self.main, head, entry)]
        due = [entry for entry in held if entry in lost or only is not None or force or self.stale(entry, now)]
        if not due:
            return False
        gone = [entry for entry in due
                if entry in lost or held_class(entry) and not declares_class(self.main, head, held_class(entry))]
        rest = [entry for entry in due if entry not in gone]
        whole = sorted({held_task(entry) for entry in rest if not held_class(entry)})
        keys, store = input_keys(self.main, head, whole), read_json(self.main / KEYS_FILE) or {}
        answered = [entry for entry in rest if not held_class(entry)
                    and (store.get(held_task(entry), {}).get(keys[held_task(entry)]) or {}).get("result") == "pass"]
        run = [entry for entry in rest if entry not in answered]
        passed, failing, status, logs = [], [], None, []
        if run:
            self.place(head)
            out_path = self.dir / f"recheck-{head[:9]}.log"
            status, stamp_log = self.run_set(self.again + rerun_args(rerun_of(run, self.wt)), self.wt,
                                             loop_env(self.main, f"recheck-{head[:9]}"), out_path, self.on_start)
            logs = [stamp_log or str(out_path)]
            found = read_failures(logs[0]) if status in (RED, MASTER_RED) else []
            if status == LANDED or found:
                failing = [entry for entry in run if any(fails_entry(f, entry) for f in found)]
                passed = [entry for entry in run if entry not in failing] if all(map(by_class, found)) else []
                if new := [f for f in found if not any(fails_entry(f, entry) for entry in record["entries"])]:
                    self.open_red(head, None, new, logs, recorded_by="the held red recheck")
        closed = [(entry, "gone") for entry in gone] + [(entry, "key") for entry in answered] + [(entry, "pass") for entry in passed]
        for entry in passed:
            self.note_unmoved_pass(entry, head)

        def judge(current):
            if current is None:
                return None
            with (self.dir / "reds.jsonl").open("a") as history:
                for entry, why in closed:
                    history.write(json.dumps({**entry, "closed": now, "green": head, "opened": current.get("opened"), "recheck": why}) + "\n")
            for entry in current["entries"]:
                if any(same_entry(entry, held) for held in failing):
                    entry["checked"] = entry["confirmed"] = head
            current["entries"] = [entry for entry in current["entries"] if not any(same_entry(entry, done) for done, _ in closed)]
            return current if current["entries"] else None

        update_red(self.red_path, judge)
        if closed or failing:
            self.forget_failed_keys(head, {held_task(entry) for entry in due})
        master_log(f"event=master_red_rechecked head={head[:9]} due={len(due)} gone={len(gone)} key={len(answered)} passed={len(passed)} "
                   f"failing={len(failing)} status={status}")
        return bool(closed or failing)

    def note_unmoved_pass(self, entry, head):
        """A held class that passes at head with every input of its rerun as at its last failing run is a flake: a flake-candidates row."""
        rerun, checked = rerun_of([entry], self.wt), entry.get("checked")
        if checked and input_keys(self.main, checked, list(rerun)) == input_keys(self.main, head, list(rerun)):
            add_flake_candidates(self.main, rerun, head, self.clock(),
                                 f"red at {checked[:9]}, the held red recheck at {head[:9]} passed with no input moved")

    def forget_failed_keys(self, head, tasks):
        keys = input_keys(self.main, head, sorted(tasks))
        with key_store(self.main) as store:
            for task, key in keys.items():
                if (store.get(task, {}).get(key) or {}).get("result") == "fail":
                    del store[task][key]

    def record_cycle(self, cycle_id, n, head, status, started):
        """The cycle's row of unsynced/board/build-runs.tsv in the format of tools/build/gradle's record_run; its tools/test/verify runs name it as their parent."""
        now = self.clock()
        row = [str(int(now)), "master", cycle_id, "-", "0", "0", "0", str(int(now - started)), "local", "0", str(status), self.main.name,
               f"{head} cycle {n}", "-", "0"]
        runs = self.main / "unsynced" / "board" / "build-runs.tsv"
        runs.parent.mkdir(parents=True, exist_ok=True)
        with runs.open("a") as handle:
            handle.write("\t".join(row) + "\n")

    def place(self, head):
        place_detached(self.main, self.wt, head)

    def move_green(self, head):
        old = git(self.main, "rev-parse", "-q", "--verify", "refs/heads/green", check=False).stdout.strip()
        if old == head:
            return
        if old and git(self.main, "merge-base", "--is-ancestor", old, head, check=False).returncode:
            master_log(f"green at {old[:9]} is not behind {head[:9]}, it stays")
            return
        git(self.main, "update-ref", "-m", "master loop: full set passed", "refs/heads/green", head, old)
        master_log(f"green moved to {head[:9]}")

    def record_maps(self, head, n, cycle_id):
        master_log(f"cycle {n}: an impact map is older than {IMPACT_MAX_AGE // 3600} hours, recording them")
        queue = Queue(self.queue, self.main, record=self.record, clock=self.clock)
        return queue.record_impact(head, self.dir / f"impact-{n}.log", loop_env(self.main, cycle_id), f"cycle {n}")

    def describe(self):
        state, head = self.state(), self.head()
        running, checked = state.get("running"), state.get("checked") or {}
        if running and process_alive(running):
            return f"a loop runs (pid {running['pid']}), checking {running['head'][:9]}; master is at {head[:9]}"
        if checked.get("head") == head:
            return f"master {head[:9]}: {checked['verdict']}, log {checked['log']}"
        return f"master {head[:9]}: no verdict yet" + (f"; the last one was {checked['verdict']} at {checked['head'][:9]}" if checked else "")


def simple_class(pattern):
    return next((part for part in pattern.split(".") if part[:1].isupper()), pattern)


def impact_snapshot_select(main):
    def select(root, since):
        plan = impact_map.select(str(main / "unsynced" / "impact"), str(root), suite="desktopApp", base=since, budget=math.inf)
        if plan.skip:
            return []
        return None if plan.reason else plan.patterns
    return select


def make_loop(root, **overrides):
    options = {"command": shlex.split(os.environ.get("FRESENCE_MASTER_VERIFY", "tools/test/verify --full --all")),
               "record": shlex.split(os.environ.get("FRESENCE_TRAIN_RECORD", "tools/test/verify --record-impact")),
               "snapshots": shlex.split(os.environ.get("FRESENCE_MASTER_SNAPSHOTS", shlex.join(SNAPSHOT_RECORD))),
               "snapshot_select": impact_snapshot_select(main_checkout(root)),
               "web": shlex.split(os.environ.get("FRESENCE_MASTER_WEB", shlex.join(WEB_CHECK))),
               "recheck_hours": float(os.environ.get(RECHECK_HOURS_ENV, RECHECK_HOURS)),
               "hold_seconds": float(os.environ.get(HOLD_ENV, HOLD_SECONDS))}
    return MasterLoop(main_checkout(root), **{**options, **overrides})


def act_cli(root, dry_run):
    loop = make_loop(Path(root).resolve())
    loop.dir.mkdir(parents=True, exist_ok=True)
    with (loop.dir / "lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            master_log("a loop holds the lock, it acts on the owner clock after its cycle")
            return 0
        actions = loop.act_red_deadline(dry_run=dry_run or not autoact_enabled(), act_flakes=not dry_run)
    if not actions:
        master_log("no red entry is past its owner deadline")
    return 0


def spawn_night_bench(main, head):
    with (main / MASTER_DIR / "night-bench.log").open("a") as out:
        return subprocess.Popen([sys.executable, "-I", str(NIGHT_BENCH), str(main), head, sources_repo(main)], cwd=main, stdin=subprocess.DEVNULL,
                                stdout=out, stderr=subprocess.STDOUT, start_new_session=True)


def master_cli(root, spawn=None):
    loop = make_loop(Path(root).resolve(), live=True, night=True, night_bench=spawn_night_bench)
    if left := drain_submits(loop.main, spawn):
        master_log(f"event=queue_submits_drained count={len(left)}")
    for signum, code in ((signal.SIGTERM, 143), (signal.SIGHUP, 129)):
        signal.signal(signum, lambda *_args, code=code: sys.exit(code))
    try:
        status = loop.run()
    except KeyboardInterrupt:
        return 130
    if status is None:
        master_log("another loop holds the lock, nothing started")
    master_log(loop.describe())
    return status if status in CANCELLED else 0


def queue_dir():
    return verify_stamps.queue_dir()


def make_queue(root, **overrides):
    options = {"idle_window": float(os.environ.get("FRESENCE_TRAIN_IDLE_WINDOW", IDLE_WINDOW_SECONDS)),
               "poll": float(os.environ.get("FRESENCE_TRAIN_POLL", POLL_SECONDS)),
               "command": shlex.split(os.environ.get("FRESENCE_TRAIN_VERIFY", "tools/test/verify --full")),
               "presubmit": shlex.split(os.environ.get("FRESENCE_TRAIN_PRESUBMIT", "tools/test/verify")),
               "record": shlex.split(os.environ.get("FRESENCE_TRAIN_RECORD", "tools/test/verify --record-impact"))}
    return Queue(queue_dir(), main_checkout(root), **{**options, **overrides})


def refuse(text):
    print(f"tools/test/verify: --train: {text}", file=sys.stderr)
    return USAGE


def signing_error(root):
    if git(root, "config", "gpg.format", check=False).stdout.strip() != "ssh":
        return None
    key = git(root, "config", "--path", "user.signingkey", check=False).stdout.strip()
    path = Path(key)
    if key and not key.startswith("key::") and path.with_suffix(path.suffix + ".pub").is_file():
        path = path.with_suffix(path.suffix + ".pub")
    try:
        public = key.removeprefix("key::") if key.startswith("key::") else path.read_text()
    except OSError:
        public = ""
    fields = public.split()
    if fields and fields[0].startswith(("ssh-", "ecdsa-")):
        try:
            keys = subprocess.run(["ssh-add", "-L"], capture_output=True, text=True, timeout=5)
        except (OSError, subprocess.TimeoutExpired):
            return SIGNING_HELP
        if fields[:2] in [line.split()[:2] for line in keys.stdout.splitlines()]:
            return None
        return SIGNING_HELP
    return None


def unfit(root, head):
    """(status, message) when head cannot go on a train, else None."""
    if git(root, "rev-parse", "-q", "--verify", "refs/heads/master", check=False).returncode:
        return USAGE, "no branch master here"
    if git(root, "rev-list", "--merges", f"master..{head}").stdout.split():
        return USAGE, "the branch has merge commits, rebase them away (git rebase master)"
    if not [line for line in git(root, "cherry", "master", head).stdout.splitlines() if line.startswith("+")]:
        return LANDED, "already on master, nothing to land"
    if error := signing_error(root):
        return USAGE, error
    try:
        probe = git(root, "commit-tree", "-S", f"{head}^{{tree}}", "-p", head, "-m", "probe", check=False, timeout=5)
    except subprocess.TimeoutExpired:
        return USAGE, SIGNING_HELP
    if probe.returncode:
        return USAGE, f"{SIGNING_HELP} ({probe.stderr.strip()})"
    return None


def submit_dir(main):
    return Path(main) / SUBMIT_DIR


def pending_submits(main):
    found = submit_dir(main).glob("*.json")
    return sorted(p.stem for p in found if SUBMIT_ID.match(p.stem) and not p.with_name(f"{p.stem}.verdict.json").exists())


def live_lock(path):
    if not path.exists():
        return False
    with path.open("r") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return True
    return False


def drainable_submits(main):
    return [rid for rid in pending_submits(main) if not live_lock(submit_dir(main) / f"{rid}.lock")]


def spawn_submit(main, rid):
    return subprocess.Popen([sys.executable, "-I", __file__, "submit", "--root", str(main), "--id", rid], stdin=subprocess.DEVNULL,
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)


def submit_branch(request):
    """(branch label, None) of the request's sha, else (None, why it is dropped). The branch the request recorded wins while it holds
    the sha; a lane that switched branches since keeps its request on any other local branch that holds it."""
    root, sha = Path(request.get("root") or ""), request.get("sha") or ""
    if not root.is_dir() or git(root, "rev-parse", "--git-dir", check=False).returncode:
        return None, f"the worktree {root} is gone"
    recorded = request.get("branch") or ""
    if recorded and git(root, "merge-base", "--is-ancestor", sha, f"refs/heads/{recorded}", check=False).returncode == 0:
        return recorded, None
    holding = git(root, "branch", "--contains", sha, "--format=%(refname:short)", check=False).stdout.split()
    holding = [name for name in holding if name != TRAIN and not TRAIN_BRANCH.match(name)]
    if not holding:
        return None, f"{sha[:9]} is no longer on {recorded or 'a branch'}"
    return holding[0], None


def submit_red_entry(request, branch, verdict):
    return {"check": f"{branch} (submit {request['id']})", "kind": "submit", "line": verdict["message"], "first_red": request["sha"],
            "last_pass": request.get("base"), "commits": [], "logs": [verdict["log"]] if verdict.get("log") else [],
            "request": request["id"], "branch": branch, "root": request.get("root")}


def run_presubmit(queue, folder, request, report=log):
    """(verdict or None, "green" or None) of the request's own scoped set, run in its worktree at its sha into <id>.log and <id>.result.json.
    A worktree that moved off the sha or edits a named path leaves it to the queue, which runs the scoped set on the rebased tree."""
    root, sha, paths, rid = Path(request["root"]), request["sha"], request.get("paths") or [], request["id"]
    if not paths:
        return None, None
    out = folder / f"{rid}.log"
    if rev(root) != sha or git(root, "status", "--porcelain", "--untracked-files=all", "--", *paths).stdout.strip():
        report(f"event=submit_presubmit_deferred id={rid} sha={sha[:9]} reason=worktree_moved")
        out.write_text(f"tools/test/verify: submit_head_moved, the worktree {root} left {sha} or edits a named path; the landing queue runs the scoped set on the rebased tree\n")
        verify_stamps.submit_result(folder, rid, STALE)
        return None, None
    env = {**train_tree_env(), "FRESENCE_VERIFY_STAMPS": str(queue.main / "unsynced" / "check" / "stamps"), "FRESENCE_GRADLE_URGENT": "1"}
    status, _ = queue.run([*queue.presubmit, *paths], root, env, out, lambda _pgid: None)
    result = verify_stamps.submit_result(folder, rid, status)
    report(f"event=submit_presubmit_done id={rid} sha={sha[:9]} verdict={result['verdict']} log={out}")
    if status in (LANDED, MASTER_RED):
        return None, "green"
    if status == RED:
        failure = result["first_failure"] or "the failure is in the log"
        return {"exit": RED, "message": f"presubmit red at {sha[:9]}: {failure}; nothing landed, log {out}", "log": str(out)}, None
    if status == TIMED_OUT:
        return {"exit": TIMED_OUT, "message": f"presubmit at {sha[:9]} hit its time limit, nothing landed, log {out}", "log": str(out)}, None
    return None, None


def process_submit(queue, main, request_id, report=log):
    """The verdict of one submit request, written once to <id>.verdict.json; None when another process holds the request."""
    folder = submit_dir(main)
    lock_path = folder / f"{request_id}.lock"
    with lock_path.open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return None
        target = folder / f"{request_id}.verdict.json"
        if done := read_json(target):
            return done
        request = read_json(folder / f"{request_id}.json") or {}
        branch, why = submit_branch(request) if request.get("sha") else (None, "the request has no sha")
        verdict = {"exit": USAGE, "message": f"dropped: {why}"} if why else None
        if not verdict and (found := unfit(request["root"], request["sha"])):
            verdict = {"exit": found[0], "message": found[1]}
        passed = None
        if not verdict and not dev_only(changed_paths(main, request["sha"])):
            verdict, passed = run_presubmit(queue, folder, request, report)
        if not verdict:
            eid = queue.enqueue(request["root"], branch, request["sha"], presubmit=passed, paths=request.get("paths"))
            report(f"submit {request_id}: entry {eid}, {branch} at {request['sha'][:9]} queued")
            verdict = queue.wait(eid, report)
        verdict = {"id": request_id, "time": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(queue.clock())), "sha": request.get("sha"),
                   "branch": branch, "root": request.get("root"), **{k: v for k, v in verdict.items() if k not in ("branch", "root")}}
        if verdict["exit"] == RED:
            verdict["red"] = submit_red_entry(request, branch, verdict)
        write_json(target, verdict)
        lock_path.unlink(missing_ok=True)
        return verdict


def submit_cli(root, request_id):
    main = main_checkout(Path(root).resolve())
    for signum, code in ((signal.SIGTERM, 143), (signal.SIGHUP, 129)):
        signal.signal(signum, lambda *_args, code=code: sys.exit(code))
    verdict = process_submit(make_queue(main), main, request_id)
    if verdict is None:
        log(f"submit {request_id}: another process holds it")
        return 0
    log(f"submit {request_id}: {verdict['message']}")
    return verdict["exit"]


def drain_submits(main, spawn=None):
    spawn = spawn or (lambda rid: spawn_submit(main, rid))
    pending = drainable_submits(main)
    for rid in pending:
        spawn(rid)
    return pending


def drain_cli(root, spawn=None):
    pending = drain_submits(main_checkout(Path(root).resolve()), spawn)
    log(f"{len(pending)} submit requests handed to the queue")
    return 0


def enqueue_cli(root):
    root = Path(root).resolve()
    if git(root, "rev-parse", "-q", "--verify", "refs/heads/master", check=False).returncode:
        return refuse("no branch master here")
    if dirty := git(root, "status", "--porcelain", "--untracked-files=no").stdout.strip():
        return refuse(f"the worktree has uncommitted changes, commit them first:\n{dirty}")
    head = rev(root)
    if found := unfit(root, head):
        if found[0] == LANDED:
            print(f"tools/test/verify: --train: {found[1]}", file=sys.stderr)
            return LANDED
        return refuse(found[1])
    branch = git(root, "symbolic-ref", "--short", "-q", "HEAD", check=False).stdout.strip() or head[:9]
    queue = make_queue(root)
    arrived = queue.clock()
    eid = queue.enqueue(root, branch, head)
    log(f"entry {eid}: {branch} at {head[:9]} queued")
    for signum, code in ((signal.SIGTERM, 143), (signal.SIGHUP, 129)):
        signal.signal(signum, lambda *_args, code=code: sys.exit(code))
    try:
        verdict = queue.wait(eid)
    except KeyboardInterrupt:
        return 130
    waited = int(queue.clock() - arrived)
    print(f"tools/test/verify: train: {verdict['message']}, waited {waited}s" + (f", log {verdict['log']}" if verdict.get("log") else ""), file=sys.stderr)
    return verdict["exit"]


def main(argv):
    if argv[:1] == ["enqueue"] and len(argv) == 3 and argv[1] == "--root":
        return enqueue_cli(argv[2])
    if argv[:1] == ["master"] and len(argv) == 3 and argv[1] == "--root":
        return master_cli(argv[2])
    if argv[:2] == ["master", "--root"] and argv[3:] in (["--act-red-deadline"], ["--act-red-deadline", "--dry-run"]):
        return act_cli(argv[2], dry_run="--dry-run" in argv)
    if argv[:1] == ["submitted"] and len(argv) == 3 and argv[1] == "--root":
        return drain_cli(argv[2])
    if argv[:2] == ["submit", "--root"] and len(argv) == 5 and argv[3] == "--id":
        return submit_cli(argv[2], argv[4])
    if argv[:1] == ["status"] and len(argv) == 1:
        print("\n".join(make_queue(Path.cwd()).describe_state()))
        return 0
    sys.exit(__doc__)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
