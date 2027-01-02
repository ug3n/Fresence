"""Stamps of tools/test/verify in unsynced/check/stamps: the tested tree, the checks and their verdict, read by dev/board.

python3 -I verify_stamps.py write <out.json> <log> <head> <tree> <status> <batch statuses> <go result> <hosts> [--against <json>] [--skipped "<tasks>"] [--carried <stamp id> --ran "<checks>"] [--repo <repo>] <checks>... -- <paths>...
python3 -I verify_stamps.py find <stamps dir> <tree> <checks>...   prints "<id>\t<time>\t<status>\t<hosts>" of a reusable verdict
python3 -I verify_stamps.py inputs <stamps dir> <repo> <tree> <path count> <paths>... <checks>...   same output as find, for a green verdict with the same input keys
python3 -I verify_stamps.py rebased<stamps dir> <repo> <tree> <checks>...   prints "<id>\t<time>\t<hosts>\t<changed files>", then the checks to run again tab-separated
python3 -I verify_stamps.py sort <log> <main checkout> <base commit> <reused stamp json or -> [<log at base> <base sha>]   prints "<mode>\t<also on master>\t<since sha or ->", then the json of the entries it was sorted against
python3 -I verify_stamps.py watch-static <gradle log> <pid file> <marker file> <main checkout> <base commit> <grace seconds>   see watch_static
python3 -I verify_stamps.py base-tests <log> <main checkout> <base commit>   prints the gradle arguments (task, --tests, class, ...) that run the new failures of a failed run again, nothing unless all are test cases
python3 -I verify_stamps.py red <stamps dir> <tree>   prints the warning of tools/hooks/pre-commit when the newest whole-task verdict of the tree is red
python3 -I verify_stamps.py skip-red <main checkout> <tree root> <base commit> <changed path>...|--since-checked   prints the test classes a run leaves out
python3 -I verify_stamps.py reverted-base <repo>   prints the commits master reverted that HEAD still holds, exit 1 when there are any
python3 -I verify_stamps.py costs<costs.tsv> <stamp id> <build dir> <since file> <label> <wall seconds> [<status> <fail-fast 0|1>]   appends the cost rows of a run
python3 -I verify_stamps.py task-store <tools/build/gradle reuse index> <repo> <tree> [--no-answer] -- <tools/build/gradle args>   the whole-task store, see task_store
python3 -I verify_stamps.py host-load <file>  writes the load of this box (loadavg, cores, MemAvailable) for the sender of an offloaded run, who records it as the load of the classes it pulls
python3 -I verify_stamps.py submit-request <submit dir> <sha> <tree> <scope> <root> <base> -- <paths>...   writes <submit dir>/<id>.json and prints the id
python3 -I verify_stamps.py submit-result <submit dir> <id> <exit status>   writes <id>.result.json from <id>.log and prints "<verdict>\t<first failure>"
python3 -I verify_stamps.py wait <submit dir> <id or sha prefix>   blocks until <id>.verdict.json exists, prints its exit, message and train and exits with its exit status;
    124 after FRESENCE_WAIT_SECONDS (580), 3 when the request has no live submit process and no queue entry, 2 when none matches
python3 -I verify_stamps.py master <main checkout>   prints the red master line while unsynced/check/master/red.json exists, and a
    line when master moved over MASTER_STALE ago, the master loop (train.py master) has no verdict of its head in
    unsynced/check/master/state.json and no loop holds its lock

<checks> are the gradle arguments after FULL_SET substitution, then "go" when the Go checks run. A verdict is reused for the
same tree and checks within MAX_AGE when no build ended for an outside cause: cancelled, killed, timed out, a lost daemon
or test worker. A red verdict is not reused once a later run of the same tree, of any checks, passed a task it failed.

A green stamp written with --repo keeps "inputs": per check (a task with its test filters) a sha256 over the paths and blobs of its tree
that reach the check. inputs answers for any tree whose keys are all equal, so a commit of the tree a lane checked and a rebase over files
the checks do not read both hit; the paths of the new run must be among those of the stamp, since a scoped run lints only the named files.

task-store keys a whole :core:test or :desktopApp:test of a tools/build/gradle run (task_key): the paths of the tree that reach its module but
for detekt and lint baselines, Go tests and docs outside src/, every repo path its module's sources and its own tests name relative to
the module dir, the environment variables the sources of its closure and the build files read, the -D test filters (class lists cut to the
names its tests declare; failFast is no input), the JDK release files and the Go version, and the UTC day. Any other option, --tests on
the task, -x, a Roborazzi task, ORG_GRADLE_PROJECT_ variables or test JVM options leave the run unkeyed: it runs and nothing is stored.
tools/build/gradle drops a task whose key has a green newest entry in its reuse index (gradle-reuse.tsv) from the run and stores the outcome of
every keyed task it ran.

rebased answers for a tree no verdict has, typically after a rebase: the newest green verdict of the same tasks with the same
test filters (a green of other classes says nothing of these) whose tree differs only in files that reach none of the checks, or reaches some of them; those are printed to run
again, a write with --carried takes the results of the rest from that verdict. A changed file reaches its gradle module and
the modules depending on it (verify_scope.py); Go, protocol and server files reach Go and the modules whose tests start the
server (core, desktopApp); docs and the harness scripts no build reads reach nothing. Any other file, a path in
client/ outside a module, or a tree missing from the object store reaches everything: no answer.

sort sorts the failures of a failed run against the red record of the master loop (unsynced/check/master/red.json of the main
checkout): a failure is master's when an entry first seen red at the base commit or an ancestor of it has its check name and
first line (build_digest.held_by). Modes: "same" every failure is master's, "new" some are and some are not, "plain" none is.
The entries it used go into the stamp (write --against), and a reused verdict is sorted against those, not the record of now.
A new failure that the run at base (the merge base of the branch with master) has too, by check name, is master's too: its entry is
made from the failure and marked "at_base", for the window before the master loop records a red that landed.

base-tests names the classes of the new failures when every one is a case of a gradle test task (not the snapshot suite, not the
arch rules) and there are at most BASE_MAX_CLASSES of them: tools/test/verify runs these once at the base, a stamp answers the next lane. A snapshot class that fails an
assertion fails in :desktopApp:test, which holds it only in a Roborazzi run, so it is named under recordRoborazziJvm.

red looks at the newest verdict of the tree among whole-task runs (no filters), at most BASE_MAX_AGE old, reading at most
RED_SCAN stamps newest first: a failed one is listed by task and test, a timed out one is named as such, a passing one or no
verdict prints nothing.

skip-red prints, one per line, the test classes of the red master record (entries first red at the base commit or an ancestor)
that a scoped or train run does not run: tools/test/verify passes them as -PskipTests, the master loop runs them. A class stays when a
changed path is its test file or a source the impact maps (<main>/unsynced/impact) tie to it alone.
With --since-checked (a run with --all, the master loop) a red verdict is final until an input moves: the changed paths are those since
the head the class last ran at (the entry's "checked", else its first_red); a class stays when a path of them is its test file, a file
it loaded, a path no module owns (build files), or, for a class no map knows, a path reaching its task's module.

costs appends to a TSV (header time, stamp, kind, task, name, seconds, outcome) one "class" row per JUnit XML under
<build dir>/<module>/test-results/<task>/ newer than the since file (task ":module:task", name the suite, seconds its time attribute,
outcome "fail" when a test case failed or errored, "asleep" when its seconds are over the run's wall seconds (the machine slept, the readers skip it), else "pass") and one "run" row (task "-", name the label of the run, seconds its
wall time, outcome "pass", "fail", or "cut" for a red fail-fast set: the classes it did not reach have no row). No since file means no
class rows. A failed class's seconds stop at its failure, so a reader of typical class seconds takes the rows without an outcome
(written before the column) and "pass" ones only.
A "load" row (loadavg 1 min, cores, MemAvailable) is written per box that ran the classes: this box for the local build dir, the host's
reading (the box.load file its tools/test/verify --at left in the pulled dir) for an offloaded one. A pulled dir without that file writes no load
row at all, so no class of the stamp counts as timed on a quiet box.
"""
import datetime
import fcntl
import glob
import hashlib
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path[:0] = [str(Path(__file__).resolve().parents[1] / name) for name in ("test", "build")]
import build_digest  # noqa: E402
import verify_scope  # noqa: E402

MAX_AGE = datetime.timedelta(hours=24)
BASE_MAX_AGE = datetime.timedelta(days=7)
TIMED_OUT = 124
NO_HOST = 69
RED_SCAN = 300
RED_LINES = 5
RED_PER_LINE = 3
OUTSIDE_STATUSES = {NO_HOST, 75, TIMED_OUT, 130, 137, 143, 255}
OUTSIDE_CAUSES = re.compile(r"java\.io\.EOFException(?! at \S+\.(?:kt|java):)|finished with non-zero exit value 137|"
                            r"^> Timeout has been exceeded|Gradle build daemon disappeared unexpectedly|Timeout waiting to lock |"
                            r"^(?:tools/build|dev)/gradle: attempt \d+, infrastructure retry|"
                            r"^> A problem occurred starting process|Cannot run program \"[^\"]+\".*error=2", re.M)
RATCHET_LINE = re.compile(r"slow_test_ratchet_(?:red|left_out) ")
DIGEST_TEST = re.compile(r"(\S+ > [^:]+): ")
TASK = re.compile(r"^> Task (\S+)(?: (\S+))?$", re.M)
STATIC_FAILED = re.compile(r"^> Task (:(?:[\w-]+:)*(?:detekt|compile\w*)|:architecture:test) FAILED$")
STATIC_GRACE = 10
STORE_NOTE = re.compile(r"^(?:tools/build|dev)/gradle: from store: (\d+) :screens:jvmTest classes, (\d+) green, (\d+) red", re.M)
TEST_TASK = re.compile(r":(?:test|jvmTest(?:Card|Editor|Room|Guards|Rest|Parts)?|test\w*UnitTest)$")
SNAPSHOT_SOURCES = f"{verify_scope.MODULE_DIRS['desktopApp']}/src/snapshot"
SNAPSHOT_RECORD_TASK = ":desktopApp:recordRoborazziJvm"
REBASE_CANDIDATES = 30
INERT_PREFIXES = ("docs/", ".claude/", "design/", "dev/hooks/", "dev/board/",
                  "dev/tools/", "tools/")
INERT_FILES = {"tools/test/verify", "tools/build/gradle", "tools/test/sheet", "dev/verify", "dev/gradle", "dev/plan", "dev/sheet", "zensical.toml"}
BUILD_READ_TOOLS = {f"{folder}/{name}" for folder in ("tools/test", "dev/tools")
                    for name in ("test_shard.py", "snapshot_store.py", "skip-tests.init.gradle")}
CHECKED_TOOLS = "tools/run/server"
GO_PREFIXES = ("server/", "cli/", "packaging/", "protocol/")
GO_FILES = {"go.mod", "go.sum"}
SERVER_TEST_MODULES = {"core", "desktopApp"}
WHOLE_TREE_TASKS = {":architecture:test"}
MASTER_LOOP_DIR = Path("unsynced") / "check" / "master"
RED_RECORD = MASTER_LOOP_DIR / "red.json"
MASTER_STALE = datetime.timedelta(minutes=30)
BASE_MAX_CLASSES = 8
EVERYTHING = None
COSTS_HEADER = "time\tstamp\tkind\ttask\tname\tseconds\toutcome\n"
HOST_LOAD_FILE = "box.load"
WHOLE_STORE_TASKS = (":core:test", ":desktopApp:test")
TASK_KEY_VERSION = "2"
REUSE_HOURS = 24
KEY_FREE = re.compile(r"(?:^|/)(?:detekt-baseline\.xml|detekt\.yml|lint-baseline\.xml)$|_test\.go$|^(?!.*/src/).*\.md$")
MODE_PROPS = {"slowTests", "nightlyTests"}
CLASS_LIST_PROPS = {"skipTests", "slowTestsKeep"}
FREE_PROPS = {"failFast", "kotlin.internal.incremental.enableUnsafeOptimizationsForMultiplatform"}
FREE_FLAGS = {"--continue", "-q", "--quiet"}
KEY_ENV = ("JAVA_HOME", "GRADLE_OPTS", "GRADLE_USER_HOME", "TZ")
ENV_READ = re.compile(r'(?:getenv|environmentVariable)\("(\w+)"\)')
STRING = re.compile(r'"([^"\n]*)"')
TEMPLATE = re.compile(r"\$(?:\{[^}]*\}|\w+)")
FIXTURE_SET = "testFixtures"
JDK_HOMES = ("/usr/lib/jvm/*", "~/.gradle/jdks/*")


def results(log_text, tasks, gradle_status, go_result, skipped=()):
    out = {"go": go_result} if go_result else {}
    if any(t.startswith("-") for t in tasks):
        return out
    executed = {}
    for name, state in TASK.findall(log_text):
        if executed.get(name) != "FAILED":
            executed[name] = state
    for task in tasks:
        if task in skipped:
            continue
        if task.startswith(":"):
            ran = task in executed
            failed = executed.get(task) == "FAILED"
        else:
            ran = any(name.endswith(f":{task}") for name in executed)
            parts = re.compile(rf":{task}$|:ktlint\w*Check$") if task == "ktlintCheck" else re.compile(rf":{re.escape(task)}$")
            failed = any(parts.search(name) and state == "FAILED" for name, state in executed.items())
        out[task] = "fail" if failed or (not ran and gradle_status != 0) else "pass"
    return out


def from_store(log_text):
    found = STORE_NOTE.findall(log_text)
    if not found:
        return None
    classes, green, red = (sum(int(row[i]) for row in found) for i in range(3))
    return {"classes": classes, "green": green, "red": red}


def reusable(log_text, statuses):
    return not OUTSIDE_STATUSES.intersection(statuses) and not OUTSIDE_CAUSES.search(log_text) and not RATCHET_LINE.search(log_text)


def write(out, log, head, tree, status, statuses, go_result, hosts, checks, paths, against=None, skipped=(), carried=None, ran=None,
          repo=None):
    text = Path(log).read_text(errors="replace") if Path(log).exists() else ""
    statuses = [int(s) for s in statuses.split()] + [int(status)]
    run = checks if ran is None else ran
    tasks = [c for c in run if c != "go"] if go_result else run
    gradle_status = next((s for s in statuses if s), 0)
    no_verdict = bool({75, TIMED_OUT}.intersection(statuses))
    found = {} if no_verdict else results(text, tasks, gradle_status, go_result, skipped)
    if carried and not no_verdict:
        earlier = json.loads((Path(out).parent / f"{carried}.json").read_text()).get("results", {})
        found = {**{k: v for k, v in earlier.items() if k in checks and k not in run}, **found}
    stamp = {"time": datetime.datetime.now(datetime.UTC).isoformat(timespec="seconds"), "head": head, "tree": tree,
             "paths": paths, "results": found, "checks": checks,
             "status": int(status), "hosts": [h for h in hosts.split("+") if h], "reusable": reusable(text, statuses)}
    keys = input_keys(repo, tree, checks) if repo and int(status) == 0 and not no_verdict else None
    if keys:
        stamp["inputs"] = keys
    if against is not None:
        stamp["against"] = against
    stored = from_store(text)
    if stored:
        stamp["from_store"] = stored
    if skipped:
        stamp["skipped"] = list(skipped)
    if carried:
        stamp["carried"] = carried
    Path(out).write_text(json.dumps(stamp, indent=1))


def stamp_tasks(stamp, result):
    """The tasks a stamp has with that result; a filtered run has no per-task results, its status stands for each of its tasks."""
    named = {task for task, found in (stamp.get("results") or {}).items() if found == result}
    whole = stamp.get("status") == 0 if result == "pass" else stamp.get("status") != 0 and not named
    return named | ({task for task, _ in task_groups(stamp.get("checks") or []) or ()} if whole else set())


def newest(stamps, tree, checks, max_age, now):
    """The newest reusable verdict of the tree and checks; a red one only while no later run of the tree passed a task it failed."""
    of_tree = []
    for path in Path(stamps).glob("*.json"):
        try:
            stamp = json.loads(path.read_text())
            time = datetime.datetime.fromisoformat(stamp["time"])
        except (ValueError, KeyError, OSError):
            continue
        if stamp.get("tree") == tree:
            of_tree.append((time, path.stem, stamp))
    hits = [hit for hit in of_tree if hit[2].get("checks") == checks and hit[2].get("reusable") and now - hit[0] < max_age]
    if not hits:
        return None
    hit = max(hits, key=lambda found: found[0])
    failed = stamp_tasks(hit[2], "fail") if hit[2].get("status") != 0 else set()
    if any(time > hit[0] and failed & stamp_tasks(stamp, "pass") for time, _, stamp in of_tree):
        return None
    return hit


def group_label(task, filters):
    return " ".join([task, *filters])


def input_keys(repo, tree, checks):
    """Check -> sha256 over the paths and blobs of the tree that reach it (reach: its module, the modules it depends on, Go for
    "go", every unknown path for all); a task with test filters is a check of its own. None when the checks hold a gradle option
    or the tree is not in the object store."""
    groups = task_groups(checks)
    listing = subprocess.run(["git", "-C", str(repo), "ls-tree", "-r", "--full-tree", tree], capture_output=True, text=True)
    if groups is None or listing.returncode != 0:
        return None
    labels = [group_label(task, filters) for task, filters in groups]
    hashes = {label: hashlib.sha256(label.encode() + b"\n") for label in labels}
    for line in listing.stdout.splitlines():
        meta, path = line.split("\t", 1)
        reached = reach(path)
        for (task, _), label in zip(groups, labels):
            if reached is EVERYTHING or reaches(task, reached):
                hashes[label].update(f"{path} {meta}\n".encode())
    return {label: digest.hexdigest() for label, digest in hashes.items()}


def is_test_set(path):
    found = verify_scope.source_of(path)
    return bool(found) and "test" in found[1].lower()


def is_foreign_test(path, module):
    found = verify_scope.source_of(path)
    return bool(found) and found[0] != module and is_test_set(path) and found[1] != FIXTURE_SET


def named_paths(text, module, tree):
    """The tree paths the string literals of a source name: from the module dir after ../, from the repo root or the module dir with
    a /, an inert top-level name alone; a template cuts a name to the directory before it."""
    found = set()
    for literal in STRING.findall(text):
        pieces = TEMPLATE.split(literal)
        for i, piece in enumerate(pieces):
            if i < len(pieces) - 1 and not piece.endswith("/"):
                piece = os.path.dirname(piece)
            piece = piece.lstrip("/" if i else "").rstrip("/")
            if i == 0 and (piece == ".." or piece.startswith("../")):
                path = os.path.normpath(os.path.join(verify_scope.MODULE_DIRS[module], piece))
                if not path.startswith(".."):
                    found.add(path)
            elif "/" in piece:
                found.update(path for base in ("", verify_scope.MODULE_DIRS[module]) if (path := os.path.normpath(os.path.join(base, piece))) in tree)
            elif piece in tree and set() in (reach(piece), reach(piece + "/")):
                found.add(piece)
    return found


def read_source(repo, path):
    try:
        return (Path(repo) / path).read_text(errors="replace")
    except OSError as e:
        raise NoTaskKey(f"unreadable {path}") from e


class NoTaskKey(Exception):
    pass


def closure(module):
    found, todo = {module}, [module]
    while todo:
        for dep in verify_scope.DIRECT_DEPS.get(todo.pop(), ()):
            if dep not in found:
                found.add(dep)
                todo.append(dep)
    return found


def whole_tasks(args):
    """(WHOLE_STORE_TASKS the arguments run whole, their test filter properties); ((), {}) when an option makes none storable."""
    tasks, props, task, i = [], {}, None, 0
    while i < len(args):
        arg = args[i]
        if arg == "--tests" or arg.startswith("--tests="):
            if task in tasks:
                tasks.remove(task)
            i += 2 if arg == "--tests" else 1
            continue
        if arg.startswith(("-D", "-P")):
            name, _, value = arg[2:].partition("=")
            name = name.removeprefix("fresence.")
            if name in MODE_PROPS or name in CLASS_LIST_PROPS:
                props[name] = value
            elif name not in FREE_PROPS:
                return (), {}
        elif arg.startswith("-"):
            if arg not in FREE_FLAGS:
                return (), {}
        elif "Roborazzi" in arg:
            return (), {}
        else:
            task = arg
            if arg in WHOLE_STORE_TASKS and arg not in tasks:
                tasks.append(arg)
        i += 1
    return tuple(tasks), props


def env_storable(environ):
    import impact_map
    return not any(impact_map.HARNESS_JVM_OPTIONS.sub("", environ.get(n, "")).strip() for n in impact_map.TEST_JVM_ENV) and \
        not any(k.startswith(("ORG_GRADLE_PROJECT_", "ORG_GRADLE_SYSTEM")) for k in environ)


def jdk_homes(environ):
    """Every JDK or JRE Gradle can pick here: the scanned dirs, its toolchains under GRADLE_USER_HOME, JAVA_HOME and java on PATH."""
    patterns = [os.path.expanduser(p) for p in JDK_HOMES]
    if environ.get("GRADLE_USER_HOME"):
        patterns.append(os.path.join(environ["GRADLE_USER_HOME"], "jdks", "*"))
    found = {os.path.realpath(home) for pattern in patterns for home in glob.glob(pattern)}
    found.add(os.path.realpath(environ.get("JAVA_HOME") or os.devnull))
    if java := shutil.which("java", path=environ.get("PATH", "")):
        found.add(str(Path(java).resolve().parents[1]))
    return sorted(home for home in found if os.path.isdir(os.path.join(home, "bin")))


def jdk_identity(home):
    release = Path(home, "release")
    if release.is_file():
        return release.read_bytes()
    modules = os.stat(Path(home, "lib", "modules"))
    return f"modules {modules.st_size} {modules.st_mtime_ns}".encode()


def toolchains(environ):
    h = hashlib.sha256()
    for home in jdk_homes(environ):
        h.update(home.encode() + b"\n" + jdk_identity(home) + b"\n")
    go = subprocess.run(["go", "env", "GOVERSION"], capture_output=True, text=True, check=False) if shutil.which("go") else None
    return f"{h.hexdigest()} go {go.stdout.strip() if go else '-'}"


def task_key(repo, listing, task, props, environ, day, tools):
    """sha256 of what a whole run of task reads: the tree paths reach() ties to its module but for KEY_FREE files, every tree path
    its sources and the test fixtures of its closure name (named_paths, KEY_FREE or not), the environment variables they read, the test
    filters, the toolchains and the day."""
    import impact_map
    module = task.split(":")[1]
    modules = closure(module)
    sources = [p for p in listing if p.endswith((".kt", ".java")) and (found := verify_scope.source_of(p)) and found[0] in modules
               and not is_foreign_test(p, module)]
    build = [p for p in listing if p.startswith("client/") and verify_scope.is_build_file(p) and p.endswith((".kts", ".kt"))]
    texts = {p: read_source(repo, p) for p in sources + build}
    own_tests = {p: t for p, t in texts.items() if p in sources and verify_scope.owner(p) == module and is_test_set(p)}
    env_names = set(KEY_ENV).union(*(ENV_READ.findall(t) for t in texts.values()))
    tree = set(listing) | {path[:i] for path in listing for i, c in enumerate(path) if c == "/"}
    read_paths = set()
    for path in sources:
        if impact_map.TREE_API.search(texts[path]):
            read_paths.add(".")
        read_paths |= named_paths(texts[path], module, tree)
    tests = "\n".join(own_tests.values())
    h = hashlib.sha256(f"{TASK_KEY_VERSION} {task}\n".encode())
    for path, meta in listing.items():
        reached = reach(path)
        under = any(r == "." or path.startswith(r + "/") for r in read_paths)
        if path in read_paths or under or (not KEY_FREE.search(path) and not is_foreign_test(path, module)
                                           and (reached is EVERYTHING or reaches(task, reached))):
            h.update(f"{path} {meta}\n".encode())
    for name in sorted(props):
        value = props[name]
        if name in CLASS_LIST_PROPS:
            value = ",".join(sorted(n for n in value.split(",") if n and re.search(rf"\b{re.escape(n.split('#')[0])}\b", tests)))
            if not value:
                continue
        h.update(f"prop {name}={value}\n".encode())
    for name in sorted(env_names):
        h.update(f"env {name}={environ.get(name, '')}\n".encode())
    h.update(f"tools {tools}\nday {day}\n".encode())
    return h.hexdigest()


def task_store(index, repo, tree, args, answer=True, environ=None, now=None):
    """Lines for tools/build/gradle: "key\t<task>\t<key>" per storable whole task that runs, "hit\t<task>\t<run>\t<HH:MM>\t<log>" per task whose
    newest entry of its key in the index (tools/build/gradle REUSE_INDEX) within REUSE_HOURS is green, then "args\t<arg>" without the hit
    tasks and "run\t0" when no task is left."""
    environ = os.environ if environ is None else environ
    now = now or time.time()
    tasks, props = whole_tasks(args)
    if not tasks or not env_storable(environ):
        return []
    listed = subprocess.run(["git", "-C", str(repo), "ls-tree", "-r", "--full-tree", tree], capture_output=True, text=True)
    if listed.returncode != 0:
        return []
    listing = dict(reversed(line.split("\t", 1)) for line in listed.stdout.splitlines())
    day = time.strftime("%Y-%m-%d", time.gmtime(now))
    try:
        tools = toolchains(environ)
        keys = {task: task_key(repo, listing, task, props, environ, day, tools) for task in tasks}
    except (NoTaskKey, OSError):
        return []
    newest = {}
    try:
        for row in Path(index).read_text().splitlines():
            cells = row.split("\t")
            if len(cells) == 5 and cells[0] in keys.values() and cells[1].isdigit() and int(cells[1]) >= now - REUSE_HOURS * 3600:
                newest[cells[0]] = cells
    except OSError:
        pass
    out, hits = [], []
    for task, key in keys.items():
        row = newest.get(key) if answer else None
        if row and row[3] == "0" and Path(row[4]).is_file():
            hits.append(task)
            out.append(f"hit\t{task}\t{row[2]}\t{time.strftime('%H:%M', time.localtime(int(row[1])))}\t{row[4]}")
        else:
            out.append(f"key\t{task}\t{key}")
    if not hits:
        return out
    left, task_left, i = [], False, 0
    while i < len(args):
        arg = args[i]
        if arg in hits and (i == 0 or args[i - 1] not in ("--tests",)):
            i += 1
            continue
        if not arg.startswith("-") and (i == 0 or args[i - 1] != "--tests"):
            task_left = True
        left.append(arg)
        i += 1
    out += [f"args\t{arg}" for arg in left]
    return out if task_left else out + ["run\t0"]


def find_inputs(stamps, repo, tree, checks, paths, now=None):
    """The newest green reusable verdict whose every check had the same input key as in this tree and whose run named every path
    of this one (the ktlint of a scoped run lints the named files only), on whatever tree or commit it ran."""
    now = now or datetime.datetime.now(datetime.UTC)
    wanted = input_keys(repo, tree, checks)
    if not wanted:
        return None
    hits = []
    for path in Path(stamps).glob("*.json"):
        try:
            stamp = json.loads(path.read_text())
            time = datetime.datetime.fromisoformat(stamp["time"])
        except (ValueError, KeyError, OSError):
            continue
        if stamp.get("status") == 0 and stamp.get("reusable") and now - time < MAX_AGE and stamp.get("inputs") == wanted \
                and set(paths) <= set(stamp.get("paths") or ()):
            hits.append((time, path.stem, stamp))
    if not hits:
        return None
    time, stamp_id, stamp = max(hits, key=lambda found: found[0])
    return stamp_id, time, stamp["status"], "+".join(stamp.get("hosts", []))


def find(stamps, tree, checks, now=None):
    hit = newest(stamps, tree, checks, MAX_AGE, now or datetime.datetime.now(datetime.UTC))
    if not hit:
        return None
    time, stamp_id, stamp = hit
    return stamp_id, time, stamp["status"], "+".join(stamp.get("hosts", []))


def reach(path):
    """The gradle modules and "go" a changed file can affect, EVERYTHING when it is not known."""
    if path in INERT_FILES or (path.startswith(INERT_PREFIXES) and path not in BUILD_READ_TOOLS
                               and not path.startswith(CHECKED_TOOLS)) or ("/" not in path and path.endswith(".md")):
        return set()
    module = verify_scope.module_of(path)
    if module == "*":
        return EVERYTHING
    reached = {module} | verify_scope.dependents(module) if module else set()
    if path.startswith(GO_PREFIXES) or path in GO_FILES:
        return reached | {"go"} | SERVER_TEST_MODULES
    return reached if module else EVERYTHING


def task_groups(checks):
    """[(task, its --tests arguments)], None when the checks hold another gradle option."""
    groups, rest = [], list(checks)
    while rest:
        head = rest.pop(0)
        if head == "--tests" and groups and rest:
            groups[-1][1].extend([head, rest.pop(0)])
        elif head.startswith("-"):
            return None
        else:
            groups.append((head, []))
    return groups


def reaches(task, reached):
    if task == "go":
        return "go" in reached
    if task in WHOLE_TREE_TASKS:
        return bool(reached - {"go"})
    if not task.startswith(":"):
        return bool(reached - {"go"})
    return task.split(":")[1] in reached


def checks_reached(changed, groups):
    reached = set()
    for path in changed:
        found = reach(path)
        if found is EVERYTHING:
            return EVERYTHING
        reached |= found
    return [arg for task, filters in groups if reaches(task, reached) for arg in [task, *filters]]


def changed_files(repo, old_tree, tree):
    done = subprocess.run(["git", "-C", str(repo), "diff", "--name-only", "--no-renames", old_tree, tree],
                          capture_output=True, text=True)
    return done.stdout.split() if done.returncode == 0 else None


def rebased(stamps, repo, tree, checks, now=None):
    """(stamp id, time, stamp, checks to run again, changed file count) of the green verdict that leaves least to run."""
    now = now or datetime.datetime.now(datetime.UTC)
    wanted = task_groups(checks)
    if wanted is None:
        return None
    candidates = []
    for path in Path(stamps).glob("*.json"):
        try:
            stamp = json.loads(path.read_text())
            time = datetime.datetime.fromisoformat(stamp["time"])
        except (ValueError, KeyError, OSError):
            continue
        if stamp.get("status") != 0 or not stamp.get("reusable") or not stamp.get("tree") or stamp["tree"] == tree \
                or now - time >= MAX_AGE:
            continue
        if task_groups(stamp.get("checks") or []) == wanted:
            candidates.append((time, path.stem, stamp))
    best = None
    for time, stamp_id, stamp in sorted(candidates, key=lambda c: c[0], reverse=True)[:REBASE_CANDIDATES]:
        changed = changed_files(repo, stamp["tree"], tree)
        rerun = EVERYTHING if changed is None else checks_reached(changed, wanted)
        if rerun is EVERYTHING:
            continue
        if best is None or len(rerun) < len(best[3]):
            best = (stamp_id, time, stamp, rerun, len(changed))
        if not rerun:
            break
    return best


def is_ancestor(repo, older, newer):
    return subprocess.run(["git", "-C", str(repo), "merge-base", "--is-ancestor", older, newer], capture_output=True).returncode == 0


def read_json(path):
    try:
        return json.loads(Path(path).read_text())
    except (OSError, ValueError):
        return None


def red_entries(main, base):
    """The entries of the red master record first seen red at base or an ancestor of it."""
    record = read_json(Path(main) / RED_RECORD) or {}
    return [e for e in record.get("entries", []) if e.get("first_red") and is_ancestor(main, e["first_red"], base)]


def at_base_entries(log, at_base):
    """Record entries for the failures of log that the run at base (its log and sha) has too."""
    base_log, sha = at_base
    red_there = {build_digest.check_name(f) for f in build_digest.failures(Path(base_log).read_text(errors="replace"))[0]}
    return [{"check": build_digest.check_name(f), "line": f.line(), "kind": build_digest.record_kind(f), "first_red": sha, "at_base": True}
            for f in build_digest.failures(Path(log).read_text(errors="replace"))[0] if build_digest.check_name(f) in red_there]


def sort(log, main, base, stamp=None, at_base=None):
    """(mode, failures also red on master, since sha, {"since", "entries"} it was sorted against) of a failed run's log.
    A reused verdict is sorted against the entries its stamp holds; a stamp without them, and a new run, against the record
    and the failures red at base too (at_base: the log of the run there and its sha)."""
    held = (read_json(stamp) or {}).get("against") if stamp else None
    entries = held["entries"] if held is not None else red_entries(main, base) + (at_base_entries(log, at_base) if at_base else [])
    new, old, _, _ = build_digest.against_master(Path(log).read_text(errors="replace"), entries)
    used = [{"check": e["check"], "line": e["line"], "first_red": e.get("first_red", ""), **({"at_base": True} if e.get("at_base") else {})}
            for e in entries
            if any(build_digest.held_by(f, e) for f in old)]
    since = held["since"] if held is not None else used[0]["first_red"][:9] if used else ""
    mode = "plain" if not old else "new" if new else "same"
    return mode, len(old), since, {"since": since, "entries": used}


def base_tests(log, main, base):
    """The gradle arguments of the classes of the new failures of a failed run, [] unless all of them are cases of a plain test task."""
    new = build_digest.against_master(Path(log).read_text(errors="replace"), red_entries(main, base))[0]
    classes = {}
    for f in new:
        if f.kind != "test" or not f.task.startswith(":") or f.task in build_digest.SNAPSHOT_TASKS or f.task in WHOLE_TREE_TASKS:
            return []
        name = f.qualified or f.name.partition(" > ")[0]
        in_snapshots = f.task == ":desktopApp:test" and declares_snapshot(main, name.rsplit(".", 1)[-1])
        classes.setdefault(SNAPSHOT_RECORD_TASK if in_snapshots else f.task, set()).add(name)
    if sum(map(len, classes.values())) > BASE_MAX_CLASSES:
        return []
    return [arg for task, names in classes.items() for arg in (task, *[x for name in sorted(names) for x in ("--tests", name)])]


def red_failures(stamps, stamp_id, stamp):
    log = Path(stamps) / f"{stamp_id}.log"
    found = build_digest.failures(log.read_text(errors="replace"))[0] if log.exists() else []
    named = list(dict.fromkeys(f"{f.task or '?'}: {f.name}" if f.name else f.task or "?" for f in found))
    return named or [f"{task}: failed" for task, result in stamp.get("results", {}).items() if result == "fail"]


def red(stamps, tree, now=None):
    """Lines warning that the newest whole-task verdict of the tree is red, none when it passed or there is no verdict."""
    now = now or datetime.datetime.now(datetime.UTC)
    for path in sorted(Path(stamps).glob("*.json"), reverse=True)[:RED_SCAN]:
        try:
            stamp = json.loads(path.read_text())
            time = datetime.datetime.fromisoformat(stamp["time"])
        except (ValueError, KeyError, OSError):
            continue
        timed_out = stamp.get("status") == TIMED_OUT
        whole = not any(c.startswith("-") for c in stamp.get("checks", ["-"]))
        if stamp.get("tree") != tree or not whole or now - time >= BASE_MAX_AGE or not (timed_out or stamp.get("reusable")):
            continue
        when = time.astimezone().strftime("%m-%d %H:%M")
        if timed_out:
            return [f"HEAD tree {tree[:8]}: the last verify of this tree timed out ({when}), its verdict is unknown"]
        failed = red_failures(stamps, path.stem, stamp)
        if not any(v == "fail" for v in stamp.get("results", {}).values()) and not failed:
            return []
        rows = [", ".join(failed[i:i + RED_PER_LINE]) for i in range(0, len(failed), RED_PER_LINE)]
        if len(rows) > RED_LINES:
            shown = RED_LINES - 1
            rows = rows[:shown] + [f"and {len(failed) - shown * RED_PER_LINE} more"]
        rows[0] = f"HEAD tree {tree[:8]} is red (verify {when}): {rows[0]}"
        return rows
    return []


def declares_snapshot(root, name):
    declaration = re.compile(rf"^\s*(?:\w+\s+)*class\s+{re.escape(name)}\b", re.M)
    return any(declaration.search(path.read_text(errors="replace")) for path in (Path(root) / SNAPSHOT_SOURCES).rglob("*.kt"))


RED_CLASS = re.compile(r"[A-Za-z_]\w*")
IMPACT_SUITES = ("ui", "desktopApp")
BUILD_FILE_SUFFIXES = (".kts", ".toml", ".properties")


def red_classes(main, base):
    """Simple names of the test classes the red master record holds a failing case of."""
    names = set()
    for entry in red_entries(main, base):
        _, _, case = build_digest.recorded_check(entry).partition(" ")
        found = RED_CLASS.match(case)
        if entry.get("kind") == "test" and found:
            names.add(found.group())
    return names


def owned_classes(main, root, changed):
    """The simple class names a changed path ties to one test class alone: its own test file or a source only that class loads."""
    import impact_map
    owned = {Path(path).stem for path in changed}
    for suite in IMPACT_SUITES:
        loaded = impact_map.load_map(Path(main) / "unsynced" / "impact", str(root), suite)[0] or {"classes": {}}
        users = {}
        for name, entry in loaded["classes"].items():
            for path in entry["files"]:
                users.setdefault(path, set()).add(impact_map.simple_outer(name))
        owned |= {next(iter(found)) for path in changed if len(found := users.get(path, ())) == 1}
    return owned


def skip_red(main, root, base, changed):
    """The red test classes a run leaves out, sorted: not the ones the changed paths own."""
    red = red_classes(main, base)
    return sorted(red - owned_classes(main, root, changed)) if red else []


def red_class_inputs(main, base):
    """{simple class: (its task, the head it last ran at)} of the red master record; a record entry without "checked" ran at its first red head."""
    inputs = {}
    for entry in red_entries(main, base):
        task, _, case = build_digest.recorded_check(entry).partition(" ")
        found = RED_CLASS.match(case)
        if entry.get("kind") == "test" and found:
            inputs.setdefault(found.group(), (task, entry.get("checked") or entry["first_red"]))
    return inputs


def loaded_by_class(main, root):
    """{simple class: files it loaded} of the newest impact maps; a class no map knows is missing."""
    import impact_map
    loaded = {}
    for suite in IMPACT_SUITES:
        classes = (impact_map.load_map(Path(main) / "unsynced" / "impact", str(root), suite)[0] or {"classes": {}})["classes"]
        for name, entry in classes.items():
            loaded.setdefault(impact_map.simple_outer(name), set()).update(entry["files"])
    return loaded


def input_changed(name, task, changed, loaded):
    """Whether a changed path can alter the verdict of a class: unknown paths and build files always, a class the maps know by the files it
    loaded or its own file, one they do not know by the module of its task."""
    for path in changed:
        reached = reach(path)
        if reached is EVERYTHING or Path(path).stem == name or path.endswith(BUILD_FILE_SUFFIXES):
            return True
        if name in loaded:
            if path in loaded[name]:
                return True
        elif reaches(task, reached):
            return True
    return False


def skip_red_since_checked(main, root, base):
    """The red test classes whose inputs did not change since they last ran, sorted: a red verdict is final until an input moves."""
    inputs = red_class_inputs(main, base)
    if not inputs:
        return []
    loaded = loaded_by_class(main, root)
    skipped = []
    for name, (task, since) in inputs.items():
        changed = changed_files(main, since, base)
        if changed is not None and not input_changed(name, task, changed, loaded):
            skipped.append(name)
    return sorted(skipped)


TEST_XML = ("*/test-results/*/TEST-*.xml", "*/*/test-results/*/TEST-*.xml")


def suite_outcome(suite):
    failed = int(suite.get("failures") or 0) + int(suite.get("errors") or 0)
    return "fail" if failed or suite.find(".//failure") is not None or suite.find(".//error") is not None else "pass"


def run_outcome(status, fail_fast):
    return "pass" if not status else "cut" if fail_fast else "fail"


def cost_rows(build_dir, since, stamp_id, label, wall, now=None, status=0, fail_fast=False):
    """TSV rows: the seconds of every test class whose JUnit XML is newer than since, and one row with the wall seconds of the run.

build_dir is the Gradle build dir, plus after os.pathsep the unsynced/offload-out dir that tools/build/gradle pulls offloaded results into."""
    import impact_map
    stamp_time = (now or datetime.datetime.now(datetime.UTC)).isoformat(timespec="seconds")
    ceiling = float(wall) + impact_map.COST_WALL_SLACK_SECONDS
    rows = []
    roots = [Path(root) for root in str(build_dir).split(os.pathsep)]
    found = [path for root in roots for pattern in TEST_XML for path in root.glob(pattern)]
    loads = set()
    for path in sorted(found):
        if path.stat().st_mtime < since:
            continue
        try:
            suite = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        module, task = path.parts[-4], path.parts[-2]
        seconds = float(suite.get("time") or 0)
        outcome = impact_map.ASLEEP if seconds > ceiling else suite_outcome(suite)
        rows.append((stamp_time, stamp_id, "class", f":{module}:{task}", suite.get("name", path.stem), f"{seconds:.3f}", outcome))
        loads.add(source_load(path, roots))
    rows.append((stamp_time, stamp_id, "run", "-", label, str(wall), run_outcome(status, fail_fast)))
    for load in sorted(loads or {box_load()}, key=str):
        if load is not None:
            rows.append((stamp_time, stamp_id, "load", "-", f"cores={load[1]} mem_available_mb={load[2]}", f"{load[0]:.2f}", "-"))
    if None in loads:
        rows = [row for row in rows if row[2] != "load"]
    return rows


def source_load(path, roots):
    """The load of the box that ran a class: this box for the local build dir; for an offloaded run the reading the host left in the pulled
    dir (write_host_load), None when it left none, so a class timed where nobody measured the load is never taken as quiet."""
    if path.is_relative_to(roots[0]):
        return box_load()
    for parent in path.parents:
        if parent in roots:
            break
        try:
            load, cores, mem = (parent / HOST_LOAD_FILE).read_text().split()
            return float(load), int(cores), int(mem)
        except (OSError, ValueError):
            continue
    return None


def write_host_load(path):
    load = box_load()
    if load:
        Path(path).write_text(f"{load[0]:.2f} {load[1]} {load[2]}\n")


def box_load():
    """(loadavg 1 min, cores, MemAvailable in MB) of this box, None where /proc/meminfo has no MemAvailable."""
    try:
        meminfo = Path("/proc/meminfo").read_text()
        available_kb = int(re.search(r"^MemAvailable:\s+(\d+) kB", meminfo, re.M)[1])
        return os.getloadavg()[0], os.cpu_count() or 1, available_kb // 1024
    except (OSError, TypeError, ValueError):
        return None


def append_costs(costs, rows):
    costs = Path(costs)
    costs.parent.mkdir(parents=True, exist_ok=True)
    text = "".join("\t".join(row) + "\n" for row in rows)
    header = "" if costs.exists() and costs.stat().st_size else COSTS_HEADER
    with costs.open("a") as handle:
        handle.write(header + text)
def loop_runs(lock):
    try:
        with open(lock) as handle:
            fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        return True
    except OSError:
        return False
    return False


def master_moved_at(main):
    """When master last moved here (its reflog), the head's commit time without one."""
    out = subprocess.run(["git", "-C", str(main), "log", "-g", "-1", "--date=unix", "--format=%gd %ct", "refs/heads/master"],
                         capture_output=True, text=True).stdout
    if moved := re.search(r"@\{(\d+)\}", out):
        return int(moved[1])
    times = out.split()
    return int(times[-1]) if times and times[-1].isdigit() else None


def master_stale(main, now=None):
    """The line of a master head without a full-set verdict for MASTER_STALE while no loop runs, or None."""
    main = Path(main)
    head = subprocess.run(["git", "-C", str(main), "rev-parse", "-q", "--verify", "refs/heads/master"], capture_output=True, text=True).stdout.strip()
    loop = main / MASTER_LOOP_DIR
    try:
        checked = (json.loads((loop / "state.json").read_text()).get("checked") or {}).get("head")
    except (OSError, ValueError):
        checked = None
    if not head or checked == head or loop_runs(loop / "lock"):
        return None
    moved = master_moved_at(main)
    age = (now or datetime.datetime.now(datetime.UTC).timestamp()) - moved if moved else 0
    if age < MASTER_STALE.total_seconds():
        return None
    return (f"tools/test/verify: master {head[:9]} has had no full-set verdict for {int(age // 60)} min and no loop runs: "
            "tools/test/verify --master starts one")


def master_red(main):
    """The line of a red master record: its first red head, the failed checks, the first suspect and the record path; None without one."""
    path = Path(main) / RED_RECORD
    record = read_json(path)
    if not record:
        return None
    entries = record.get("entries") or []
    first = next((e["commits"][0] for e in entries if e.get("commits")), None)
    suspect = f", first suspect {first['sha'][:9]} {first['subject']}" if first else ""
    return f"tools/test/verify: master red since {record.get('first_red', '')[:9]}: {len(entries)} failed checks{suspect}, record {path}"


REVERTS = re.compile(r"^(?:Reverts: |This reverts commit )([0-9a-f]{40})\b", re.MULTILINE)


def reverted_base(repo, head="HEAD", master="master"):
    """(revert sha, reverted sha) of every commit on master but not in head whose reverted commit is an ancestor of head: the branch is built on code master threw out."""
    log = subprocess.run(["git", "-C", str(repo), "log", "--format=%H%x02%B%x01", f"{head}..{master}"], capture_output=True, text=True)
    found = []
    for chunk in log.stdout.split("\x01"):
        sha, _, body = chunk.strip().partition("\x02")
        for reverted in REVERTS.findall(body):
            if is_ancestor(repo, reverted, head):
                found.append((sha, reverted))
    return found


SUBMIT_VERDICTS = {0: "green", 1: "red", 3: "stale", 4: "red-on-master", 124: "timeout"}


def submit_request(out_dir, sha, tree, scope, root, base, paths, now=None):
    now = now or datetime.datetime.now(datetime.timezone.utc)
    request_id = f"{now.strftime('%Y%m%dT%H%M%SZ')}-{sha[:9]}-{os.getpid()}"
    request = {"id": request_id, "time": now.isoformat(timespec="seconds"), "sha": sha, "tree": tree, "base": base, "scope": scope,
               "root": root, "paths": list(paths), "log": f"{request_id}.log", "result": f"{request_id}.result.json"}
    Path(out_dir).mkdir(parents=True, exist_ok=True)
    target = Path(out_dir) / f"{request_id}.json"
    tmp = target.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(request, indent=1) + "\n")
    tmp.replace(target)
    return request_id


def static_failure(line, held=()):
    """The task of a log line that reports a failed static check (detekt, the arch rules, a compile) the red master record does not hold."""
    found = STATIC_FAILED.match(line)
    task = found.group(1) if found else None
    return None if task is None or any(check == task or check.startswith(f"{task} ") for check in held) else task


def watch_static(log, pid_file, marker, main, base, grace=STATIC_GRACE, sleep=time.sleep):
    """Follows a gradle batch's log; grace seconds after its first static check fails (the other static tasks run beside it and report in that
    time) writes the task to marker and sends SIGTERM to the pid in pid_file (the batch's tools/build/gradle), so a red that a style or rule scan
    knew in seconds does not wait for the tests. Returns the task, or None when the batch ended first; tools/test/verify stops the watcher after it."""
    held = [e.get("check", "") for e in red_entries(main, base)]
    while not Path(pid_file).exists():
        sleep(0.2)
    pid = int(Path(pid_file).read_text())
    alive = lambda: Path(f"/proc/{pid}").exists()
    offset, pending, task = 0, "", None
    while alive():
        with open(log, "rb") as handle:
            handle.seek(offset)
            chunk = handle.read()
        offset += len(chunk)
        *lines, pending = (pending + chunk.decode(errors="replace")).split("\n")
        task = next(filter(None, (static_failure(line, held) for line in lines)), None)
        if task:
            break
        sleep(0.5)
    else:
        return None
    sleep(grace)
    if not alive():
        return None
    Path(marker).write_text(task)
    os.kill(pid, signal.SIGTERM)
    return task


def first_failure(log_text):
    mine, _, failed = build_digest.failures(log_text)
    if mine:
        return f"{mine[0].task} {mine[0].name}".strip()
    if failed:
        return failed[0]
    lines = log_text.splitlines()
    named = next((line for line in lines if line.startswith(("slow_test_ratchet_red ", "proto-breaking: ", "proto-generated: "))), "")
    if named:
        return named
    # A reused verdict leaves only its digest: "failed: <tasks>" and one "Class > method: message" line per failure.
    for line, after in zip(lines, lines[1:] + [""]):
        if line.startswith("failed: "):
            test = DIGEST_TEST.match(after)
            return " ".join(filter(None, (line.removeprefix("failed: "), test and test[1])))
    return next((line for line in lines if RATCHET_LINE.match(line)), "")


def submit_result(out_dir, request_id, exit_code, now=None):
    now = now or datetime.datetime.now(datetime.timezone.utc)
    log = Path(out_dir) / f"{request_id}.log"
    text = log.read_text(errors="replace") if log.exists() else ""
    verdict = SUBMIT_VERDICTS.get(exit_code, "refused" if exit_code == 2 else "error")
    result = {"id": request_id, "time": now.isoformat(timespec="seconds"), "verdict": verdict, "exit": exit_code,
              "first_failure": first_failure(text) if exit_code in (1, 4) else "", "log": log.name}
    target = Path(out_dir) / f"{request_id}.result.json"
    tmp = target.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(result, indent=1) + "\n")
    tmp.replace(target)
    return result


SUBMIT_ID = re.compile(r"^\d{8}T\d{6}Z-[0-9a-f]+-\d+$")
WAIT_SECONDS = 580
WAIT_POLL = 2.0
WAIT_GRACE = 20.0
SUBMIT_DEAD = 3


def find_submit(out_dir, wanted):
    if SUBMIT_ID.match(wanted) and (Path(out_dir) / f"{wanted}.json").exists():
        return wanted
    ids =sorted(p.stem for p in Path(out_dir).glob(f"*-{wanted[:9]}*.json") if SUBMIT_ID.match(p.stem))
    return ids[-1] if ids else None


def lock_held(path):
    if not path.exists():
        return False
    with path.open("r") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return True
    return False


def runtime_dir(fallback="/tmp"):
    if runtime := os.environ.get("XDG_RUNTIME_DIR"):
        return Path(runtime)
    login = Path(f"/run/user/{os.getuid()}")
    if login.is_dir() and login.stat().st_uid == os.getuid():
        return login
    return Path(fallback)


def queue_dir():
    if override := os.environ.get("FRESENCE_TRAIN_DIR"):
        return Path(override)
    return runtime_dir(f"/tmp/fresence-train-{os.getuid()}") / "fresence-train"


def queued(sha):
    try:
        state = json.loads((queue_dir() / "state.json").read_text())
    except (OSError, ValueError):
        return False
    for entry in state.get("entries", {}).values():
        if entry.get("head") == sha:
            try:
                os.kill(entry["pid"], 0)
            except (OSError, KeyError, TypeError):
                continue
            return True
    return False


def wait_submit(out_dir, wanted, say=print, now=time.monotonic, sleep=time.sleep):
    """Exit status of a request's verdict; 124 after FRESENCE_WAIT_SECONDS; SUBMIT_DEAD for a request nothing works on any more (no verdict,
    no process holding <id>.lock, no live queue entry at its sha, older than FRESENCE_WAIT_GRACE); 2 when none matches."""
    limit, poll = float(os.environ.get("FRESENCE_WAIT_SECONDS", WAIT_SECONDS)), float(os.environ.get("FRESENCE_WAIT_POLL", WAIT_POLL))
    grace = float(os.environ.get("FRESENCE_WAIT_GRACE", WAIT_GRACE))
    request_id = find_submit(out_dir, wanted)
    if request_id is None:
        say(f"no submit request matches {wanted} in {out_dir}")
        return 2
    folder = Path(out_dir)
    deadline = now() + limit
    while True:
        try:
            verdict = json.loads((folder / f"{request_id}.verdict.json").read_text())
        except (OSError, ValueError):
            verdict = None
        if verdict is not None:
            say(f"submit: {request_id}")
            say(f"exit: {verdict.get('exit')}")
            say(f"message: {verdict.get('message', '')}")
            if verdict.get("train"):
                say(f"train: {verdict['train']}")
            return int(verdict.get("exit", 1))
        request_file = folder / f"{request_id}.json"
        try:
            request = json.loads(request_file.read_text())
            age = time.time() - request_file.stat().st_mtime
        except (OSError, ValueError):
            request, age = {}, 0.0
        if age > grace and not lock_held(folder / f"{request_id}.lock") and not queued(request.get("sha")):
            say(f"submit {request_id} has no verdict, no running submit process and no queue entry: submit again with tools/test/verify --submit <paths>")
            return SUBMIT_DEAD
        if now() >= deadline:
            say(f"still waiting: {request_id}, run the same command again")
            return TIMED_OUT
        sleep(min(poll, max(0.0, deadline - now())))


def main(argv):
    if argv[:1] == ["wait"] and len(argv) == 3:
        return wait_submit(argv[1], argv[2])
    if argv[:1] == ["submit-request"] and len(argv) >= 8 and argv[7] == "--":
        print(submit_request(*argv[1:7], paths=argv[8:]))
    elif argv[:1] == ["reverted-base"] and len(argv) == 2:
        found = reverted_base(argv[1])
        for revert, reverted in found:
            print(f"{reverted[:10]} was reverted on master by {revert[:10]}")
        return 1 if found else 0
    elif argv[:1] == ["submit-result"] and len(argv) == 4:
        result = submit_result(argv[1], argv[2], int(argv[3]))
        print(f"{result['verdict']}\t{result['first_failure']}")
    elif argv[:1] == ["task-store"] and len(argv) >= 5 and "--" in argv:
        split = argv.index("--")
        if argv[4:split] not in ([], ["--no-answer"]):
            sys.exit(__doc__)
        for line in task_store(argv[1], argv[2], argv[3], build_digest.unfiled(argv[split + 1:]), answer=split == 4):
            print(line)
    elif argv[:1] == ["host-load"] and len(argv) == 2:
        write_host_load(argv[1])
    elif argv[:1] == ["costs"] and len(argv) in (7, 9):
        since = Path(argv[4]).stat().st_mtime if Path(argv[4]).exists() else float("inf")
        status, fail_fast = (int(argv[7]), argv[8] == "1") if len(argv) == 9 else (0, False)
        append_costs(argv[1], cost_rows(argv[3], since, argv[2], argv[5], argv[6], status=status, fail_fast=fail_fast))
    elif argv[:1] == ["write"] and len(argv) >= 9 and "--" in argv:
        split = argv.index("--")
        rest = argv[9:split]
        options = {}
        while rest[:1] in (["--against"], ["--skipped"], ["--carried"], ["--ran"], ["--repo"]):
            options[rest[0][2:]], rest = rest[1], rest[2:]
        against = json.loads(options["against"]) if "against" in options else None
        write(*argv[1:9], checks=rest, paths=argv[split + 1:], against=against, skipped=options.get("skipped", "").split(),
              carried=options.get("carried"), ran=options["ran"].split() if "ran" in options else None,
              repo=options.get("repo"))
    elif argv[:1] == ["inputs"] and len(argv) >= 6 and argv[4].isdigit():
        count = int(argv[4])
        hit = find_inputs(argv[1], argv[2], argv[3], argv[5 + count:], argv[5:5 + count])
        if not hit:
            return 1
        stamp_id, time, status, hosts = hit
        print(f"{stamp_id}\t{time.astimezone().strftime('%H:%M')}\t{status}\t{hosts}")
    elif argv[:1] == ["rebased"] and len(argv) >= 4:
        hit = rebased(argv[1], argv[2], argv[3], argv[4:])
        if not hit:
            return 1
        stamp_id, time, stamp, rerun, changed = hit
        print(f"{stamp_id}\t{time.astimezone().strftime('%H:%M')}\t{'+'.join(stamp.get('hosts', []))}\t{changed}")
        print("\t".join(rerun))
    elif argv[:1] == ["find"] and len(argv) >= 3:
        hit = find(argv[1], argv[2], argv[3:])
        if not hit:
            return 1
        stamp_id, time, status, hosts = hit
        print(f"{stamp_id}\t{time.astimezone().strftime('%H:%M')}\t{status}\t{hosts}")
    elif argv[:1] == ["sort"] and len(argv) in (5, 7):
        mode, also, since, against = sort(argv[1], argv[2], argv[3], None if argv[4] == "-" else argv[4], tuple(argv[5:]) or None)
        print(f"{mode}\t{also}\t{since or '-'}")
        print(json.dumps(against, separators=(",", ":")))
    elif argv[:1] == ["watch-static"] and len(argv) == 7:
        watch_static(argv[1], argv[2], argv[3], argv[4], argv[5], float(argv[6]))
    elif argv[:1] == ["base-tests"] and len(argv) == 4:
        for arg in base_tests(*argv[1:]):
            print(arg)
    elif argv[:1] == ["skip-red"] and len(argv) >= 4:
        names = skip_red_since_checked(*argv[1:4]) if argv[4:] == ["--since-checked"] else skip_red(argv[1], argv[2], argv[3], argv[4:])
        for name in names:
            print(name)
    elif argv[:1] == ["master"] and len(argv) == 2:
        for line in (master_red(argv[1]), master_stale(argv[1])):
            if line:
                print(line)
    elif argv[:1] == ["red"] and len(argv) == 3:
        print("\n".join(red(argv[1], argv[2])))
    else:
        sys.exit(__doc__)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
