"""Slow dev/ commands: tools/build/gradle and tools/test/verify from their run record, the rest from Claude Code transcripts.

python3 -I tools/merge/harness.py
python3 -I tools/merge/harness.py --changes [days]: each harness change with a Harness-Expect trailer, its metric over
the days before and after it landed on master.
python3 -I tools/merge/harness.py --check-expect [value ...]: exit 1 unless every value is "none" or "<metric> up|down".
python3 -I tools/merge/harness.py --runs [days]: build-runs.tsv as JSON lines with named fields, the board's group
and the ids of child runs (default 1 day).
python3 -I tools/merge/harness.py --wait [days]: seconds waited in the queue by wait_reason (the dominant reason of each run), default 7 days.
python3 -I tools/merge/harness.py --flaky [days]: tests that failed in tools/test/verify stamps, ranked by retry passes (a pass on a
gradle retry or in the master loop's flake pass) and by failures on a tree whose same task passed in another stamp (default 14 days).
python3 -I tools/merge/harness.py --value [days]: what each check costs and catches. Per check group and per class: runs, test hours from
costs.tsv, outcomes (closed red master entries, flake pass and retries, red landing tier runs, see value_table), hours per real catch;
the classes with a cost and no real catch; a last line with caught before landing, caught after landing, escaped (fix commits under client/
with a Regressed-By trailer) and unattributed (the other fixes under client/). Default 28 days.
python3 -I tools/merge/harness.py --fixes [days]: the fix: commits from 2026-12-18 with their Root-Cause, Regressed-By and No-Test trailers, a staged
test, added suppressions and the earlier fixes of the same files within 14 days (patch chains); default 28 days. Reads git only.
python3 -I tools/merge/harness.py --agents [days]: how efficient the agent workflow is, per local day (default 14) and per model, from
transcripts (main and subagent files) and git. Tokens: input, cache write, cache read, output of each assistant message (once per
message id); dollars from PRICES (USD per million tokens, the Anthropic API list prices as recalled on 2026-12-21, not fetched: check
them; a cache write is priced at the 5 minute rate, so 1 hour writes are undercounted; a model with no family in PRICES has its tokens
counted and no dollars). Commits: those of master and AGENT_BRANCHES on their author day, one per (author time, subject), so a rebased
copy of old work is not counted again. Tokens per commit
and per ticked task (a "- [ ]" -> "- [x]" of the same text in a change proposal's changes/*/tasks.md) are the day's tokens of all sessions over
that day's commits or ticks; tool calls per commit likewise. Author round trips: AskUserQuestion calls and pick.py runs (not --save),
wait minutes from the call to its answer (a pick run in the background ends at its task notification); a wait over 4 hours means the
author was away and counts as a trip with no minutes. Subagents without a commit: subagent transcripts with an Edit, Write or
NotebookEdit call and no `git commit` call, by the day they started; read-only subagents are not counted. Quality: red master
entries opened that day (reds.jsonl, as --changes) per commit, and commits whose subject starts with revert; the catches of --value
are not repeated. A day marker is a commit with a Harness-Expect trailer other than none (expected_changes, as --changes).
Left out: the same test class rerun on the same sha. build-runs.tsv keeps no tree or sha and the transcript commands carry none, so a
rerun cannot be told from a run of a changed tree.
Task kind: tokens cannot be split between commits of one day from the day totals, so a transcript's tokens are shared evenly among
its `git commit` calls whose command shows a Conventional Commits type (fix, feat, test, refactor; harness when every COMMIT_PATHS
path is under dev/, .claude/ or CLAUDE.md), each credited to the day of its call; "Mtok/c" of a kind is that sum over those calls,
so a session that commits one fix after hours of other work charges all of it to the fix. Attempted commits, not landed ones.
Code survival: of product commits (product_files, as --fixes) committed 7 to 21 days ago, the share that no revert commit names (by
sha or subject) and that no fix touching the same product files followed within 14 days (the chain rule of --fixes, file level, not
lines; the window is whatever has passed for the newest ones). Shown on the day the commit was made, not landed; other days show -.
Author interventions: user turns of the main transcripts that are not tool results, meta or system text (starting with "<" or "[")
plus AskUserQuestion calls plus answered pick runs, per ticked task (int/t) and per fix or feat commit of that day
(int/ff). A human message that begins with "<" or "[" is missed; subagent prompts are not author turns and are skipped.
The board's Agents page (agents_page, GET /_agents) adds: the agent metrics (AGENT_METRICS, valid Harness-Expect names) of the last 7
complete days against the 7 before, the 14 day changes with their metric 3 complete days before and after (change_rows, as --changes),
tokens by session, role (main session, orchestrator generation, lane subagent, other subagent by the agentType of the subagent's
meta.json) and model, and lane build time from build-runs.tsv; the share of runs that re-stored the configuration cache is read from
the run logs, which tools/build/gradle keeps 3 days.
"""
import glob
import itertools
import json
import os
import pathlib
import re
import statistics
import subprocess
import sys
import threading
import time
from collections import Counter, defaultdict
from datetime import datetime

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path[:0] = [str(pathlib.Path(__file__).resolve().parents[1] / name) for name in ("test", "build")]
import build_digest  # noqa: E402
import impact_map  # noqa: E402
import offload_hosts  # noqa: E402
import verify_scope  # noqa: E402
import verify_stamps  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parents[2]
TRANSCRIPTS = os.path.expanduser("~/.claude/projects/" + re.sub(r"[^A-Za-z0-9]", "-", str(ROOT)))
CACHE = ROOT / "unsynced/board/harness-cache.json"
CACHE_VERSION = 7
SCAN_DAYS = 20
WEEK_S = 7 * 86400
RESCAN_S = 30 * 60
MAX_RUN_S = 4 * 3600
SLOW_TOTAL_S = 30 * 60
GROWTH = 1.5
GROWTH_MIN_CALLS = 10
SHOWN = 3
SAMPLES = 3
COMMAND_CHARS = 200
WAIT_ON_PURPOSE = ("tools/run/android battery", "tools/run/android bench", "tools/run/android record", "dev/board")
DEV_CALL = re.compile(r"(?:^|[;&|(\n]|\$\()\s*(?:\w+=\S*\s+)*(?:time\s+)?(?:[\w./-]*/)?dev/([a-z][\w.-]*)(?:\s+([:\w-]+))?", re.M)
GRADLE_TASK = re.compile(r":\w+:\w+")
RENDER_TASK = re.compile(r"render\w*")
UI_PART_TASK = re.compile(r"(:screens:jvmTest)[A-Z]\w*")
BACKGROUND_NOTE = "moved to the background"
TASK_DONE = re.compile(r"<tool-use-id>(\S+?)</tool-use-id>")
ALWAYS_ON_HOST = ("win",)
RECORDED = ("gradle", "verify")
RUNS = ROOT / "unsynced/board/build-runs.tsv"
STAMPS = ROOT / "unsynced/check/stamps"
RUN_FIELDS = ("end", "command", "id", "parent", "slot_wait", "memory_wait", "dir_wait", "seconds", "host", "heavy", "status",
              "checkout", "args", "peak_mb", "slept_seconds", "retry", "wait_reason", "lock_holders", "wait_detail", "cpu_seconds", "tree_hash")
OLD_RUN_FIELDS = len(RUN_FIELDS) - 8
TREE_HASH = re.compile(r"^[0-9a-f]{40}$")
NO_WAIT_REASON = "-"
HOUR_S = 3600
INPUT_PRICE_WEIGHTS = {"input_tokens": 1, "cache_read_input_tokens": 0.1, "cache_creation_input_tokens": 1.25, "output_tokens": 5}
FAILED = {1, 2, 3}
INCONCLUSIVE = {4, 75, 124}
CANCELLED = {130, 141, 143}
METRICS = {
    "verify_seconds": "median seconds of a tools/test/verify that ran to a verdict",
    "gradle_seconds": "median seconds of a tools/build/gradle outside tools/test/verify that ran to a verdict",
    "queue_wait": "median seconds a tools/build/gradle or tools/test/verify waited in the queue",
    "red_share": "share of finished tools/test/verify runs that failed",
    "inconclusive_share": "share of finished tools/test/verify runs ending 4, 75 or 124",
    "tier_wait": "median seconds a landing tier tools/test/verify waited in the queue",
    "verdict_minutes": "p90 minutes from a commit reaching master to the end of the first master loop cycle that contains it",
    "red_window_minutes": "median minutes a red master record stayed open",
    "land_minutes": "median minutes from a commit to master",
    "offload_host_down": "offload_host_down events per day in the offload journal (a host found unreachable)",
    "build_minutes_per_commit": "tools/build/gradle and tools/test/verify minutes per commit landed on master",
    "snapshot_records_per_commit": "recordRoborazzi runs per commit landed on master",
    "tokens_per_commit": "Claude Code tokens (input-price equivalents) per commit landed on master",
    "tool_calls_per_commit": "Claude Code tool calls per commit landed on master",
}
EXPECT_KEY = "Harness-Expect"
EXPECTED_BEFORE_TRAILER = {
    "caeef7e24": ("red_share down",),
    "bd053eb7a": ("tokens_per_commit down", "land_minutes down"),
}
CHANGE_DAYS = 3
CHANGE_LIST_DAYS = 14
NOISE = 0.1
MIN_RUNS = 8
MIN_COMMITS = 5
MIN_RECORDS = 2
LOOP_COMMAND = "master"
SHA = re.compile(r"\b[0-9a-f]{40}\b")
REDS = ROOT / "unsynced/check/master/reds.jsonl"
COSTS = ROOT / "unsynced/check/costs.tsv"
VALUE_DAYS = 28
VALUE_IDLE_SHOWN = 30
TIER_FOLLOW_S = 8 * HOUR_S
CATCHES = ("caught before landing", "caught after landing")
OUTCOMES = (*CATCHES, "test was wrong", "went away", "flaky", "own test", "own test or style", "typo", "unknown")
CLIENT_DIRS = ("client/", "app/")
PRODUCT_DIRS = (*CLIENT_DIRS, "agent/", "server/", "protocol/")
TEST_FILE = re.compile(r"Test\.kt$|_test\.go$|/src/[A-Za-z]*([Tt]est|[Ss]napshot|[Aa]udit)[A-Za-z]*/")
NOT_PRODUCT = re.compile(r"\.md$|(^|/)\.editorconfig$|snapshots\.manifest$|(^|/)(slow|nightly)-tests\.txt$|baseline")
FIX_SUBJECT = re.compile(r"^fix(\([^)]*\))?!?:")
FIX_START = datetime(2026, 12, 18).timestamp()
FIX_CHAIN_S = 14 * 86400
CODE_DIRS = (*CLIENT_DIRS, "agent/", "server/", "protocol/")
CODE_SUFFIXES = (".kt", ".kts", ".go")
SUPPRESSION = re.compile(r"@Suppress|@Ignore|Thread\.sleep|\bdelay\(|!!")


def epoch(stamp):
    return datetime.fromisoformat(stamp.replace("Z", "+00:00")).timestamp()


def group_of(command, name, sub):
    if name == "gradle":
        tasks = {UI_PART_TASK.sub(r"\1Parts", RENDER_TASK.sub("render", t)) for t in GRADLE_TASK.findall(command)}
        sub = " ".join(sorted(tasks))[:70]
    elif name == "verify":
        sub = "full" if " -- " not in command else ("go" if re.search(r"--\s+go\s*$", command) else "tasks")
    return f"dev/{name} {sub}".strip()


def scan_file(path):
    uses, done, backgrounded, messages = {}, {}, set(), {}
    usage = defaultdict(lambda: [0, 0])
    with open(path, errors="replace") as lines:
        for line in lines:
            if '"tool_use' not in line and "task-notification" not in line and '"usage"' not in line:
                continue
            try:
                entry = json.loads(line)
            except ValueError:
                continue
            message = entry.get("message") or {}
            stamp, content = entry.get("timestamp"), message.get("content")
            if stamp and isinstance(message.get("usage"), dict) and message.get("id"):
                messages[message["id"]] = (stamp, message["usage"])
            if "task-notification" in line:
                for tool_id in TASK_DONE.findall(line):
                    done.setdefault(tool_id + "#bg", stamp)
            if not isinstance(content, list):
                continue
            for block in content or []:
                if not isinstance(block, dict):
                    continue
                if block.get("type") == "tool_use" and stamp:
                    usage[int(epoch(stamp) // HOUR_S)][1] += 1
                if block.get("type") == "tool_use" and block.get("name") == "Bash":
                    args = block.get("input", {})
                    uses[block["id"]] = (stamp, args.get("command", ""), bool(args.get("run_in_background")))
                elif block.get("type") == "tool_result":
                    tool_id = block.get("tool_use_id")
                    done.setdefault(tool_id, stamp)
                    if BACKGROUND_NOTE in json.dumps(block.get("content"))[:400]:
                        backgrounded.add(tool_id)
    rows = []
    for tool_id, (start, command, background) in uses.items():
        end = done.get(tool_id + "#bg") if background or tool_id in backgrounded else done.get(tool_id)
        call = DEV_CALL.search(command)
        if not (end and start and call) or call[1] == "plan" or call[1] in RECORDED:
            continue
        seconds = epoch(end) - epoch(start)
        if 0 <= seconds < MAX_RUN_S:
            host = seconds if call[1] in ALWAYS_ON_HOST else 0
            rows.append([group_of(command, call[1], call[2] or ""), seconds, epoch(end), command[call.start(1) - len("dev/"):][:COMMAND_CHARS], host])
    for stamp, counts in messages.values():
        usage[int(epoch(stamp) // HOUR_S)][0] += sum((counts.get(k) or 0) * w for k, w in INPUT_PRICE_WEIGHTS.items())
    return rows, {str(hour): counts for hour, counts in usage.items()}


def load_cache():
    try:
        cache = json.loads(CACHE.read_text())
        if cache["version"] == CACHE_VERSION:
            return cache
    except (OSError, ValueError, KeyError):
        pass
    return {"version": CACHE_VERSION, "scanned": 0, "files": {}}


def session_of(path):
    return os.path.basename(os.path.dirname(os.path.dirname(path)) if "/subagents/" in path else path).removesuffix(".jsonl")


def role_of(path):
    if "/subagents/" not in path:
        return "main session"
    try:
        kind = json.loads(pathlib.Path(path.removesuffix(".jsonl") + ".meta.json").read_text()).get("agentType")
    except (OSError, ValueError):
        kind = None
    return ROLE_OF_AGENT_TYPE.get(kind, "other subagent")


def scan():
    cache = load_cache()
    horizon = time.time() - SCAN_DAYS * 86400
    paths = glob.glob(TRANSCRIPTS + "/*.jsonl") + glob.glob(TRANSCRIPTS + "/*/subagents/*.jsonl")
    files = {}
    for path in paths:
        try:
            info = os.stat(path)
        except OSError:
            continue
        if info.st_mtime < horizon:
            continue
        key = [info.st_mtime_ns, info.st_size]
        saved = cache["files"].get(path)
        if saved and saved["key"] == key:
            files[path] = saved
            continue
        try:
            rows, usage = scan_file(path)
            files[path] = {"key": key, "rows": rows, "usage": usage, "agent": agent_file(path), "subagent": "/subagents/" in path,
                           "role": role_of(path), "session": session_of(path)}
        except OSError as err:
            print(f"board_harness_scan_failed path={path} error={err}", file=sys.stderr)
    cache = {"version": CACHE_VERSION, "scanned": time.time(), "files": files}
    CACHE.parent.mkdir(parents=True, exist_ok=True)
    CACHE.write_text(json.dumps(cache))
    return cache


def percentile(sorted_values, share):
    return sorted_values[min(len(sorted_values) - 1, int(len(sorted_values) * share))]


def summary(times, waits=()):
    times = sorted(times)
    total = sum(times)
    return {"calls": len(times), "total": total, "median": statistics.median(times) if times else 0,
            "p90": percentile(times, 0.9) if times else 0, "wait_share": sum(waits) / total if total else 0}


def recorded_runs(path=None):
    try:
        lines = (path or RUNS).read_text().splitlines()
    except OSError:
        return
    for line in lines:
        fields = line.split("\t")
        if not OLD_RUN_FIELDS <= len(fields) <= len(RUN_FIELDS):
            continue
        run = {"peak_mb": "-", "slept_seconds": 0, "retry": "-", "wait_reason": NO_WAIT_REASON, "lock_holders": "-", "wait_detail": "-", "cpu_seconds": "-", "tree_hash": "-", **dict(zip(RUN_FIELDS, fields))}
        try:
            for key in ("end", "slot_wait", "memory_wait", "dir_wait", "seconds", "slept_seconds"):
                run[key] = float(run[key])
        except ValueError:
            continue
        if not TREE_HASH.match(run["tree_hash"]):
            run["tree_hash"] = "-"
        run["wait"] = run["slot_wait"] + run["memory_wait"] + run["dir_wait"]
        yield run


def recorded_rows(path=None):
    for run in recorded_runs(path):
        if run["parent"] == "-":
            command = f"dev/{run['command']} {run['args']}"[:COMMAND_CHARS]
            yield [group_of(command, run["command"], ""), run["seconds"] + run["wait"], run["end"], command, 0, run["wait"]]


def groups(cache, now=None, runs=None):
    now = now or time.time()
    weeks = defaultdict(lambda: ([], [], [], []))
    rows = [row + [0] for saved in cache["files"].values() for row in saved["rows"]]
    for name, seconds, end, command, _, wait in rows + list(recorded_rows(runs)):
        age = now - end
        if age < WEEK_S:
            weeks[name][0].append(seconds)
            weeks[name][2].append((end, command))
            weeks[name][3].append(wait)
        elif age < 2 * WEEK_S:
            weeks[name][1].append(seconds)
    found = []
    for name, (this, previous, samples, waits) in weeks.items():
        if any(name == w or name.startswith(w + " ") for w in WAIT_ON_PURPOSE) or not this:
            continue
        week, before = summary(this, waits), summary(previous)
        growth = week["median"] / before["median"] if before["median"] else None
        grew = bool(growth) and growth >= GROWTH and min(week["calls"], before["calls"]) >= GROWTH_MIN_CALLS
        if week["total"] >= SLOW_TOTAL_S or grew:
            found.append({"name": name, "slug": re.sub(r"\W+", "-", name).strip("-"), **week,
                          "growth": growth if grew else None, "previous": before,
                          "samples": [c for _, c in sorted(samples, reverse=True)[:SAMPLES]]})
    return sorted(found, key=lambda g: -g["total"])


state = {"cache": None, "groups": [], "scanned": 0, "loaded": False, "running": False}
lock = threading.Lock()


def refresh():
    try:
        cache = scan()
        with lock:
            state.update(cache=cache, groups=groups(cache), scanned=cache["scanned"])
    except Exception as err:
        print(f"board_harness_refresh_failed error={err}", file=sys.stderr)
    finally:
        state["running"] = False


def slow_groups():
    with lock:
        if not state["loaded"]:
            cache = load_cache()
            state.update(cache=cache, groups=groups(cache), scanned=cache["scanned"], loaded=True)
        if time.time() - state["scanned"] >= RESCAN_S and not state["running"]:
            state["running"] = True
            threading.Thread(target=refresh, daemon=True).start()
        return state["groups"][:SHOWN]


def run_dump(days, now=None, runs=None):
    since = (now or time.time()) - days * 86400
    found = [run for run in recorded_runs(runs) if run["end"] >= since]
    children = defaultdict(list)
    for run in found:
        if run["parent"] != "-":
            children[run["parent"]].append(run["id"])
    for run in found:
        command = f"dev/{run['command']} {run['args']}"
        yield {**run, "group": group_of(command, run["command"], ""), "children": children[run["id"]]}


def wait_by_reason(runs, start, end):
    """(seconds waited, runs) per wait_reason of the top-level runs in the window; a run's whole wait goes to its dominant reason, "-" is a row written before the column or by tools/test/verify; a gate wait is keyed "<reason>:<detail>" (gate:mem, gate:load, lane_cap:lane) when the row names what the gate waited on."""
    totals = defaultdict(lambda: [0, 0])
    for run in runs:
        if run["parent"] == "-" and run["host"] != "reused" and start <= run["end"] < end and run["wait"]:
            key = run["wait_reason"] if run["wait_detail"] == "-" else f"{run['wait_reason']}:{run['wait_detail']}"
            totals[key][0] += run["wait"]
            totals[key][1] += 1
    return dict(sorted(totals.items(), key=lambda item: -item[1][0]))


def stamp_records(since, stamps=None):
    """(stamp, its time, its log text) of every stamp from since on whose log is still there, oldest id first."""
    for path in sorted(pathlib.Path(stamps or STAMPS).glob("*.json")):
        try:
            stamp = json.loads(path.read_text())
            at = epoch(stamp["time"])
            if at < since:
                continue
            text = path.with_suffix(".log").read_text(errors="replace")
        except (OSError, ValueError, KeyError):
            continue
        yield stamp, at, text


def flaky_tests(days, now=None, stamps=None):
    since = (now or time.time()) - days * 86400
    green, failures, dropped = defaultdict(set), [], []
    for stamp, _, text in stamp_records(since, stamps):
        for task, result in stamp.get("results", {}).items():
            if result == "pass":
                green[stamp["tree"]].add(task)
        found, failed = build_digest.parse(text)
        test_tasks = {t for t in failed if "test" in t.lower()}
        failures += [(stamp["tree"], {f.task} if f.task else test_tasks, f) for f in found if f.kind in ("test", "flaky")]
        dropped += [entry["name"] for entry in stamp.get("flaky", []) if entry.get("kind") == "test" and entry.get("name")]
    tests = defaultdict(lambda: {"failed": 0, "retried": 0, "green_same_tree": 0, "tasks": set()})
    for name in dropped:
        tests[name]["retried"] += 1
    for tree, tasks, f in failures:
        test = tests[f.name]
        if f.kind == "flaky":
            test["retried"] += 1
            continue
        test["failed"] += 1
        test["tasks"] |= tasks
        test["green_same_tree"] += bool(tasks & green[tree])
    ranked = [{"test": name, **t, "tasks": sorted(t["tasks"])} for name, t in tests.items()]
    return sorted(ranked, key=lambda t: (t["green_same_tree"] + t["retried"], t["failed"]), reverse=True)


def simple_class(name):
    return re.sub(r"\[\w+\]$|\$.*$", "", name.split(" > ")[0].rsplit(".", 1)[-1])


def failure_class(kind, task, name, class_tasks):
    """(check group, class) a failure is counted under: a test under its gradle task and simple class name, any other kind under its task and kind."""
    if kind == "test":
        simple = simple_class(name)
        return task or class_tasks.get(simple) or "unknown", simple
    return task or kind, kind


def is_product(path):
    return path.startswith(PRODUCT_DIRS) and not TEST_FILE.search(path) and not NOT_PRODUCT.search(path)


def entry_outcome(files_by_commit, touches):
    """The outcome of a closed red entry from the files of the commits between its first red head and the green head."""
    touched = [path for files in files_by_commit for path in files if touches(path)]
    if not touched:
        return "went away"
    return "caught after landing" if any(is_product(path) for path in touched) else "test was wrong"


def tier_outcome(kind, simple, change, differing):
    """The outcome of a red landing tier run by the paths it named (change) and the files its tree differs from the next green tree in (differing)."""
    if differing is None:
        return "unknown"
    if kind in ("compile", "ktlint"):
        return "typo"
    if kind == "test" and any(pathlib.PurePath(path).stem == simple for path in change):
        return "own test"
    if not differing:
        return "unknown"
    return "caught before landing" if any(is_product(path) for path in differing) else "own test or style"


class GitOps:
    def __init__(self):
        self.maps = {}

    def commits_between(self, old, new):
        return git("rev-list", f"{old}..{new}").split()

    def files_of(self, sha):
        return set(git("show", "--no-renames", "--format=", "--name-only", sha).splitlines()) - {""}

    def tree_diff(self, old, new):
        done = subprocess.run(["git", "-C", str(ROOT), "diff-tree", "-r", "--name-only", "--no-renames", old, new],
                              capture_output=True, text=True, check=False)
        return None if done.returncode else set(done.stdout.split("\n")) - {""}

    def loaded_files(self, simple, task):
        suite = "desktopApp" if task.startswith(":desktopApp:") else "ui" if task.startswith(":screens:") else None
        if not suite:
            return set()
        if suite not in self.maps:
            self.maps[suite] = impact_map.load_map(str(ROOT / "unsynced/impact"), str(ROOT), suite)[0] or {"classes": {}}
        return {path for key, entry in self.maps[suite].get("classes", {}).items() if key.rsplit(".", 1)[-1] == simple
                for path in entry.get("files", [])}

    def touches(self, entry):
        """A predicate on repo paths: the files the failed class loaded and its own file, else the files of the failed check's module or Go tree."""
        task, _, rest = build_digest.recorded_check(entry).partition(" ")
        if entry.get("kind") == "test":
            simple = simple_class(rest.rsplit(".", 1)[0])
            loaded = self.loaded_files(simple, task)
            return lambda path: pathlib.PurePath(path).stem == simple or path in loaded
        if entry.get("kind") == "go":
            return lambda path: path.startswith(verify_stamps.GO_PREFIXES) or path in verify_stamps.GO_FILES
        named = rest.split(":")[0]
        parts = task.split(":")
        module = parts[1] if task.startswith(":") and len(parts) > 2 else None
        return lambda path: bool(named and (path == named or named.endswith("/" + path))) or bool(module and verify_scope.module_of(path) == module)


def read_red_entries(path=None):
    try:
        lines = (path or REDS).read_text().splitlines()
    except OSError:
        return []
    entries = []
    for line in lines:
        try:
            entry = json.loads(line)
            entry["closed"] = float(entry["closed"])
            entries.append(entry)
        except (ValueError, KeyError, TypeError):
            continue
    return entries


def read_costs(since, path=None):
    """Test seconds and run counts per (task, class) of the class rows of costs.tsv from since on, failed classes included: they cost hours too."""
    seconds, runs = defaultdict(float), defaultdict(int)
    try:
        lines = (path or COSTS).read_text().splitlines()
    except OSError:
        return seconds, runs
    for fields, class_seconds in impact_map.cost_class_rows(lines):
        try:
            if epoch(fields[0]) < since:
                continue
        except ValueError:
            continue
        key = (fields[3], simple_class(fields[4]))
        seconds[key] += class_seconds
        runs[key] += 1
    return seconds, runs


def entry_outcomes(entries, since, ops, class_tasks):
    for entry in entries:
        if entry["closed"] < since:
            continue
        task, _, rest = build_digest.recorded_check(entry).partition(" ")
        group, cls = failure_class(entry.get("kind"), task if task.startswith(":") else "", rest.rsplit(".", 1)[0], class_tasks)
        if not entry.get("first_red") or not entry.get("green"):
            yield group, cls, "unknown"
            continue
        files = [ops.files_of(sha) for sha in ops.commits_between(entry["first_red"], entry["green"])]
        yield group, cls, entry_outcome(files, ops.touches(entry))


def flaky_outcomes(records, since, class_tasks):
    for stamp, at, text in records:
        if at < since:
            continue
        seen = set()
        for entry in stamp.get("flaky", []):
            task = build_digest.recorded_check(entry).split(" ")[0]
            seen.add(failure_class(entry.get("kind"), task if task.startswith(":") else "", entry.get("name", ""), class_tasks))
        for f in build_digest.failures(text)[1]:
            seen.add(failure_class("test", f.task, f.name, class_tasks))
        for group, cls in sorted(seen):
            yield group, cls, "flaky"


def tier_outcomes(records, since, ops, class_tasks):
    ordered = sorted(records, key=lambda record: record[1])
    for i, (stamp, at, text) in enumerate(ordered):
        if at < since or int(stamp.get("status", 0)) not in FAILED or not stamp.get("paths"):
            continue
        change = set(stamp["paths"])
        green = None
        for later, later_at, _ in ordered[i + 1:]:
            if later_at - at > TIER_FOLLOW_S:
                break
            if int(later.get("status", 1)) == 0 and change & set(later.get("paths") or ()):
                green = later
                break
        new = build_digest.against_master(text, (stamp.get("against") or {}).get("entries") or [])[0]
        differing = ops.tree_diff(stamp["tree"], green["tree"]) if green else None
        outcomes = {failure_class(f.kind, f.task, f.name, class_tasks): tier_outcome(f.kind, simple_class(f.name), change, differing) for f in new}
        for (group, cls), outcome in outcomes.items():
            yield group, cls, outcome


def fix_counts(log):
    """(escaped, unattributed) fixes under CLIENT_DIRS in the output of fix_log."""
    escaped = unattributed = 0
    for record in log.split("\x1e"):
        fields = record.split("\x00", 3)
        if len(fields) != 4 or not FIX_SUBJECT.match(fields[1]):
            continue
        if not any(path.strip().startswith(CLIENT_DIRS) for path in fields[3].splitlines()):
            continue
        if fields[2].strip():
            escaped += 1
        else:
            unattributed += 1
    return escaped, unattributed


def fix_log(since):
    return git("log", "master", "--no-merges", f"--since={int(since)}", "--name-only",
               "--format=%x1e%H%x00%s%x00%(trailers:key=Regressed-By,valueonly,separator=%x01)%x00")


def fixes_log(since):
    return git("log", "master", "--no-merges", f"--since={int(since)}", "-p", "-U0", "--format=%x1e%H%x00%ct%x00%s%x00"
               "%(trailers:key=Root-Cause,valueonly,separator=%x01)%x00%(trailers:key=Regressed-By,valueonly,separator=%x01)%x00"
               "%(trailers:key=No-Test,valueonly,separator=%x01)%x00")


def parse_fix(record):
    fields = record.split("\x00", 6)
    if len(fields) != 7 or not FIX_SUBJECT.match(fields[2]):
        return None
    files, suppressions, current = [], 0, None
    for line in fields[6].splitlines():
        if line.startswith("diff --git a/"):
            current = line[len("diff --git a/"):].split(" b/")[0]
            files.append(current)
        elif line.startswith("+") and not line.startswith("+++") and current and current.startswith(PRODUCT_DIRS):
            suppressions += len(SUPPRESSION.findall(line))
    return {"sha": fields[0], "time": int(fields[1]), "subject": fields[2], "root": fields[3].strip() or "none",
            "regressed": fields[4].strip() or "none", "no_test": fields[5].strip() or "none", "suppressions": suppressions,
            "files": files, "has_test": any(TEST_FILE.search(f) for f in files),
            "code": any(f.startswith(CODE_DIRS) and f.endswith(CODE_SUFFIXES) for f in files)}


def product_files(files):
    return {f for f in files if f.startswith(PRODUCT_DIRS) and not TEST_FILE.search(f) and not NOT_PRODUCT.search(f)}


def fix_rows(log, start, now, days):
    """The fixes of master from start on with their quality signals; rows are the ones of the last days, chains count all from start."""
    fixes = sorted((f for f in map(parse_fix, log.split("\x1e")) if f and f["time"] >= start), key=lambda f: f["time"])
    parent = list(range(len(fixes)))

    def find(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i

    for i, fix in enumerate(fixes):
        mine = product_files(fix["files"])
        fix["chain"] = [e["sha"] for e in reversed(fixes[:i]) if fix["time"] - e["time"] <= FIX_CHAIN_S and mine & set(e["files"])]
        for sha in fix["chain"]:
            parent[find(i)] = find(next(j for j, e in enumerate(fixes) if e["sha"] == sha))
    sizes = Counter(find(i) for i in range(len(fixes)))
    shown = [f for f in reversed(fixes) if f["time"] >= now - days * 86400]
    return {"rows": shown, "missing_root": sum(1 for f in shown if f["code"] and f["root"] == "none"),
            "suppressed": sum(1 for f in shown if f["suppressions"]),
            "chains": sum(1 for n in sizes.values() if n > 1), "longest": max(sizes.values(), default=0)}


def fix_lines(listing):
    lines = [f"{'sha':9} {'day':10} {'code':4} {'test':4} {'supp':>4} {'regressed':9} {'no-test':8} subject / root cause / chain"]
    for f in listing["rows"]:
        day = datetime.fromtimestamp(f["time"]).strftime("%Y-%m-%d")
        lines.append(f"{f['sha'][:8]:9} {day} {'yes' if f['code'] else 'no':4} {'yes' if f['has_test'] else 'no':4} {f['suppressions']:4} "
                     f"{f['regressed'][:9]:9} {f['no_test'][:8]:8} {f['subject']}")
        lines.append(f"{'':9} root cause: {f['root']}" + (f"; after {', '.join(s[:8] for s in f['chain'])}" if f["chain"] else ""))
    lines += ["", f"fixes {len(listing['rows'])}, code fixes without a root cause {listing['missing_root']}, "
              f"with suppressions {listing['suppressed']}, chains {listing['chains']}, longest {listing['longest']}"]
    return lines


def value_table(days, now=None, stamps=None, costs=None, reds=None, ops=None, fixes=None):
    """Per (check group, class): runs, test seconds, outcome counts; per group the stamps that ran it; then the escaped and unattributed fixes."""
    since = (now or time.time()) - days * 86400
    ops = ops or GitOps()
    records = list(stamp_records(since - TIER_FOLLOW_S, stamps))
    seconds, runs = read_costs(since, costs)
    class_tasks = {cls: task for task, cls in seconds}
    outcomes = defaultdict(Counter)
    for group, cls, outcome in itertools.chain(entry_outcomes(read_red_entries(reds), since, ops, class_tasks),
                                               flaky_outcomes(records, since, class_tasks), tier_outcomes(records, since, ops, class_tasks)):
        outcomes[(group, cls)][outcome] += 1
    group_runs = Counter(task for stamp, at, _ in records if at >= since for task in stamp.get("results", {}))
    classes = {key: {"runs": runs[key], "seconds": seconds[key], "outcomes": outcomes[key]}
               for key in {*seconds, *outcomes}}
    groups = {}
    for (group, _), row in classes.items():
        total = groups.setdefault(group, {"runs": group_runs[group], "seconds": 0.0, "outcomes": Counter()})
        total["seconds"] += row["seconds"]
        total["outcomes"] += row["outcomes"]
    for group in group_runs.keys() - groups.keys():
        groups[group] = {"runs": group_runs[group], "seconds": 0.0, "outcomes": Counter()}
    escaped, unattributed = fix_counts(fix_log(since) if fixes is None else fixes)
    return {"groups": groups, "classes": classes, "escaped": escaped, "unattributed": unattributed}


def real_catches(row):
    return sum(row["outcomes"][name] for name in CATCHES)


def value_row(name, row):
    catches = real_catches(row)
    hours = row["seconds"] / HOUR_S
    per_catch = f"{hours / catches:.2f}h/catch" if catches else "-"
    counts = ", ".join(f"{name} {row['outcomes'][name]}" for name in OUTCOMES if row["outcomes"][name])
    return f"{name[:52]:52} {row['runs']:5} {hours:7.2f}h {per_catch:>12}  {counts}"


def value_lines(table, days):
    groups, classes = table["groups"], table["classes"]
    head = f"{'':52} {'runs':>5} {'cost':>8} {'per catch':>12}  outcomes"
    lines = [f"check groups, last {days} days", head]
    lines += [value_row(name, row) for name, row in sorted(groups.items(), key=lambda g: -g[1]["seconds"])]
    judged = sorted(((key, row) for key, row in classes.items() if sum(row["outcomes"].values())), key=lambda c: -c[1]["seconds"])
    lines += ["", "classes with an outcome", head]
    lines += [value_row(f"{group} {cls}", row) for (group, cls), row in judged]
    idle = sorted(((key, row) for key, row in classes.items() if row["seconds"] and not real_catches(row)), key=lambda c: -c[1]["seconds"])
    lines += ["", f"classes with a cost and no real catch ({len(idle)}, the {VALUE_IDLE_SHOWN} costliest)", head]
    lines += [value_row(f"{group} {cls}", row) for (group, cls), row in idle[:VALUE_IDLE_SHOWN]]
    before = sum(row["outcomes"]["caught before landing"] for row in groups.values())
    after = sum(row["outcomes"]["caught after landing"] for row in groups.values())
    lines += ["", f"caught before landing {before}, caught after landing {after}, escaped {table['escaped']}, unattributed {table['unattributed']}"]
    return lines


def prompt(group):
    growth = f", median grew {group['growth']:.1f}x from {group['previous']['median']:.0f}s" if group["growth"] else ""
    samples = "\n".join(f"- {c}" for c in group["samples"])
    return (f"The board flags {group['name']} as slow in Claude Code sessions over the last 7 days: "
            f"{group['calls']} calls, {group['total'] / 60:.0f} min total, median {group['median']:.0f}s, "
            f"p90 {group['p90']:.0f}s{growth}, {group['wait_share']:.0%} of it waiting in the queue.\nRecent command lines:\n{samples}\n\n"
            "Find where the time goes (gradle --profile, timing the script's phases), propose and apply the fix "
            "in dev/ or the build config, measure before and after, update the testbed notes in the private notes checkout (CLAUDE.local.md). A change of command "
            "behaviour or a new surface is proposed to the user first.")


def expect_errors(values):
    if not values:
        return [f"no {EXPECT_KEY} trailer"]
    errors = []
    for value in values:
        metric, _, direction = value.strip().partition(" ")
        if value.strip() != "none" and (metric not in METRICS or direction not in ("up", "down")):
            errors.append(f"{EXPECT_KEY}: {value.strip()} is not \"none\" or \"<metric> up|down\"")
    return errors


def git(*args):
    return subprocess.run(["git", "-C", str(ROOT), *args], capture_output=True, text=True, check=False).stdout


def reflog_moves():
    moves = []
    for line in git("reflog", "master", "--date=unix", "--format=%H %gd").splitlines():
        sha, _, ref = line.partition(" ")
        stamp = re.search(r"@\{(\d+)\}", ref)
        if stamp:
            moves.append((sha, int(stamp[1])))
    return moves


def landings(since, moves=None):
    """(sha, land epoch, author epoch) of each commit the master reflog moved onto master after since."""
    moves = reflog_moves() if moves is None else moves
    landed, seen = [], set()
    for (new, at), (old, _) in itertools.pairwise(moves):
        if at < since:
            break
        for commit in git("log", "--no-merges", "--format=%H %at", f"{old}..{new}").splitlines():
            sha, author = commit.split()
            if sha not in seen:
                seen.add(sha)
                landed.append((sha, at, int(author)))
    return landed


def is_tier_run(run):
    return run["command"] == "verify" and "--at" not in run["args"].split()


def cycle_ends(runs, moves):
    """(end epoch, head sha) of each master loop cycle, oldest first. A row names its head in its args, else the head is master as of its start."""
    cycles = []
    for run in runs:
        if run["command"] != LOOP_COMMAND or run["parent"] != "-":
            continue
        named = SHA.search(run["args"])
        head = named[0] if named else next((sha for sha, at in moves if at <= run["end"] - run["seconds"]), None)
        if head:
            cycles.append((run["end"], head))
    return sorted(cycles)


def git_contains(sha, head):
    return subprocess.run(["git", "-C", str(ROOT), "merge-base", "--is-ancestor", sha, head], capture_output=True).returncode == 0


def verdict_minutes(landed, cycles, start, end, contains):
    waits = []
    for sha, land, _ in landed:
        if not start <= land < end:
            continue
        cycle_end = next((at for at, head in cycles if at >= land and contains(sha, head)), None)
        if cycle_end is not None:
            waits.append((cycle_end - land) / 60)
    return waits


def read_reds(path=None):
    try:
        lines = (path or REDS).read_text().splitlines()
    except OSError:
        return []
    records = []
    for line in lines:
        try:
            entry = json.loads(line)
            records.append({"opened": float(entry["opened"]), "closed": float(entry["closed"])})
        except (ValueError, KeyError, TypeError):
            continue
    return records


def red_window_minutes(reds, start, end):
    closed = {}
    for entry in reds:
        closed[entry["opened"]] = max(closed.get(entry["opened"], 0), entry["closed"])
    return [(at - opened) / 60 for opened, at in closed.items() if start <= at < end]


OPPORTUNISTIC_DOWN = ("offload_host_down", "offload_opportunistic_down")
OPPORTUNISTIC_UP = ("offload_host_up", "offload_opportunistic_up")
OFFLOAD_SSH_CONFIG = ROOT / "unsynced/board/offload-ssh-config"


def opportunistic_hosts():
    try:
        return offload_hosts.opportunistic_names(OFFLOAD_SSH_CONFIG.read_text())
    except OSError:
        return set()


def offload_host_events(events, days):
    """(event, host, time) of the offload journal lines of these events, oldest first."""
    try:
        lines = subprocess.run(["journalctl", "-t", "fresence-offload", "--since", f"-{days} days", "--grep", f"^({'|'.join(events)})( |$)",
                                "-o", "json", "--no-pager"], capture_output=True, text=True, timeout=30, check=False).stdout.splitlines()
    except (OSError, subprocess.TimeoutExpired):
        return []
    found = []
    for line in lines:
        entry = json.loads(line)
        message = entry.get("MESSAGE", "")
        message = bytes(message).decode(errors="replace") if isinstance(message, list) else message
        host = re.search(r'\bhost="?([\w.-]+)', message)
        found.append((message.split(" ", 1)[0], host[1] if host else "", int(entry["__REALTIME_TIMESTAMP"]) // 1_000_000))
    return sorted(found, key=lambda item: item[2])


def offload_events(event, days=SCAN_DAYS):
    """Times of one event, not counting the opportunistic hosts: their down is not a fault."""
    skip = opportunistic_hosts()
    return [at for _, host, at in offload_host_events([event], days) if host not in skip]


def opportunistic_downtime(events, hosts, start, end):
    """(seconds, streaks) the opportunistic hosts were down inside the window, from the down and up events of the journal."""
    seconds = streaks = 0
    for host in hosts:
        since = None
        spans = []
        for event, event_host, at in events:
            if event_host != host:
                continue
            if event in OPPORTUNISTIC_DOWN and since is None:
                since = at
            elif event in OPPORTUNISTIC_UP and since is not None:
                spans.append((since, at))
                since = None
        if since is not None:
            spans.append((since, end))
        for first, last in spans:
            inside = min(last, end) - max(first, start)
            if inside > 0:
                seconds += inside
                streaks += 1
    return seconds, streaks


def window_metrics(runs, landed, usage, start, end, reds=(), moves=(), contains=git_contains, host_downs=(), only=None):
    top = [r for r in runs if r["parent"] == "-" and r["host"] != "reused" and start <= r["end"] < end]
    finished = [r for r in top if int(r["status"]) not in CANCELLED]
    verdicts = [r for r in finished if int(r["status"]) not in INCONCLUSIVE and not r["slept_seconds"]]
    verify = [r for r in finished if is_tier_run(r)]
    commits = [land - author for _, land, author in landed if start <= land < end]
    hours = [counts for hour, counts in usage.items() if start <= int(hour) * HOUR_S < end]

    def median(values):
        return (statistics.median(values) if values else None), len(values)

    def percentile_of(values, at):
        return (percentile(sorted(values), at) if values else None), len(values)

    def share(selected, of):
        return (len(selected) / len(of) if of else None), len(of)

    def per_commit(total):
        return (total / len(commits) if commits else None), len(commits)

    computed = {
        "verify_seconds": lambda: median([r["seconds"] for r in verdicts if is_tier_run(r)]),
        "gradle_seconds": lambda: median([r["seconds"] for r in verdicts if r["command"] == "gradle"]),
        "queue_wait": lambda: median([r["wait"] for r in top]),
        "tier_wait": lambda: median([r["wait"] for r in verify]),
        "verdict_minutes": lambda: percentile_of(verdict_minutes(landed, cycle_ends(runs, moves), start, end, contains), 0.9),
        "red_window_minutes": lambda: median(red_window_minutes(reds, start, end)),
        "red_share": lambda: share([r for r in verify if int(r["status"]) in FAILED], verify),
        "inconclusive_share": lambda: share([r for r in verify if int(r["status"]) in INCONCLUSIVE], verify),
        "offload_host_down": lambda: ((sum(start <= at < end for at in host_downs) * 86400 / (end - start)) if end > start else None, len(top)),
        "land_minutes": lambda: median([seconds / 60 for seconds in commits]),
        "build_minutes_per_commit": lambda: per_commit(sum(r["seconds"] for r in top) / 60),
        "snapshot_records_per_commit": lambda: per_commit(sum("recordRoborazzi" in r["args"] for r in top if r["command"] == "gradle")),
        "tokens_per_commit": lambda: per_commit(sum(tokens for tokens, _ in hours)),
        "tool_calls_per_commit": lambda: per_commit(sum(calls for _, calls in hours)),
    }
    return {name: compute() for name, compute in computed.items() if only is None or name in only}


def builds_running(runs, start, end):
    busy = sum(r["seconds"] for r in runs if r["command"] == "gradle" and r["host"] != "reused" and start <= r["end"] < end)
    return busy / (end - start) if end > start else 0


def expected_changes(since):
    changes = []
    out = git("log", "master", f"--since={int(since)}", "--format=%H%x00%ct%x00%s%x00%(trailers:key=" + EXPECT_KEY + ",valueonly,separator=%x01)%x1e")
    for record in out.split("\x1e"):
        fields = record.strip("\n").split("\x00")
        if len(fields) != 4:
            continue
        sha, committed, subject, trailers = fields
        values = [v.strip() for v in trailers.split("\x01") if v.strip()]
        values += next((v for k, v in EXPECTED_BEFORE_TRAILER.items() if sha.startswith(k)), ())
        expects = [v for v in values if v != "none"]
        if expects:
            changes.append({"sha": sha, "committed": int(committed), "subject": subject, "expects": expects})
    return changes


def change_rows(days=CHANGE_DAYS, now=None, runs=None, cache=None, since=None, agent_days=None):
    now = now or time.time()
    span = days * 86400
    since = now - CHANGE_LIST_DAYS * 86400 + span if since is None else since
    cache = cache or scan()
    usage = defaultdict(lambda: [0, 0])
    for saved in cache["files"].values():
        for hour, (tokens, calls) in saved.get("usage", {}).items():
            usage[hour][0] += tokens
            usage[hour][1] += calls
    all_runs = list(recorded_runs(runs))
    moves = reflog_moves()
    reds = read_reds()
    host_downs = offload_events("offload_host_down", SCAN_DAYS + days)
    landed = landings(since - span, moves)
    land_at = {sha: at for sha, at, _ in landed}
    changes = expected_changes(since)
    if agent_days is None and any(e.partition(" ")[0] in AGENT_METRICS for c in changes for e in c["expects"]):
        agent_days = agent_report(AGENT_PAGE_DAYS, now, cache)["days"]
    by_date = {d["date"]: d for d in agent_days or []}
    yesterday = day_of(now - 86400)
    for change in changes:
        change["landed"] = land_at.get(change["sha"], change["committed"])
    rows = []
    for change in sorted(changes, key=lambda c: c["landed"]):
        at = change["landed"]
        after_end = min(at + span, now)
        wanted = {e.partition(" ")[0] for e in change["expects"]}
        before = window_metrics(all_runs, landed, usage, at - span, at, reds, moves, host_downs=host_downs, only=wanted)
        after = window_metrics(all_runs, landed, usage, at, after_end, reds, moves, host_downs=host_downs, only=wanted)
        around = lambda sign: [by_date[d] for d in (day_of(at + sign * k * 86400) for k in range(1, days + 1)) if d in by_date and d <= yesterday]
        row = {**change, "load_before": builds_running(all_runs, at - span, at), "load_after": builds_running(all_runs, at, after_end),
               "others": sum(1 for c in changes if c is not change and abs(c["landed"] - at) < span), "after_hours": (after_end - at) / 3600, "results": []}
        for expect in change["expects"]:
            metric, _, direction = expect.partition(" ")
            result = {"expect": expect, "metric": metric, "direction": direction}
            if metric in AGENT_METRICS:
                (was, was_n), (now_value, now_n) = agent_value(metric, around(-1)), agent_value(metric, around(1))
                result["after_days"] = len(around(1))
            elif metric in METRICS:
                (was, was_n), (now_value, now_n) = before[metric], after[metric]
                result["after_days"] = (after_end - at) / 86400
            else:
                result["outcome"] = "unknown metric"
                row["results"].append(result)
                continue
            result.update(was=was, was_n=was_n, now=now_value, now_n=now_n,
                          text=verdict(metric, direction, was, was_n, now_value, now_n),
                          outcome=change_outcome(metric, direction, was, now_value, min(was_n, now_n), result["after_days"] >= days))
            row["results"].append(result)
        rows.append(row)
    return rows


def change_report(days=CHANGE_DAYS, now=None, runs=None, cache=None):
    lines = []
    for row in change_rows(days, now, runs, cache):
        partial = f", after window {row['after_hours']:.0f}h of {days * 24}h" if row["after_hours"] < days * 24 else ""
        lines.append(f"{row['sha'][:9]} {datetime.fromtimestamp(row['landed']):%Y-%m-%d %H:%M} {row['subject'][:80]}")
        lines.append(f"  load {row['load_before']:.1f} -> {row['load_after']:.1f} builds, {row['others']} other changes within {days}d{partial}")
        for r in row["results"]:
            if "text" not in r:
                lines.append(f"  {r['expect']}: unknown metric")
            else:
                lines.append(f"  {r['metric']} {r['direction']}: {fmt(r['was'])} (n {r['was_n']}) -> {fmt(r['now'])} (n {r['now_n']})  {r['text']}")
    return lines


def least_samples(metric):
    return (MIN_RECORDS if metric == "red_window_minutes" else
            MIN_COMMITS if metric.endswith("_per_commit") or metric in ("land_minutes", "verdict_minutes") else MIN_RUNS)


def change_outcome(metric, direction, was, now, samples, full_window):
    least = AGENT_LEAST if metric in AGENT_METRICS else least_samples(metric)
    if not full_window or was is None or now is None or samples < least:
        return "too early"
    if was == now:
        return "flat"
    if not was:
        return "helped" if (now < was) == (direction == "down") else "hurt"
    change = (now - was) / was
    if abs(change) < NOISE:
        return "flat"
    return "helped" if (change < 0) == (direction == "down") else "hurt"


def fmt(value):
    if value is None:
        return "-"
    return f"{value:.2f}" if abs(value) < 10 else f"{value:.0f}"


def verdict(metric, direction, was, was_n, now, now_n):
    least = AGENT_LEAST if metric in AGENT_METRICS else least_samples(metric)
    if was is None or now is None or min(was_n, now_n) < least:
        return f"too few samples (need {least})"
    if not was:
        return "no baseline"
    change = (now - was) / was
    expected = change < 0 if direction == "down" else change > 0
    return f"{change:+.0%} {'as expected' if expected else 'opposite'}"


AGENT_DAYS = 14
AGENT_BRANCHES = ("mls-break",)
PRICES = {"opus": (5.0, 6.25, 0.5, 25.0), "sonnet": (3.0, 3.75, 0.3, 15.0), "haiku": (1.0, 1.25, 0.1, 5.0)}
TOKEN_FIELDS = ("input_tokens", "cache_creation_input_tokens", "cache_read_input_tokens", "output_tokens")
EDIT_TOOLS = ("Edit", "Write", "NotebookEdit")
COMMIT_CALL = re.compile(r"\bgit\b[^\n;&|]*\bcommit\b")
PICK_CALL = re.compile(r"(?:^|[;&|(\n]|\$\()\s*(?:\w+=\S*\s+)*(?:uv run\s+)?(?:python3?\s+(?:-I\s+)?)?(?:[\w./~-]*/)?pick\.py\b(?!.*--save)")
COMMIT_TYPE = re.compile(r"\b(fix|feat|test|refactor|perf|chore|docs|build|ci)(?:\([^)\n]*\))?!?: ")
HARNESS_PATHS = ("tools/", "dev/", ".claude/", "CLAUDE.md")
KINDS = ("fix", "feat", "test", "refactor", "harness")
SURVIVE_FROM_DAYS = 7
SURVIVE_TO_DAYS = 21
FIX_OR_TYPE = re.compile(r"^(\w+)(?:\([^)]*\))?!?:")
REVERT_SUBJECT = re.compile(r"^[Rr]evert\b")
TICK_REMOVED = re.compile(r"^-\s*- \[ \] (.*)$")
TITLE_CHARS = 120
ROLE_OF_AGENT_TYPE = {"orchestrator": "orchestrator generation", "general-purpose": "lane subagent", "claude": "lane subagent"}
TICK_ADDED = re.compile(r"^\+\s*- \[[xX]\] (.*)$")


def day_of(epoch_s):
    return datetime.fromtimestamp(epoch_s).strftime("%Y-%m-%d")


def agent_file(path):
    """Per-file facts of one transcript: tokens by day and model, tool calls by day, author round trips, edit and commit attempts."""
    messages, calls, asks, done, backgrounded = {}, Counter(), {}, {}, set()
    edited = committed = False
    first = title = None
    commits, said = [], []
    with open(path, errors="replace") as lines:
        for line in lines:
            if '"usage"' not in line and '"type":"user"' not in line and '"tool_use' not in line and '"tool_result"' not in line and "task-notification" not in line:
                continue
            try:
                entry = json.loads(line)
            except ValueError:
                continue
            message = entry.get("message") or {}
            stamp, content = entry.get("timestamp"), message.get("content")
            if stamp and first is None:
                first = epoch(stamp)
            if stamp and isinstance(message.get("usage"), dict) and message.get("id") and message.get("model") != "<synthetic>":
                messages[message["id"]] = (stamp, message.get("model") or "", message["usage"])
            if "task-notification" in line:
                for tool_id in TASK_DONE.findall(line):
                    done.setdefault(tool_id + "#bg", stamp)
            if entry.get("type") == "user" and stamp and not entry.get("isMeta") and not entry.get("isSidechain") and author_text(content):
                said.append(epoch(stamp))
                title = title or author_text(content).strip()[:TITLE_CHARS]
            if not isinstance(content, list):
                continue
            for block in content:
                if not isinstance(block, dict):
                    continue
                if block.get("type") == "tool_result":
                    done.setdefault(block.get("tool_use_id"), stamp)
                    if BACKGROUND_NOTE in json.dumps(block.get("content"))[:400]:
                        backgrounded.add(block.get("tool_use_id"))
                    continue
                if block.get("type") != "tool_use" or not stamp:
                    continue
                calls[day_of(epoch(stamp))] += 1
                command = (block.get("input") or {}).get("command", "")
                if block.get("name") == "AskUserQuestion":
                    asks[block["id"]] = (stamp, "ask", False)
                elif block.get("name") in EDIT_TOOLS:
                    edited = True
                elif block.get("name") == "Bash":
                    if COMMIT_CALL.search(command):
                        committed = True
                        kind = commit_kind(command)
                        if kind:
                            commits.append([epoch(stamp), kind])
                    if PICK_CALL.search(command):
                        asks[block["id"]] = (stamp, "pick", bool((block.get("input") or {}).get("run_in_background")))
    tokens = defaultdict(lambda: [0, 0, 0, 0])
    for stamp, model, usage in messages.values():
        row = tokens[day_of(epoch(stamp)) + "|" + model]
        for i, field in enumerate(TOKEN_FIELDS):
            row[i] += usage.get(field) or 0
    trips = []
    for tool_id, (start, kind, background) in asks.items():
        end = done.get(tool_id + "#bg") if background or tool_id in backgrounded else done.get(tool_id)
        wait = epoch(end) - epoch(start) if end else None
        trips.append([epoch(start), wait if wait is not None and 0 <= wait < MAX_RUN_S else None, kind, end is not None])
    return {"tokens": tokens, "calls": calls, "trips": trips, "edited": edited, "committed": committed, "first": first,
            "commits": commits, "said": said, "title": title, "spent": sum(sum(row) for row in tokens.values())}


def author_text(content):
    if isinstance(content, list):
        content = next((b.get("text") for b in content if isinstance(b, dict) and b.get("type") == "text"), None)
    if isinstance(content, str) and content.strip() != "" and content.lstrip()[0] not in "<[" and not content.startswith("Caveat:"):
        return content
    return None


def commit_kind(command):
    match = COMMIT_TYPE.search(command)
    if not match:
        return None
    paths = re.search(r'COMMIT_PATHS="([^"]*)"', command)
    if paths and paths[1].split() and all(p.startswith(HARNESS_PATHS) for p in paths[1].split()):
        return "harness"
    return match[1]


def price_of(model):
    return next((prices for family, prices in PRICES.items() if family in model), None)


def dollars(model, counts):
    prices = price_of(model)
    return None if prices is None else sum(n * p for n, p in zip(counts, prices)) / 1e6


def ticked_tasks(since):
    """Epochs of the tasks a commit on master ticked: a "- [ ] x" removed and a "- [x] x" added in a change proposal's tasks.md."""
    out = git("log", "master", "--no-merges", f"--since={int(since)}", "-p", "-U0", "--format=%x1e%ct", "--", "*/changes/*/tasks.md")
    ticks = []
    for record in out.split("\x1e"):
        head, _, body = record.partition("\n")
        if not head.strip().isdigit():
            continue
        removed = Counter(m[1] for m in map(TICK_REMOVED.match, body.splitlines()) if m)
        for added in filter(None, map(TICK_ADDED.match, body.splitlines())):
            if removed[added[1]] > 0:
                removed[added[1]] -= 1
                ticks.append(int(head))
    return ticks


def authored_commits(since, branches=AGENT_BRANCHES):
    """(author epoch, subject) of the commits of master and the agent branches, one per pair: a rebased copy keeps both."""
    commits = set()
    for ref in ("master", *branches):
        for line in git("log", "--no-merges", f"--since={int(since)}", "--format=%at%x00%s", ref, "--").splitlines():
            authored, _, subject = line.partition("\0")
            commits.add((int(authored), subject))
    return sorted(commits)


def master_commits(since):
    out = git("log", "master", "--no-merges", f"--since={int(since)}", "--name-only", "--format=%x1e%H%x00%ct%x00%s%x00%b%x00")
    commits = []
    for record in out.split("\x1e"):
        fields = record.split("\x00")
        if len(fields) == 5:
            commits.append({"sha": fields[0], "time": int(fields[1]), "subject": fields[2], "body": fields[3], "files": fields[4].split()})
    return commits


def kind_of(subject):
    match = FIX_OR_TYPE.match(subject)
    return match[1] if match else None


def commit_survival(commits, date, now):
    """(share, n) of the product commits of a day 7 to 21 days old that no revert names and no fix of the same product files followed within
    FIX_CHAIN_S, the chain rule of fix_rows; (None, 0) for other days."""
    mine = [c for c in commits if day_of(c["time"]) == date and product_files(c["files"])
            and SURVIVE_FROM_DAYS * 86400 <= now - c["time"] <= SURVIVE_TO_DAYS * 86400 and not REVERT_SUBJECT.match(c["subject"])]
    if not mine:
        return None, 0
    reverts = [c for c in commits if REVERT_SUBJECT.match(c["subject"])]
    fixes = [(c["time"], c["sha"], product_files(c["files"])) for c in commits if FIX_SUBJECT.match(c["subject"])]
    kept = 0
    for c in mine:
        files = product_files(c["files"])
        undone = any(c["sha"][:8] in r["subject"] + r["body"] or c["subject"] in r["subject"] + r["body"] for r in reverts)
        patched = any(c["time"] < at <= c["time"] + FIX_CHAIN_S and sha != c["sha"] and files & fixed for at, sha, fixed in fixes)
        kept += not (undone or patched)
    return kept / len(mine), len(mine)


def agent_report(days=AGENT_DAYS, now=None, cache=None, landed=None, ticks=None, reds=None, reverts=None, changes=None, commits=None):
    """One row per day, oldest first, plus the models seen without a price."""
    now = now or time.time()
    since = datetime.fromtimestamp(now - (days - 1) * 86400).replace(hour=0, minute=0, second=0, microsecond=0).timestamp()
    cache = cache or scan()
    landed = authored_commits(since) if landed is None else landed
    ticks = ticked_tasks(since) if ticks is None else ticks
    reds = read_reds() if reds is None else reds
    master = master_commits(since - SURVIVE_TO_DAYS * 86400) if commits is None else commits
    reverts = [at for at, subject in landed if REVERT_SUBJECT.match(subject)] if reverts is None else reverts
    changes = expected_changes(since) if changes is None else changes
    rows = {day_of(since + i * 86400 + 43200): {"date": day_of(since + i * 86400 + 43200), "models": {}, "calls": 0, "asks": 0, "picks": 0,
                                                "wait_minutes": 0.0, "orphans": 0, "commits": 0, "tasks": 0, "reds": 0, "reverts": 0,
                                                "markers": [], "answered": 0, "said": 0, "kinds": {}} for i in range(days)}
    unpriced = set()
    for saved in cache["files"].values():
        agent = saved.get("agent")
        if not agent:
            continue
        for key, counts in agent["tokens"].items():
            day, _, model = key.partition("|")
            if day in rows:
                total = rows[day]["models"].setdefault(model, [0, 0, 0, 0])
                for i, n in enumerate(counts):
                    total[i] += n
        for day, n in agent["calls"].items():
            if day in rows:
                rows[day]["calls"] += n
        for at, wait, kind, answered in agent["trips"]:
            row = rows.get(day_of(at))
            if row:
                row["asks"] += 1
                row["picks"] += kind == "pick"
                row["wait_minutes"] += (wait or 0) / 60
                row["answered"] += answered
        for at in agent["said"]:
            if day_of(at) in rows:
                rows[day_of(at)]["said"] += 1
        for at, kind in agent["commits"]:
            row = rows.get(day_of(at))
            if row:
                slot = row["kinds"].setdefault(kind, [0, 0.0])
                slot[0] += 1
                slot[1] += agent["spent"] / len(agent["commits"])
        row = rows.get(day_of(agent["first"])) if agent["first"] else None
        if row and saved.get("subagent") and agent["edited"] and not agent["committed"]:
            row["orphans"] += 1
    for at, _ in landed:
        if day_of(at) in rows:
            rows[day_of(at)]["commits"] += 1
    for at in ticks:
        if day_of(at) in rows:
            rows[day_of(at)]["tasks"] += 1
    for at in reverts:
        if day_of(at) in rows:
            rows[day_of(at)]["reverts"] += 1
    for opened in {r["opened"] for r in reds}:
        if day_of(opened) in rows:
            rows[day_of(opened)]["reds"] += 1
    for change in changes:
        if day_of(change["committed"]) in rows:
            rows[day_of(change["committed"])]["markers"].append(change["sha"][:9])
    for row in rows.values():
        row["tokens"] = sum(sum(c) for c in row["models"].values())
        costs = {model: dollars(model, counts) for model, counts in row["models"].items()}
        unpriced |= {model for model, cost in costs.items() if cost is None}
        row["dollars"] = sum(cost for cost in costs.values() if cost is not None)
        row["tokens_per_commit"] = row["tokens"] / row["commits"] if row["commits"] else None
        row["tokens_per_task"] = row["tokens"] / row["tasks"] if row["tasks"] else None
        row["calls_per_commit"] = row["calls"] / row["commits"] if row["commits"] else None
        row["reds_per_commit"] = row["reds"] / row["commits"] if row["commits"] else None
        row["kind_tokens_per_commit"] = {kind: tokens / n for kind, (n, tokens) in row["kinds"].items()}
        row["interventions"] = row["said"] + row["asks"] + row["answered"]
        row["interventions_per_task"] = row["interventions"] / row["tasks"] if row["tasks"] else None
        shipped = sum(1 for at, subject in landed if day_of(at) == row["date"] and kind_of(subject) in ("fix", "feat"))
        row["shipped"] = shipped
        row["interventions_per_shipped"] = row["interventions"] / shipped if shipped else None
        survival = commit_survival(master, row["date"], now)
        row["survival"], row["survival_n"] = survival
    return {"days": list(rows.values()), "unpriced": sorted(unpriced)}


AGENT_PAGE_DAYS = 18
AGENT_WINDOW = 7
AGENT_LEAST = 2
TOP_SESSIONS = 10
ROLES = ("main session", "orchestrator generation", "lane subagent", "other subagent")
TOTAL = "total"
NOT_LANE_CHECKOUTS = ("fresence", "master", "train")
NOT_LANE_PREFIXES = ("verify-pool", "train")
RUN_LOGS = ROOT / "unsynced/check/runs"
LOG_TAIL_BYTES = 200_000
CONFIG_STORED = b"Configuration cache entry stored"
PRICES_SOURCE = "list prices per million tokens (input, cache write, cache read, output), typed into harness.py PRICES with no link to a price page"
PRICES_DATE = "2026-12-21"


def kind_field(kind, index):
    return lambda d: d["kinds"].get(kind, [0, 0])[index]


AGENT_METRICS = {
    "agent_tokens_per_commit": ("Tokens per landed commit", lambda d: d["tokens"], lambda d: d["commits"], "tokens"),
    "agent_tokens_per_fix_commit": ("Tokens per fix commit", kind_field("fix", 1), kind_field("fix", 0), "tokens"),
    "agent_tokens_per_feat_commit": ("Tokens per feat commit", kind_field("feat", 1), kind_field("feat", 0), "tokens"),
    "agent_dollars_per_day": ("Dollars per day", lambda d: d["dollars"], None, "dollars"),
    "agent_wait_minutes_per_day": ("Author wait minutes per day", lambda d: d["wait_minutes"], None, "minutes"),
    "agent_interventions_per_shipped": ("Interventions per fix or feat commit", lambda d: d["interventions"], lambda d: d["shipped"], "ratio"),
    "agent_orphans": ("Subagents with edits and no commit", lambda d: d["orphans"], TOTAL, "count"),
    "agent_reverts": ("Reverts", lambda d: d["reverts"], TOTAL, "count"),
}
METRICS.update({name: f"{label} per local day, from transcripts and git (agent_value)" for name, (label, *_) in AGENT_METRICS.items()})


def agent_value(metric, rows):
    """(value, n) of an agent metric over day rows: a ratio of sums, n is its denominator; (None, 0) with no rows or nothing to divide by."""
    _, numerator, denominator, _ = AGENT_METRICS[metric]
    if not rows:
        return None, 0
    top = sum(numerator(d) for d in rows)
    if denominator == TOTAL:
        return top, len(rows)
    bottom = len(rows) if denominator is None else sum(denominator(d) for d in rows)
    return (top / bottom, bottom) if bottom else (None, 0)


def agent_verdicts(rows, window=AGENT_WINDOW):
    """Last `window` complete days (today left out) against the window before; lower is better for every metric."""
    last, before = rows[-window - 1:-1], rows[-2 * window - 1:-window - 1]
    out = []
    for metric, (label, *_, unit) in AGENT_METRICS.items():
        (now, now_n), (was, was_n) = (agent_value(metric, last) if len(last) == window else (None, 0)), (agent_value(metric, before) if len(before) == window else (None, 0))
        percent = (now - was) / was if now is not None and was else None
        trend = None if percent is None else "flat" if abs(percent) < NOISE else "better" if percent < 0 else "worse"
        why = None
        if now is None or was is None:
            why = "no transcripts for a full 7 day window" if len(rows) < 2 * window + 1 else "the denominator is 0 in one of the windows (no such commits)"
        elif not was:
            why = "the earlier window is 0, a percent is undefined"
        out.append({"key": metric, "label": label, "unit": unit, "now": now, "was": was, "now_n": now_n, "was_n": was_n, "percent": percent, "trend": trend, "why": why})
    return out


def token_report(cache, dates):
    sessions, roles, models = {}, {r: {"tokens": 0, "dollars": 0.0, "sessions": set()} for r in ROLES}, {}
    for saved in cache["files"].values():
        agent = saved.get("agent")
        if not agent:
            continue
        role, session = saved.get("role", "other subagent"), saved.get("session", "-")
        for key, counts in agent["tokens"].items():
            day, _, model = key.partition("|")
            if day not in dates:
                continue
            cost = dollars(model, counts)
            for target in (sessions.setdefault(session, {"session": session, "title": None, "tokens": 0, "dollars": 0.0, "commits": 0}),
                           roles.setdefault(role, {"tokens": 0, "dollars": 0.0, "sessions": set()}),
                           models.setdefault(model, {"model": model, "tokens": 0, "dollars": 0.0, "priced": cost is not None})):
                target["tokens"] += sum(counts)
                target["dollars"] += cost or 0.0
            roles[role]["sessions"].add(session)
        mine = sessions.get(session)
        if mine is not None:
            mine["commits"] += sum(day_of(at) in dates for at, _ in agent["commits"])
            if role == "main session":
                mine["title"] = agent.get("title")
    top = sorted(sessions.values(), key=lambda s: -s["dollars"])[:TOP_SESSIONS]
    return {"sessions": top, "roles": [{"role": r, **{k: v if k != "sessions" else len(v) for k, v in roles[r].items()}} for r in roles],
            "models": sorted(models.values(), key=lambda m: -m["dollars"])}


def is_lane_run(run):
    return (run["parent"] == "-" and run["command"] in RECORDED and run["host"] != "reused" and run["checkout"] not in NOT_LANE_CHECKOUTS
            and not run["checkout"].startswith(NOT_LANE_PREFIXES) and int(run["status"]) not in CANCELLED)


def config_stored(run_id, logs):
    try:
        with open(logs / f"{run_id}.log", "rb") as log:
            log.seek(0, 2)
            log.seek(max(0, log.tell() - LOG_TAIL_BYTES))
            return CONFIG_STORED in log.read()
    except OSError:
        return None


def build_window(runs, logs):
    lane = [r for r in runs if is_lane_run(r)]
    waits = sorted(r["wait"] for r in lane)
    seen = [stored for stored in (config_stored(r["id"], logs) for r in lane if r["command"] == "gradle") if stored is not None]
    seconds = sum(r["seconds"] for r in lane)
    keyed = [r for r in lane if r["tree_hash"] != "-"]
    again = len(keyed) - len({(r["tree_hash"], r["command"], r["args"]) for r in keyed})
    return {"runs": len(lane),
            "wait_median": statistics.median(waits) if waits else None, "wait_p90": percentile(waits, 0.9) if waits else None,
            "stored_share": sum(seen) / len(seen) if seen else None, "stored_n": len(seen),
            "red_time_share": sum(r["seconds"] for r in lane if int(r["status"]) in FAILED) / seconds if seconds else None,
            "reruns": again if keyed else None, "keyed_runs": len(keyed)}


def build_report(now, runs=None, logs=None):
    found = list(recorded_runs(runs))
    window = lambda start, end: build_window([r for r in found if start <= r["end"] < end], logs or RUN_LOGS)
    return {"last": window(now - AGENT_WINDOW * 86400, now), "before": window(now - 2 * AGENT_WINDOW * 86400, now - AGENT_WINDOW * 86400)}


def agents_page(now=None, cache=None, runs=None, logs=None):
    now = now or time.time()
    cache = cache or scan()
    rows = agent_report(AGENT_PAGE_DAYS, now, cache)
    days = rows["days"]
    changes = change_rows(now=now, cache=cache, since=now - CHANGE_LIST_DAYS * 86400, agent_days=days, runs=runs)
    window = {d["date"] for d in days[-AGENT_WINDOW - 1:-1]}
    return {"days": days[-AGENT_DAYS:], "unpriced": rows["unpriced"], "verdicts": agent_verdicts(days), "changes": changes,
            "tokens": token_report(cache, window), "builds": build_report(now, runs, logs), "window_from": min(window), "window_to": max(window),
            "labels": {name: {"label": label, "unit": unit} for name, (label, _, _, unit) in AGENT_METRICS.items()},
            "prices": {"table": PRICES, "source": PRICES_SOURCE, "date": PRICES_DATE}}


def agent_lines(report):
    lines = [f"{'day':10} {'commit':>6} {'task':>4} {'Mtok/c':>7} {'fix':>5} {'feat':>5} {'Mtok/t':>7} {'$':>7} {'calls/c':>7} {'ask':>3} {'pick':>4} {'wait m':>6} "
             f"{'orph':>4} {'red/c':>5} {'rev':>3} {'say':>4} {'int/t':>5} {'int/ff':>6} {'surv':>9}  marks"]
    for d in report["days"]:
        per = lambda v, scale=1e6: "-" if v is None else f"{v / scale:.1f}"
        kind = lambda name: per(d["kind_tokens_per_commit"].get(name))
        survived = "-" if d["survival"] is None else f"{d['survival']:.0%} n{d['survival_n']}"
        lines.append(f"{d['date']:10} {d['commits']:6} {d['tasks']:4} {per(d['tokens_per_commit']):>7} {kind('fix'):>5} {kind('feat'):>5} {per(d['tokens_per_task']):>7} "
                     f"{d['dollars']:7.1f} {per(d['calls_per_commit'], 1):>7} {d['asks']:3} {d['picks']:4} {d['wait_minutes']:6.0f} {d['orphans']:4} "
                     f"{per(d['reds_per_commit'], 1):>5} {d['reverts']:3} {d['said']:4} {per(d['interventions_per_task'], 1):>5} "
                     f"{per(d['interventions_per_shipped'], 1):>6} {survived:>9}  {' '.join(d['markers'])}")
    lines += ["", f"{'day':10} {'model':20} {'input':>10} {'cache wr':>10} {'cache rd':>11} {'output':>9} {'$':>7}"]
    for d in report["days"]:
        for model, counts in sorted(d["models"].items()):
            cost = dollars(model, counts)
            lines.append(f"{d['date']:10} {model[:20]:20} {counts[0]:10} {counts[1]:10} {counts[2]:11} {counts[3]:9} {'-' if cost is None else f'{cost:7.1f}':>7}")
    if report["unpriced"]:
        lines.append(f"no price for {', '.join(report['unpriced'])}: tokens counted, dollars left out")
    return lines


if __name__ == "__main__":
    if sys.argv[1:2] == ["--agents"]:
        print("\n".join(agent_lines(agent_report(int(sys.argv[2]) if len(sys.argv) > 2 else AGENT_DAYS))))
        sys.exit(0)
    if sys.argv[1:2] == ["--check-expect"]:
        problems = expect_errors(sys.argv[2:])
        for problem in problems:
            print(problem, file=sys.stderr)
        if problems:
            print("metrics:\n" + "\n".join(f"  {name}: {about}" for name, about in METRICS.items()), file=sys.stderr)
        sys.exit(1 if problems else 0)
    if sys.argv[1:2] == ["--runs"]:
        for run in run_dump(int(sys.argv[2]) if len(sys.argv) > 2 else 1):
            print(json.dumps(run))
        sys.exit(0)
    if sys.argv[1:2] == ["--wait"]:
        days = int(sys.argv[2]) if len(sys.argv) > 2 else 7
        now = time.time()
        print(f"{'reason':20} {'hours':>7} {'runs':>6}")
        for reason, (seconds, count) in wait_by_reason(recorded_runs(), now - days * 86400, now).items():
            print(f"{reason:20} {seconds / 3600:7.1f} {count:6}")
        events = offload_host_events(OPPORTUNISTIC_DOWN + OPPORTUNISTIC_UP, days)
        down, streaks = opportunistic_downtime(events, opportunistic_hosts(), now - days * 86400, now)
        print(f"{'opportunistic':20} {down / 3600:7.1f} {streaks:6}  hours the opportunistic hosts were off (down streaks), not a wait")
        sys.exit(0)
    if sys.argv[1:2] == ["--flaky"]:
        print(f"{'retry':>5} {'green':>5} {'fail':>5}  test")
        for t in flaky_tests(int(sys.argv[2]) if len(sys.argv) > 2 else SCAN_DAYS):
            print(f"{t['retried']:5} {t['green_same_tree']:5} {t['failed']:5}  {t['test']}")
        sys.exit(0)
    if sys.argv[1:2] == ["--value"]:
        days = int(sys.argv[2]) if len(sys.argv) > 2 else VALUE_DAYS
        print("\n".join(value_lines(value_table(days), days)))
        sys.exit(0)
    if sys.argv[1:2] == ["--fixes"]:
        now = time.time()
        print("\n".join(fix_lines(fix_rows(fixes_log(FIX_START), FIX_START, now, int(sys.argv[2]) if len(sys.argv) > 2 else VALUE_DAYS))))
        sys.exit(0)
    if sys.argv[1:2] == ["--changes"]:
        print("\n".join(change_report(int(sys.argv[2]) if len(sys.argv) > 2 else CHANGE_DAYS)))
        sys.exit(0)
    full = scan()
    shown = groups(full)
    print(f"{'command':56} {'calls':>5} {'total m':>8} {'wait':>5} {'med s':>6} {'p90 s':>6} {'growth':>6}")
    for g in shown:
        grew = f"{g['growth']:.1f}x" if g["growth"] else ""
        print(f"{g['name'][:56]:56} {g['calls']:5} {g['total'] / 60:8.0f} {g['wait_share']:5.0%} {g['median']:6.0f} {g['p90']:6.0f} {grew:>6}")
