"""A ratchet on slow tests: the time of a test class and the number of Compose test classes only go down without a reason.

python3 -I tools/test/slow_test_ratchet.py [--root <checkout>] [--costs <costs.tsv>] [--base <rev>]   exit 1 on a rise, naming each: the Compose count
    and the baseline against the one of --base, before the tests run (no time rule)
python3 -I tools/test/slow_test_ratchet.py ... --run-build <build dirs> --run-since <file> [--run-stamp <id>] [--run-wall <s>]   the time rules, after the
    tests of the verified run (tools/test/verify): only the classes that run executed are judged, each with its own row of the run as the latest
    (the rows of the JUnit XMLs newer than the since file, the load row of this box), so a row another run left for a class this one did not run
    is no evidence about this change
python3 -I tools/test/slow_test_ratchet.py ... --run-build <build dirs> --run-since <file> --advisory   the same time rules for the run of a lane (tools/build/gradle after
    a test run): one slow_test_ratchet_advisory line per rise on stderr, nothing when there is none, exit 0, no write to the baseline or costs.tsv;
    a Slow-Test trailer does not silence it (the baseline is still to be raised)
python3 -I tools/test/slow_test_ratchet.py --update [--raise]   lowers the baseline (a faster class, a deleted class, fewer Compose classes).
python3 -I tools/test/slow_test_ratchet.py --update --raise [--run-build <build dirs>] [--run-since <file>]   for a commit that carries a Slow-Test
    trailer: sets each class that the own run of this tree measured to the seconds of that run (the JUnit XMLs of <root>/unsynced/app/build and
    unsynced/offload-out newer than the commit time of the base, the defaults, so run tools/build/gradle on the changed classes in the same worktree
    first) and takes the Compose counts of the tree; every other entry stays as it is and costs.tsv, which holds the rows of every tree and
    host, is not read. With no result of the run it prints slow_test_ratchet_hint no_run_rows with the build dirs and the since time it used.
    The measurement of plain --update is the median of the last 7 passed rows of a class (of its quiet rows when 3 or more are), so a cache hit
    or a shard artifact among them does not count; a class with under 5 rows keeps its old value; an entry goes down only when the median
    is under 85% of it and by over 1 s; a class under 1 s is not tracked.

Rules, each one on old -> new (the committed baseline against the measurement, and the baseline of --base against the committed one):
  a class not in the old state whose seconds alone are over 10 s;
  a class in it that grows by more than 20% (and by 1 s or more) or that goes from 60 s or less to over 60 s;
  a module whose Compose test file count grows (a test source file with @Test and runComposeUiTest, createComposeRule or alike).
A `Slow-Test: <reason>` trailer in a commit of --base..HEAD passes only the rise of the committed baseline over the one of --base; the
committed baseline must itself cover the tree and the run (`--update --raise` in the same commit), else the trailer does not help and the
red line is followed by a slow_test_ratchet_hint, so no commit lands under a trailer with the baseline left behind.
A class without a measurement is not judged by time.
In a presubmit a time rise is red only for a class whose test file --base..tree adds or edits (the file that declares the class, or a test
source with @Test that declares a class it extends). Any other rise prints one slow_test_ratchet_warning line and does not fail the run: the
master loop owns it, so a slowdown from production code is found after landing. The Compose count and the baseline comparison are not affected.
The 20% growth rule compares a host with itself. The host of a run is the one of its gradle rows in unsynced/board/build-runs.tsv (by stamp),
and the time rules of a run take the seconds and the ceilings of a class from the rows of that host only. Growth is judged when the class has a
noise ceiling there; otherwise (a new host, too few rows, a run spread over several hosts) a presubmit prints slow_test_ratchet_unjudged and
leaves the class to the master loop. Without a build-runs.tsv every row is of one box. The new-class and 60 s lines need no history.
The master loop and an advisory without a known host fall back to the rows of every host.

The 20% growth rule has a noise ceiling per class: the 90th percentile (nearest rank) of its passed rows recorded before the commit time of --base,
when there are 10 or more of them (NOISE_MIN_ROWS). One run of a class varies several times with host load, so a reading that the class showed
on unchanged code is no rise; a slowdown over the ceiling is red. Rows of the change's own runs are later than the base, so a retry does not
raise the ceiling. The ceiling is also at most NOISE_CAP_MULTIPLE times the 25th percentile of those rows (load only adds time, so the fast rows
show the class). The master loop uses the rows older than the commit that last set the class's baseline line (and than the run it judges), so
the slow rows of a landed regression do not become its own ceiling. new_class_over_10_s and class_past_60_s have no ceiling;
class_past_60_s judges only a class whose latest row is from a quiet box, a loaded one is left to the growth rule and its ceiling.

A rise the master loop already holds is master's debt and not the change's. The loop (train.py, after a full-set run) judges every class the
run measured against the committed baseline of master with nothing to narrow by (master_violations) and keeps each violating subject in the red
master record as an entry of kind "ratchet" (subject, rule, seconds); a subject measured again and no longer violating leaves it, one not measured
stays. The time rules of a presubmit and of an advisory leave out a subject the record holds with the same rule whose seconds are at most
HELD_TOLERANCE (1.2) times the recorded ones and print slow_test_ratchet_left_out subject=... rule=... master_seconds=... instead of the red line;
when only left-outs remain the exit status is 4 (RED_ON_MASTER_EXIT, the one of a test class red on master, which lands). A subject over that
tolerance is red as before. The Slow-Test trailer, the Compose count and the comparison with the baseline of --base do not look at the record.

The two time rules judge only the classes the change can have slowed, so a host's noisy reading of a class the commit does not reach is not
a red. The change is the tree against --base and against HEAD (impact_map.changes_since), so an edit that puts back what a commit of the branch
reverted is a change and not an empty one that reaches every class. A class is reached when it loaded a changed file in the newest ui or
core impact map that is an ancestor of HEAD (unsynced/impact of the main checkout, FRESENCE_IMPACT_DIR); a core class also by a change under
protocol/, server/ or tools/run/server; a class the map does not list, only by a changed file named <Class>.kt; a class of a module with no map,
only by a changed path in the sources of its module or of a module it depends on (verify_stamps.reach, the module closure the landing
queue keys on), so a test-only change under client/ui/screens does not reach a :media:jvmTest class and a change under client/ui/media reaches the
desktopApp classes. A build file, protocol/protobuf/proto/ or an empty change reaches every class. The count of Compose classes and the comparison of
the committed baseline with the baseline of --base are not narrowed.

Seconds of a class: when its latest :screens:jvmTest row in costs.tsv was recorded on a quiet box, that row, so a real growth is red at once.
A box is quiet when every "load" row of the row's stamp (verify_stamps.box_load: loadavg 1 min, cores, MemAvailable, one row per box that ran
classes of the stamp, the host's own reading for an offloaded run) has a load of at most QUIET_LOAD_PER_CORE per core and MemAvailable of at
least QUIET_MEM_AVAILABLE_MB. Otherwise, and for rows without a load row (an offloaded run whose host left no reading), the lower of
the median of its rows of the last 28 days (its rows in costs.tsv, parsed once for every task) and the fastest of its last 5 rows, so a class made faster counts
at once and a run on a loaded box or of a tree from before the speed-up does not raise it;
where it has no rows, its line in client/ui/screens/test-weights.tsv. The result store of unsynced/check/results holds verdicts, not seconds.
The classes of the other modules (MODULE_TASKS) are measured the same way from the rows of their own task, with no weights fallback, and
keyed "<module>:<Class>" (core:MediaScenarioTest); the Compose count rule counts source files of every module as before.
"""
import argparse
import calendar
import json
import math
import os
import re
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import impact_map  # noqa: E402
import test_shard  # noqa: E402
import verify_scope  # noqa: E402
import verify_stamps  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
BASELINE = "tools/test/slow-test-baseline.json"
OLD_BASELINE = "dev/tools/slow-test-baseline.json"
BUILD_RUNS = "board/build-runs.tsv"
WEIGHTS = "client/ui/screens/test-weights.tsv"
UI_TASK = impact_map.MAP_TASKS["ui"]
MODULE_TASKS = {verify_scope.MODULE_DIRS[module]: (module, tasks[0]) for module, tasks in verify_scope.OWN.items()
                if module != "screens" and "compile" not in tasks[0]}
OLD_NAMES = {new: old for old, new in impact_map.build_digest.RENAMED_MODULES.items()}
OLD_MODULE_DIRS = {f"app/{OLD_NAMES.get(module, module)}": directory for module, directory in verify_scope.MODULE_DIRS.items()}
IMPACT_SUITES = (("ui", ""), ("core", "core:"))
NEW_CLASS_SECONDS = 10.0
GROWTH = 1.2
MIN_GROWTH_SECONDS = 1.0
CEILING_SECONDS = 60.0
RECENT_ROWS = 5
NOISE_MIN_ROWS = 10
NOISE_QUANTILE = 0.9
FAST_QUANTILE = 0.25
NOISE_CAP_MULTIPLE = 4.0
UPDATE_RUNS = 7
UPDATE_MIN_RUNS = 5
UPDATE_MIN_QUIET_RUNS = 3
TRACKED_FLOOR_SECONDS = 1.0
LOWER_RATIO = 0.85
LOWER_MIN_SECONDS = 1.0
QUIET_LOAD_PER_CORE = 0.5
QUIET_MEM_AVAILABLE_MB = 4096
LOAD_NAME = re.compile(r"cores=(\d+) mem_available_mb=(\d+)")
HELD_TOLERANCE = 1.2
RED_ON_MASTER_EXIT = 4
RECORD_KIND = "ratchet"
RAISE_COMMAND = "python3 -I tools/test/slow_test_ratchet.py --update --raise"
TRAILER = re.compile(r"^Slow-Test: *\S", re.M)
TEST_SOURCE = re.compile(r"^(.+?)/src/[^/]*[Tt]est[^/]*/.+\.kt$")
COMPOSE_ENTRY = re.compile(r"runComposeUiTest|runDesktopComposeUiTest|createComposeRule|createAndroidComposeRule|ComposeContentTestRule")
SKIPPED_DIRS = {"unsynced", "build", ".git", ".gradle", ".claude", "node_modules"}


def empty_state():
    return {"seconds": {}, "compose": {}}


def violations(old, new, reached=None, ceilings=None, quiet=None, no_ceiling=0.0):
    """(subject, old, new, rule) of each rise of new over old; a state is {"seconds": {class: s}, "compose": {module: n}}.
    reached, when given, is the predicate of the classes the change can have slowed; the others are not judged by time.
    ceilings, when given, is {class: seconds}: a growth under the ceiling of a class is within the spread it showed before the change.
    no_ceiling is the ceiling of a class ceilings does not list; math.inf leaves its growth unjudged.
    quiet, when given, is the set of the classes whose latest row is from a quiet box: only they can pass the 60 s line, the others are left to the growth rule."""
    found = []
    for name, seconds in sorted(new["seconds"].items()):
        if reached is not None and not reached(name):
            continue
        before = old["seconds"].get(name)
        if before is None:
            if seconds > NEW_CLASS_SECONDS:
                found.append((name, None, seconds, "new_class_over_10_s"))
        elif before <= CEILING_SECONDS < seconds and (quiet is None or name in quiet):
            found.append((name, before, seconds, "class_past_60_s"))
        elif seconds > max(before * GROWTH, (ceilings or {}).get(name, no_ceiling)) and seconds - before >= MIN_GROWTH_SECONDS:
            found.append((name, before, seconds, "class_grew_over_20_percent"))
    for module, count in sorted(new["compose"].items()):
        before = old["compose"].get(module, 0)
        if count > before:
            found.append((module, before, count, "compose_class_count_grew"))
    return found


def lowered(old, new, raised):
    """The baseline after --update: never above old unless raised, classes and modules gone from new dropped, a class lower only when
    clearly quicker (under LOWER_RATIO of old and by over LOWER_MIN_SECONDS), a class under TRACKED_FLOOR_SECONDS not tracked."""
    seconds = {}
    for name, now in new["seconds"].items():
        before = old["seconds"].get(name)
        if raised:
            value = now
        elif before is None:
            continue
        else:
            value = now if now < before * LOWER_RATIO and before - now > LOWER_MIN_SECONDS else before
        if value >= TRACKED_FLOOR_SECONDS:
            seconds[name] = value
    compose = {m: (c if raised else min(c, old["compose"].get(m, c))) for m, c in new["compose"].items() if raised or m in old["compose"]}
    return {"seconds": seconds, "compose": compose}


def has_trailer(messages):
    return bool(TRAILER.search(messages))


def test_sources(root):
    """(path, module, text) of each test source file with an @Test."""
    for directory, dirs, files in os.walk(root):
        dirs[:] = [d for d in dirs if d not in SKIPPED_DIRS]
        for file in files:
            path = Path(directory, file)
            relative = path.relative_to(root).as_posix()
            match = TEST_SOURCE.match(relative)
            if not match or not file.endswith(".kt"):
                continue
            text = path.read_text(errors="replace")
            if "@Test" in text:
                yield relative, match.group(1), text


def state_key(module, name):
    return f"{MODULE_TASKS[module][0]}:{name}" if module in MODULE_TASKS else name


def keys_of_changed_tests(root, base):
    """The state keys whose test file the change from base adds or edits: the classes such a file declares, and the classes of other files
    that extend one of them, whose inherited @Test methods an edit of the base class changes."""
    changed = impact_map.changes_since(str(root), base)
    waiting = {path: (module, impact_map.TOP_CLASS.findall(text), text) for path, module, text in test_sources(root)}
    keys, found = set(), [path for path in waiting if path in changed]
    while found:
        names = set()
        for path in found:
            module, classes, _ = waiting.pop(path)
            keys.update(state_key(module, name) for name in classes)
            names.update(classes)
        superclass_call = re.compile(rf":\s*(?:{'|'.join(names)})(?:<[^>\n]*>)?\s*\(")
        found = [path for path, (_, _, text) in waiting.items() if names and superclass_call.search(text)]
    return keys


def quiet_stamps(lines):
    quiet, busy = set(), set()
    for line in lines:
        row = line.rstrip("\n").split("\t")
        if len(row) in (6, 7) and row[2] == "load" and (box := LOAD_NAME.fullmatch(row[4])):
            try:
                is_quiet = float(row[5]) <= QUIET_LOAD_PER_CORE * int(box[1]) and int(box[2]) >= QUIET_MEM_AVAILABLE_MB
            except ValueError:
                continue
            (quiet if is_quiet else busy).add(row[1])
    return quiet - busy


def class_rows(costs, now, extra=(), stamps=None):
    """{task: {simple class: [(time, seconds, on a quiet box)] oldest first}} of the passed rows of the last HISTORY_DAYS, parsed once:
    the file is read for the lines inside the window only, as costs.tsv grows past 15 MB."""
    start = time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime(now - impact_map.HISTORY_DAYS * 86400))
    try:
        with open(costs or os.devnull) as handle:
            lines = [line for line in handle if line[:19] >= start]
    except OSError:
        lines = []
    recorded_lines = set(lines)
    lines += [line for line in extra if line not in recorded_lines]
    if stamps is not None:
        lines = [line for line in lines if line.split("\t", 2)[1] in stamps]
    quiet = quiet_stamps(lines)
    recorded = {}
    for row, seconds in impact_map.cost_class_rows(lines):
        if row[0][:19] >= start and row[6:] in ([], ["pass"]):
            name = impact_map.simple_outer(impact_map.SUITE_NAME.sub("", row[4]))
            recorded.setdefault(impact_map.build_digest.canonical_task(row[3]), {}).setdefault(name, []).append((row[0], seconds, row[1] in quiet))
    return {task: {name: sorted(rows, key=lambda item: item[0]) for name, rows in classes.items()} for task, classes in recorded.items()}


def stamp_hosts(costs):
    """{stamp or build run id: host} of the ids whose gradle runs all ran on one host, None without a build-runs.tsv beside costs (one box)."""
    hosts = {}
    try:
        with open(Path(costs).parents[1] / BUILD_RUNS) as handle:
            for line in handle:
                row = line.split("\t")
                if len(row) > 8 and row[1] == "gradle" and row[8] != "store":
                    for key in row[2:4]:
                        hosts.setdefault(key, set()).add(row[8])
    except (OSError, TypeError):
        return None
    return {key: found.pop() for key, found in hosts.items() if len(found) == 1}


def stamps_of(hosts, host):
    return {stamp for stamp, ran_on in hosts.items() if ran_on == host}


def nearest_rank(ordered, quantile):
    return ordered[math.ceil(quantile * len(ordered)) - 1]


def quiet_keys(history):
    """The state keys whose latest row was recorded on a quiet box."""
    prefixes = {UI_TASK: "", **{task: f"{key}:" for key, task in MODULE_TASKS.values()}}
    return {prefixes[task] + name for task, classes in history.items() if task in prefixes for name, rows in classes.items() if rows[-1][2]}


def noise_ceilings(history, before):
    """{state key: seconds}: the lower of the NOISE_QUANTILE (nearest rank) of the passed rows of a class recorded before `before` and
    NOISE_CAP_MULTIPLE times their FAST_QUANTILE, for a class with NOISE_MIN_ROWS of them. `before` is an epoch time, or a function of the
    state key giving one. Load only adds to a row, so the fast rows show the class and the cap keeps a spread of 10x under load from
    forgiving a growth of the same size. Rows of the change's own runs are later than its base, so a retry cannot raise the ceiling."""
    cutoffs = {}
    prefixes = {UI_TASK: "", **{task: f"{key}:" for key, task in MODULE_TASKS.values()}}
    ceilings = {}
    for task, classes in history.items():
        for name, rows in classes.items():
            key = prefixes.get(task, task) + name
            when = before(key) if callable(before) else before
            cutoff = cutoffs.setdefault(when, time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime(when)))
            seconds = sorted(s for t, s, _ in rows if t[:19] < cutoff)
            if task in prefixes and len(seconds) >= NOISE_MIN_ROWS:
                ceilings[key] = min(nearest_rank(seconds, NOISE_QUANTILE), NOISE_CAP_MULTIPLE * nearest_rank(seconds, FAST_QUANTILE))
    return ceilings


def baseline_set_time(root, key):
    """Epoch time of the newest commit that changed the baseline line of a state key, None when git has none."""
    # the commit that moved the file adds every line at BASELINE, so edits of either path come before the additions
    for kind, paths in (("M", (BASELINE, OLD_BASELINE)), ("A", (OLD_BASELINE,)), ("A", (BASELINE,))):
        stamp = (git(root, "log", "-1", "--format=%ct", f"--diff-filter={kind}", f"-G\"{key}\":", "--", *paths) or "").strip()
        if stamp:
            return float(stamp)
    return None


def median(values):
    ordered = sorted(values)
    return ordered[len(ordered) // 2]


def settled(window, rows):
    """The seconds of a class: its latest row when it ran on a quiet box, else the lower of window and its fastest of the last RECENT_ROWS."""
    if rows[-1][2]:
        return rows[-1][1]
    return min(window, min(s for _, s, _ in rows[-RECENT_ROWS:]))


def typical(rows):
    """The median of the last UPDATE_RUNS passed rows of a class, of its quiet rows when at least UPDATE_MIN_QUIET_RUNS of them are;
    None under UPDATE_MIN_RUNS rows. A cache hit or a shard artifact is a minority of the window and the median passes over it."""
    recent = rows[-UPDATE_RUNS:]
    if len(recent) < UPDATE_MIN_RUNS:
        return None
    quiet = [s for _, s, is_quiet in recent if is_quiet]
    return median(quiet if len(quiet) >= UPDATE_MIN_QUIET_RUNS else [s for _, s, _ in recent])


def settled_rule(key, window, rows):
    return settled(window, rows)


def typical_rule(old):
    def rule(key, window, rows):
        seconds = typical(rows)
        if seconds is not None:
            return seconds
        return old["seconds"].get(key, settled(window, rows))
    return rule


def module_seconds(rows_of_task, rule=settled_rule, prefix=""):
    return {name: rule(prefix + name, median(s for _, s, _ in rows), rows) for name, rows in rows_of_task.items()}


def measure(root, costs, now=None, rule=settled_rule, extra=(), history=None):
    now = now if now is not None else time.time()
    weights = {impact_map.simple_outer(n): s for n, s in test_shard.read_weights(Path(root, WEIGHTS)).items()} \
        if Path(root, WEIGHTS).exists() else {}
    state, classes, module_classes = empty_state(), {}, {}
    for _, module, text in test_sources(root):
        if COMPOSE_ENTRY.search(text):
            state["compose"][module] = state["compose"].get(module, 0) + 1
        for name in impact_map.TOP_CLASS.findall(text):
            classes[name] = {"seconds": weights.get(name)}
            if module in MODULE_TASKS:
                module_classes.setdefault(module, set()).add(name)
    history = history if history is not None else class_rows(costs, now, extra)
    recent = history.get(UI_TASK, {})
    seconds = {name: rule(name, median(s for _, s, _ in recent[name]), recent[name]) if name in recent else entry["seconds"]
               for name, entry in classes.items()}
    for module, names in module_classes.items():
        key, task = MODULE_TASKS[module]
        recorded = module_seconds(history.get(task, {}), rule, f"{key}:")
        seconds.update({f"{key}:{name}": recorded[name] for name in names if name in recorded})
    state["seconds"] = {name: round(s, 1) for name, s in seconds.items() if s is not None}
    return state


def renamed_key(key):
    prefix, colon, name = key.rpartition(":")
    return impact_map.build_digest.RENAMED_MODULES.get(prefix, prefix) + colon + name


def renamed_entries(record):
    return [{**entry, "subject": renamed_key(entry["subject"])} if entry.get("kind") == RECORD_KIND else entry
            for entry in (record or {}).get("entries", [])]


def read_baseline(text):
    """The baseline under the module names and directories of the client/ layout: the one of --base may hold the app/ ones."""
    data = json.loads(text) if text else {}
    return {"seconds": {renamed_key(key): seconds for key, seconds in data.get("seconds", {}).items()},
            "compose": {OLD_MODULE_DIRS.get(key, key): count for key, count in data.get("compose", {}).items()}}


def write_baseline(root, state):
    Path(root, BASELINE).parent.mkdir(parents=True, exist_ok=True)
    Path(root, BASELINE).write_text(json.dumps(state, indent=1, sort_keys=True) + "\n")


def git(root, *args):
    done = subprocess.run(["git", "-C", str(root), *args], capture_output=True, text=True)
    return done.stdout if done.returncode == 0 else None


def range_base(root, base):
    if base:
        return base
    head = (git(root, "rev-parse", "HEAD") or "").strip()
    merge_base = (git(root, "merge-base", "master", "HEAD") or "").strip()
    return merge_base if merge_base and merge_base != head else "HEAD^"


def main_checkout(root):
    common = (git(root, "rev-parse", "--path-format=absolute", "--git-common-dir") or "").strip()
    return Path(common).parent if common else None


def default_costs(root):
    main = main_checkout(root)
    return str(main / "unsynced/check/costs.tsv") if main else None


def default_impact_dir(root):
    main = main_checkout(root)
    return os.environ.get("FRESENCE_IMPACT_DIR") or (str(main / "unsynced/impact") if main else None)


def held_in_record(main):
    """{(subject, rule): seconds} of the ratchet entries of the red master record of the main checkout."""
    record = verify_stamps.read_json(Path(main) / verify_stamps.RED_RECORD) if main else None
    return {(entry["subject"], entry["rule"]): entry["seconds"] for entry in renamed_entries(record) if entry.get("kind") == RECORD_KIND}


def split_held(found, held):
    """(red violations, [(subject, rule, master seconds)] left out): a violation is left out when master holds the subject with the same
    rule and its seconds are not over HELD_TOLERANCE times master's."""
    red, left_out = [], []
    for item in found:
        subject, _, new, rule = item
        master = held.get((subject, rule))
        if master is not None and new <= master * HELD_TOLERANCE:
            left_out.append((subject, rule, master))
        else:
            red.append(item)
    return red, left_out


def subject_task(subject):
    """(gradle task, simple class name) of a state key: "core:MediaScenarioTest" is (":core:test", "MediaScenarioTest"),
    the task is None for a module the tree does not have."""
    prefix, _, name = subject.rpartition(":")
    return dict(MODULE_TASKS.values()).get(prefix) if prefix else UI_TASK, name


def stamp_rows(costs, stamp_id):
    try:
        with open(costs or os.devnull) as handle:
            return [row for line in handle if (row := line.rstrip("\n").split("\t"))[1:2] == [stamp_id]]
    except OSError:
        return []


def master_violations(root, costs, stamp_id=None, subjects=(), now=None):
    """([(subject, old, new, rule)], measured subjects) of the master loop: every class the run of stamp_id measured (its pass rows in costs),
    or the given subjects when they have a measurement, against the committed baseline of root, with no change to narrow by."""
    now = now if now is not None else time.time()
    history = class_rows(costs, now)
    current = measure(root, costs, now, history=history)
    rows = stamp_rows(costs, stamp_id) if stamp_id else []
    measured = (run_keys(rows) if stamp_id else set(subjects)) & set(current["seconds"])
    started = min((row[0][:19] for row in rows), default=time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime(now)))
    run_start = calendar.timegm(time.strptime(started, "%Y-%m-%dT%H:%M:%S"))
    baseline_path = Path(root, BASELINE)
    committed = read_baseline(baseline_path.read_text()) if baseline_path.exists() else empty_state()
    judged = {"seconds": {name: seconds for name, seconds in current["seconds"].items() if name in measured}, "compose": {}}
    candidates = {subject for subject, *_ in violations(committed, judged)}
    set_at = {subject: baseline_set_time(root, subject) or run_start for subject in candidates}
    cutoff = lambda key: min(run_start, set_at.get(key, run_start))
    ceilings = noise_ceilings(history, cutoff)
    hosts = stamp_hosts(costs)
    if hosts and stamp_id in hosts:
        ceilings.update(noise_ceilings(class_rows(costs, now, stamps=stamps_of(hosts, hosts[stamp_id])), cutoff))
    return violations(committed, judged, ceilings=ceilings, quiet=quiet_keys(history)), measured


def loaded_files(root, impact_dir):
    """{state key: files the class loaded} of the newest ui and core impact maps that are ancestors of HEAD, and the key prefixes they cover."""
    loaded, covered = {}, set()
    for suite, prefix in IMPACT_SUITES:
        data, _ = impact_map.load_map(impact_dir, str(root), suite) if impact_dir else (None, None)
        if data:
            covered.add(prefix)
            loaded.update({prefix + impact_map.simple_outer(name): set(entry["files"]) for name, entry in data["classes"].items()})
    return loaded, covered


def reached_modules(path):
    """The gradle modules whose tests a changed path can affect: its module and the modules that depend on it;
    every module for a path under client/ (or the old app/) that belongs to none, none for an unknown path elsewhere."""
    modules = verify_stamps.reach(path)
    if modules is verify_stamps.EVERYTHING:
        return set(verify_scope.DIRECT_DEPS) if path.startswith(("client/", "app/")) else set()
    return modules


def reach(root, base, impact_dir):
    """The predicate of the state keys a change from base to the tree can have slowed: the classes that loaded a changed file;
    every class when the change is a build file, the wire schema or empty (unknown); a class the maps do not list by its own source file;
    a class no map covers by a file of its module closure."""
    changed = {**impact_map.changes_since(str(root), "HEAD"), **impact_map.changes_since(str(root), base)}
    if not changed or any(impact_map.is_build_file(path) or path.startswith("protocol/protobuf/proto/") for path in changed):
        return lambda key: True
    loaded, covered = loaded_files(root, impact_dir)
    core_reads = any(path.startswith(impact_map.CORE_READS) for path in changed)
    sources = {os.path.basename(path) for path in changed}
    modules = set().union(*map(reached_modules, changed))

    def reached(key):
        prefix = key[:key.find(":") + 1]
        if prefix == "core:" and core_reads:
            return True
        if key in loaded:
            return not loaded[key].isdisjoint(changed)
        if prefix in covered:
            return f"{key[len(prefix):]}.kt" in sources
        return (prefix[:-1] or "screens") in modules
    return reached


def report(found, event="slow_test_ratchet_red"):
    for subject, old, new, rule in found:
        print(f"{event} subject={subject} old={old if old is not None else 'none'} new={new} rule={rule}", file=sys.stderr)


def report_left_out(left_out):
    for subject, rule, master in left_out:
        print(f"slow_test_ratchet_left_out subject={subject} rule={rule} master_seconds={master}", file=sys.stderr)


def run_lines(rows):
    return ["\t".join(row) + "\n" for row in rows]


def run_seconds(rows):
    prefixes = {UI_TASK: "", **{task: f"{key}:" for key, task in MODULE_TASKS.values()}}
    found = {}
    for row in rows:
        task = impact_map.build_digest.canonical_task(row[3])
        if row[2] == "class" and task in prefixes and list(row[6:]) in ([], ["pass"]):
            key = prefixes[task] + impact_map.simple_outer(impact_map.SUITE_NAME.sub("", row[4]))
            found[key] = max(found.get(key, 0.0), float(row[5]))
    return found


def run_keys(rows):
    return set(run_seconds(rows))


def run_rows(build_dirs, since_file, stamp_id, wall):
    since = Path(since_file).stat().st_mtime if Path(since_file).exists() else float("inf")
    return verify_stamps.cost_rows(build_dirs, since, stamp_id, "-", wall)


def check(root, costs, base, now=None, impact_dir=None, run=None, advisory=False, held=None):
    base = range_base(root, base)
    hosts = stamp_hosts(costs) if run else None
    host = hosts.get(run[0][1]) if hosts is not None else None
    same_host_only = hosts is not None and (host is not None or not advisory)
    stamps = stamps_of(hosts, host) if host is not None else None
    history = class_rows(costs, now if now is not None else time.time(), run_lines(run), stamps) if run is not None else None
    current = measure(root, costs, now, extra=run_lines(run), history=history) if run is not None else measure(root, None, now)
    baseline_path = Path(root, BASELINE)
    committed = read_baseline(baseline_path.read_text()) if baseline_path.exists() else empty_state()
    raised, unjudged = [], []
    if run is None:
        stale = violations(committed, {"seconds": {}, "compose": current["compose"]})
        previous = git(root, "show", f"{base}:{BASELINE}")
        if previous is None:
            previous = git(root, "show", f"{base}:{OLD_BASELINE}")
        if previous is not None:
            raised = violations(read_baseline(previous), committed)
    else:
        measured = run_keys(run)
        judged = {"seconds": {k: v for k, v in current["seconds"].items() if k in measured}, "compose": {}}
        ceilings = noise_ceilings(history, commit_time(root, base)) if host is not None or not same_host_only else {}
        reached, quiet = reach(root, base, impact_dir or default_impact_dir(root)), quiet_keys(history)
        stale = violations(committed, judged, reached, ceilings, quiet, math.inf if same_host_only else 0.0)
        if same_host_only:
            unjudged = [item for item in violations(committed, judged, reached, ceilings, quiet) if item not in stale]
    left_out = []
    if run is not None:
        stale, left_out = split_held(stale, held if held is not None else held_in_record(main_checkout(root)))
    trailer = has_trailer(git(root, "log", "--format=%B", f"{base}..HEAD") or "")
    if advisory:
        report(stale, "slow_test_ratchet_advisory")
        report_left_out(left_out)
        return 0
    report_left_out(left_out)
    if run is not None and stale:
        own = keys_of_changed_tests(root, base)
        report([item for item in stale if item[0] not in own], "slow_test_ratchet_warning")
        stale = [item for item in stale if item[0] in own]
    for subject, _, new, rule in unjudged:
        print(f"slow_test_ratchet_unjudged subject={subject} new={new} rule={rule} host={host or 'unknown'}", file=sys.stderr)
    if stale:
        report(stale)
        if trailer:
            print(f"slow_test_ratchet_hint trailer=Slow-Test baseline_not_raised run={RAISE_COMMAND}", file=sys.stderr)
        return 1
    if raised and not trailer:
        report(raised)
        return 1
    if raised:
        print(f"slow_test_ratchet_allowed rises={len(raised)} trailer=Slow-Test")
        return 0
    if left_out:
        return RED_ON_MASTER_EXIT
    classes = f" classes={len(current['seconds'])}" if run is not None else ""
    print(f"slow_test_ratchet_ok{classes} compose_modules={len(current['compose'])}")
    return 0


def commit_time(root, rev):
    return float((git(root, "log", "-1", "--format=%ct", rev) or "").strip() or 0)


def own_run_defaults(root, base):
    builds = f"{Path(root, 'unsynced/app/build')}{os.pathsep}{Path(root, 'unsynced/offload-out')}"
    return builds, commit_time(root, range_base(root, base))


def raised_from_run(old, compose, measured):
    """The baseline after --update --raise: old, with each class of the tree's own run at the seconds of that run (dropped under
    TRACKED_FLOOR_SECONDS) and the Compose counts of the tree; no other entry moves."""
    seconds = dict(old["seconds"])
    for name, value in measured.items():
        if value >= TRACKED_FLOOR_SECONDS:
            seconds[name] = round(value, 1)
        else:
            seconds.pop(name, None)
    return {"seconds": seconds, "compose": compose}


def update(root, costs, raised, now=None, run=None, run_source=""):
    baseline_path = Path(root, BASELINE)
    exists = baseline_path.exists()
    old = read_baseline(baseline_path.read_text()) if exists else empty_state()
    if raised and exists:
        measured = run_seconds(run or [])
        if not measured:
            print(f"slow_test_ratchet_hint no_run_rows {run_source} no_class_seconds_taken run tools/build/gradle on the test classes of this tree first, "
                  "or pass --run-build and --run-since", file=sys.stderr)
        new = raised_from_run(old, measure(root, None, now)["compose"], measured)
        if new != old:
            write_baseline(root, new)
        for name in sorted(measured):
            print(f"slow_test_ratchet_raised subject={name} old={old['seconds'].get(name, 'none')} new={measured[name]:.1f}")
        return 0 if measured or new != old else 1
    write_baseline(root, lowered(old, measure(root, costs, now, rule=typical_rule(old)), raised or not exists))
    return 0


def main(argv):
    parser = argparse.ArgumentParser(prog="slow_test_ratchet.py")
    parser.add_argument("--root", default=str(ROOT))
    parser.add_argument("--costs")
    parser.add_argument("--base")
    parser.add_argument("--update", action="store_true")
    parser.add_argument("--raise", dest="raised", action="store_true")
    parser.add_argument("--advisory", action="store_true")
    parser.add_argument("--run-build")
    parser.add_argument("--run-since")
    parser.add_argument("--run-stamp", default="-")
    parser.add_argument("--run-wall", default="inf")
    args = parser.parse_args(argv[1:])
    costs = args.costs or default_costs(args.root)
    if args.update and args.raised:
        default_build, default_since = own_run_defaults(args.root, args.base)
        build = args.run_build or default_build
        since = Path(args.run_since).stat().st_mtime if args.run_since and Path(args.run_since).exists() else default_since
        rows = verify_stamps.cost_rows(build, since, args.run_stamp, "-", float("inf"))
        stamp = time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime(since))
        return update(args.root, costs, True, run=rows, run_source=f"build={build} since={stamp}")
    if args.update:
        return update(args.root, costs, False)
    run = run_rows(args.run_build, args.run_since or os.devnull, args.run_stamp, args.run_wall) if args.run_build else None
    return check(args.root, costs, args.base, run=run, advisory=args.advisory and run is not None)


if __name__ == "__main__":
    sys.exit(main(sys.argv))
