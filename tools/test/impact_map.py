#!/usr/bin/env python3
"""Test impact maps of :screens:jvmTest and desktopApp snapshots, read by tools/test/verify (python3 -I impact_map.py record|select ...).

digest --logs <class+load log dir>
    Replaces each load-<pid>.log by load-<pid>.json (class names and source keys): a recording on an offload host digests its logs
    there, where the class files are, and record reads either kind.
record --logs <class+load log dir> --xml <junit xml dir> --commit <sha> --root <checkout> --out-dir <map dir>
    One log per test class (forkEvery 1, -PimpactLog, client/ui/screens/build.gradle.kts) -> <map dir>/ui-jvmTest-<sha>.json with {"commit",
    "recorded", "classes": {fqcn: {"seconds", "files"}}}: the repo files whose classes the test loaded (SourceFile and the Kotlin SMAP
    of inlined code map a class to its file), plus the composeResources directory of every module whose resources package it loaded.
    Written atomically, the 8 newest maps stay. A loaded class that cannot be read fails the run with nothing written.
select --map-dir <map dir> --root <checkout> [--slow-skip] [--keep A,B] [--max-share 0.6] [--budget s] [--stamps dir] [--costs tsv]
    Line 1 is the message tools/test/verify prints, the next lines are --tests patterns; no pattern line means the whole suite runs,
    a single line --skip that no snapshot class can see the change and the task is left out.
    The map is the newest one whose commit is an ancestor of HEAD; the change is the working tree of --root against
    --base, else merge-base(HEAD, master) (the map commit when master is missing) and against HEAD, untracked files included. What master changed since the map
    belongs to the master loop, not to the run. A changed source the map commit did not have selects the classes that loaded
    another file of its directory.
    The ui suite has a budget of test seconds (--budget, default FRESENCE_LANDING_SECONDS or 60; a class costs its median
    seconds in --costs over HISTORY_DAYS, else its map seconds). A selected class whose cost is over 60 s (PRESUBMIT_CLASS_SECONDS)
    is postsubmit unless its test file is touched or it is a guard; the last output line "# postsubmit A,B" names them.
    A :core:test run leaves the task out for a file or build file of a module outside its classpath (ui, card, androidApp and the like).
    A change of client/engine/core/native (the Rust of the MLS binding) selects the :core:test classes that import app.fresence.mls, no :screens:jvmTest class, and nothing for its cargo tests.
    A change of client/gradle/libs.versions.toml selects the classes that loaded a file of a module (or of a module built on it, DIRECT_DEPS) whose
    build script reads a changed alias, a version through the entries that reference it and a library through its bundles; a read by the root
    build, the build logic or a module outside DIRECT_DEPS still makes every class a candidate.
    A file no test loaded selects the classes whose source names its public const, inline or typealias declarations (a private one
    reaches no other file). A file the map cannot judge (an inline declaration whose name does not parse, a test
    resource, a path outside the source sets) makes every class a candidate instead of running the whole suite. Over the
    budget the classes of touched test files and the guards (SCANNERS) stay, then the classes whose test sits in the package of a
    changed source, then the rest, each group in the order of their failures in the
    stamp logs of --stamps over HISTORY_DAYS per test second, ties by fewer loaded files, each one taken while it fits; the
    message counts the classes and seconds left to the master loop. The failing classes of each stamp log are cached by log name and
    size in <stamps>/failure-classes.cache, so a warm select takes about 0.4 s. A protocol/protobuf/proto/ change selects the classes whose source names ../protocol/protobuf/proto, a module build file the classes that loaded a file of
    that module, a core server or protocol/tests/testdata file the classes that start the real server or name protocol/tests/testdata, a nightly
    list the classes it names. Only a snapshot wire schema and a file no class names still force the whole suite or, for jvmTest,
    make every class a candidate with the reason printed. The snapshot suite has no budget and runs whole on what the map cannot judge.
    With --store <main checkout> a :screens:jvmTest class whose key has a green result in the store is left out and counted "from store".
answer --root <checkout> --map-dir <map dir> --store <main checkout> -- <tools/build/gradle args>
    The result store of :screens:jvmTest (unsynced/check/results/ui-jvmTest/<class>/<key>.json); a part (:screens:jvmTestCard, Editor, Room, Guards, Rest)
    reads and writes the same records for its own classes only, :screens:jvmTestParts for every class. Prints "args\t<arg>" lines, the
    arguments with every class that has a result for its key left out (-Dfresence.skipTests) and a --tests pattern whose classes all
    have one dropped, the task too when none is left; "red\t<line>\t<failure>" per red result, which stays a verdict until an input of
    the class changes; "note\t<line>" for the log. A class that runs and has a partial record for its key (the methods that passed in
    a run that did not cover it whole: a fail-fast stop, a method filter, a method shard) leaves those methods out as Class#method
    units of -Dfresence.skipTests when its simple name is unique and the names are plain identifiers.
store --root <checkout> --map-dir <map dir> --store <main checkout> --xml <dir>[:<dir>] --since <file> --tree <sha> --status <n>
      --run <id> --host <name> -- <tools/build/gradle args>
    Writes the result of every class whose JUnit XML is newer than --since, when the working tree is still --tree and the arguments ran
    the class whole. The key of a class (class_key) is a sha256 over the files of its map entry, the files that declare a name they
    reference (same package, imports, transitively), the build closure; when one of those differs from the map commit, every source
    a name leads to from them, transitively, and every changed file since the map commit that is no source; the whole tree for a
    class that reads repo paths (a scanner, a test source naming a path outside its module or the checkout root; protocol/tests/cases and
    unsynced/ are no tree inputs, the first is in the build closure), and the day for a test that reads the clock. The parsed
    sources and file digests are kept by stat in <git dir>/fresence-key-index.json, files changed in the last RACY_SECONDS are not. client/ui/screens/test-weights.tsv and client/flaky-quarantine.txt are read by the :architecture ratchets only, and
    client/ui/screens/test-weights.methods.tsv only picks the shard of a method: they are in no key here and an edit of any selects no class
    (NO_TEST_READS). Gradle's own cache of a test task gets the same reads
    declared per module in client/build-logic TestPlugin.kt. A class with no map
    entry, an unreadable input or arguments outside STORE_PROPS has no key: it runs and nothing is stored.
    A record is {"result": "pass"|"fail"|"partial", "cases": {method: "pass"}, ...}. A failed method makes the class "fail". All passed
    is "pass" only when the run covered the class whole but for the Class#method skip units naming it, and those passed under the same
    key before; otherwise the passes merge into "partial", which answers no class. -Dfresence.tests, a method list of slow or nightly
    tests, a class split by client/ui/screens/test-weights.methods.tsv in a -PtestShard run and a red fail-fast run (a fork it stopped may have
    cut a class short with no skipped case in the XML) leave a class partial.
"""
import argparse
import glob
import hashlib
import json
import os
import re
import shutil
import stat
import struct
import subprocess
import sys
import tempfile
import time
import tomllib
import xml.etree.ElementTree as ET
import zipfile
from collections import defaultdict
from pathlib import Path

sys.path[:0] = [str(Path(__file__).resolve().parents[1] / name) for name in ("test", "build")]
import build_digest  # noqa: E402
import snapshot_store  # noqa: E402
from verify_scope import DIRECT_DEPS, MODULE_DIRS, dependents, is_build_file, owner as module_dir_of, source_of  # noqa: E402

KEEP_PREFIXES = ("app.fresence.", "fresence.")
LOAD_LINE = re.compile(r"\]\s(\S+) source: (.*)$")
RES_PACKAGE = re.compile(r"^app\.fresence\.(\w+)\.resources\.")
RESOURCE_PACKAGE_MODULES = {"ui": "screens", "uikit": "design"}
SOURCE_EXT = (".kt", ".java")
CP_MODULES = {"screens", "design", "card", "demo", "media", "model", "watchdog"}
CP_SETS = {"commonMain", "jvmMain", "jvmAndAndroidMain", "main", "frameProbe", "twitchy", "fakes"}
UI_TEST_SETS = {("screens", "jvmTest"), ("screens", "commonTest"), ("design", "frameProbe")}
IGNORED_MODULES = {"androidApp", "desktopApp", "webDemo", "baselineprofile"}
IGNORED_PATHS = ("client/kotlin-js-store/", "client/release/licenses/")
SCANNERS = {"RingOverFillGuardTest", "DesktopPointerRulesTest", "CrashReportsTest", "NoNetworkInUiTest",
            "ViewerEntryParityTest", "KeyboardRulesTest", "TranslationsTest"}
SCANNED_EXT = (".kt", ".java", ".xml", ".kts")
IGNORED_NAMES = re.compile(r"(\.md$|lint-baseline\.xml$|slow-tests\.txt$|\.gitignore$|\.editorconfig$)")
NO_TEST_READS = {"client/ui/screens/test-weights.tsv", "client/flaky-quarantine.txt", "client/ui/screens/test-weights.methods.tsv"}
OUTSIDE = ("tools/", "dev/", "docs/","server/", "cli/", "packaging/", "protocol/go/gen/", "unsynced/", ".claude/", ".github/")
NATIVE_DIR = "client/engine/core/native/"
NATIVE_CARGO_TESTS = "client/engine/core/native/tests/"
MLS_BINDING_USERS = r"^(package|import) app\.fresence\.mls\b"
PACKAGE = re.compile(r"^\s*package\s+([\w.]+)", re.M)
CONST_VAL = re.compile(r"^\s*(?:(?:public|internal)\s+)?const\s+val\s+(\w+)", re.M)
CONST_DECL = re.compile(r"^\s*(?:(?:public|internal)\s+)?const\s+val\s+(\w+)[^=\n]*=(.*)$", re.M)
INLINE_DECL = re.compile(r"^\s*(?:@\w+(?:\([^)]*\))?\s+)*((?:\w+\s+)*?)(?:inline|typealias)\s+(?:(?:fun|val|var|class|interface)\s+)?(.*)$", re.M)
CONTINUES = re.compile(r"[-+*/%(,&|]$|\b(?:shl|shr|ushr|and|or|xor)$")
MAP_PREFIX, MAP_KEEP = "ui-jvmTest-", 8
MAP_PREFIXES = {"ui": MAP_PREFIX, "desktopApp": "desktopApp-roborazzi-", "core": "core-test-"}
SUITE_MODULE = {"ui": "screens", "desktopApp": "desktopApp", "core": "core"}
MAP_TASKS = {"ui": ":screens:jvmTest", "desktopApp": ":desktopApp:verifyRoborazziJvm", "core": ":core:test"}
CORE_TEST_SETS = {("core", "test")}
CORE_CP_MODULES = {"core", "model", "demo"}
CORE_READS = ("protocol/", "server/", "tools/run/server", "dev/server")
SNAPSHOT_TEST_SETS = {("desktopApp", "snapshot"), ("desktopApp", "audit"), ("design", "frameProbe")}
TOP_CLASS = re.compile(r"^(?:(?:internal|private|abstract|open|final|public)\s+)*class\s+(\w+)", re.M)
MAX_SHARE = 0.6
VALUES_XML = re.compile(r"^client/[\w/-]+/src/\w+/composeResources/values(?:-([a-z]{2,3})[\w-]*)?/[^/]+\.xml$")
STRING_REF = r"\.(?:string|plurals|array)\.(?:{keys})\b|\ball(?:String|PluralString|StringArray)Resources\b"
MANIFEST = "client/apps/desktop/snapshots.manifest"
MANIFEST_ENTRY = re.compile(r"^[+-][0-9a-f]{64}\s+(\w+)/", re.M)
SKIP_TASK = "--skip"
LANDING_SECONDS = 60
PRESUBMIT_CLASS_SECONDS = 60
POSTSUBMIT_NAMES = 8
POSTSUBMIT_PREFIX = "# postsubmit "
HISTORY_DAYS = 28
ASLEEP = "asleep"
COST_CLASS_CEILING_SECONDS = 14400
COST_WALL_SLACK_SECONDS = 1.0
FAILURE_CACHE = "failure-classes.cache"
TEST_FAILED = re.compile(r"^\S+ > .+ FAILED$", re.M)
STAMP_TIME = re.compile(r"^(\d{8}T\d{6}Z)-")
SUITE_NAME = re.compile(r"\[.*\]$")
STORE_TASK = build_digest.STORE_TASK
STORE_PLATFORM = STORE_TASK.rsplit(":", 1)[-1].removesuffix("Test")
STORE_DIR = "unsynced/check/results/ui-jvmTest"
STORE_KEPT = 16
KEY_VERSION = "1"
DONE_FILE = "done.tsv"
RESUME_COMMIT = "commit"
STORE_PROPS = {"skipTests", "slowTests", "slowTestsKeep", "nightlyTests", "testShard", "tests", "failFast", "impactLog",
               "kotlin.internal.incremental.enableUnsafeOptimizationsForMultiplatform"}
METHOD_SKIPS = {"slowTests": "client/ui/screens/slow-tests.txt", "nightlyTests": "client/ui/screens/nightly-tests.txt"}
SHARD_METHODS = "client/ui/screens/test-weights.methods.tsv"
TARGET_CASE = re.compile(r"\[[A-Za-z]+\]$")
PLAIN_METHOD = re.compile(r"^[A-Za-z_]\w*$")
TEST_JVM_ENV = ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS")
HARNESS_JVM_OPTIONS = re.compile(r"-D(?:java\.io\.tmpdir|skiko\.data\.path)=\S+")
ENV_INPUTS = ("protocol/tests/cases/", "client/ui/screens/src/jvmTest/resources/", "tools/test/skip-tests.init.gradle", "dev/tools/skip-tests.init.gradle")
DRIFT_ROOTS = ("client/", "app/", "protocol/")
STALE_MAP_FILES = 50
TOP_DECL = re.compile(r"^((?:@\S+\s+|[a-z]+\s+)*)(fun|val|var|class|object|interface|typealias)\b([^(={\n]*)", re.M)
IMPORT = re.compile(r"^\s*import\s+([\w.`]+)(\.\*)?", re.M)
IDENT = re.compile(r"\w+")
TREE_PATH = re.compile(r'"((?:\.\./)+[^"]*|(?:client|src|docs|dev|tools|protocol|gradle|server|cli|packaging)/[^"]*)"')
TREE_API = re.compile(r"user\.dir|rootDir|projectDir|repoRoot")
NOT_TREE_INPUTS = ("unsynced/", "protocol/tests/cases")
READS_CLOCK = re.compile(r"\b(?:LocalDate|LocalDateTime|ZonedDateTime|Instant)\.now\b|\btodayIn\b|Clock\.System\.now|currentTimeMillis")
INDEX_FILE = "fresence-key-index.json"
INDEX_VERSION = hashlib.sha256("\0".join((KEY_VERSION, PACKAGE.pattern, TOP_DECL.pattern, IDENT.pattern, IMPORT.pattern, TREE_PATH.pattern,
                                          TREE_API.pattern, *NOT_TREE_INPUTS, READS_CLOCK.pattern)).encode()).hexdigest()[:16]
RACY_SECONDS = 2
DROPPABLE = re.compile(r"^(?:\*\.?|[\w.]*\.)?[A-Z][\w$]*(?:\$?\*)?$")


def git(root, *args, check=False):
    done = subprocess.run(["git", "-C", root, *args], capture_output=True, text=True, errors="replace")
    if check and done.returncode:
        raise RuntimeError(done.stderr.strip())
    return done.stdout


def git_ok(root, *args):
    return subprocess.run(["git", "-C", root, *args], capture_output=True).returncode == 0


def class_attrs(data):
    """(SourceFile, SourceDebugExtension) of a class file."""
    count = struct.unpack(">H", data[8:10])[0]
    pool = [None] * count
    pos, i = 10, 1
    while i < count:
        tag = data[pos]
        if tag == 1:
            n = struct.unpack(">H", data[pos + 1:pos + 3])[0]
            pool[i] = data[pos + 3:pos + 3 + n].decode("utf-8", "replace")
            pos += 3 + n
        elif tag in (7, 8, 16, 19, 20):
            pos += 3
        elif tag == 15:
            pos += 4
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            pos += 5
        elif tag in (5, 6):
            pos += 9
            i += 1
        else:
            raise ValueError(f"bad constant tag {tag}")
        i += 1
    pos += 6
    pos += 2 + 2 * struct.unpack(">H", data[pos:pos + 2])[0]

    def skip_members(p):
        n = struct.unpack(">H", data[p:p + 2])[0]
        p += 2
        for _ in range(n):
            p += 6
            attributes = struct.unpack(">H", data[p:p + 2])[0]
            p += 2
            for _ in range(attributes):
                p += 6 + struct.unpack(">I", data[p + 2:p + 6])[0]
        return p

    pos = skip_members(skip_members(pos))
    attributes = struct.unpack(">H", data[pos:pos + 2])[0]
    pos += 2
    source_file, smap = None, None
    for _ in range(attributes):
        name = pool[struct.unpack(">H", data[pos:pos + 2])[0]]
        length = struct.unpack(">I", data[pos + 2:pos + 6])[0]
        body = data[pos + 6:pos + 6 + length]
        if name == "SourceFile":
            source_file = pool[struct.unpack(">H", body)[0]]
        elif name == "SourceDebugExtension":
            smap = body.decode("utf-8", "replace")
        pos += 6 + length
    return source_file, smap


def smap_paths(smap):
    """The source paths of the *F section of a Kotlin SMAP."""
    paths, in_files, lines = [], False, smap.splitlines()
    for idx, line in enumerate(lines):
        if line.startswith("*"):
            in_files = line == "*F"
        elif in_files and line.startswith("+ ") and idx + 1 < len(lines):
            paths.append(lines[idx + 1].strip())
    return paths


class ClassUnreadable(Exception):
    pass


class ClassReader:
    def __init__(self):
        self.jars = {}
        self.keys = {}

    def read(self, name, source):
        rel = name.replace(".", "/") + ".class"
        if source.startswith("jar:file:"):
            jar = source[len("jar:file:"):].split("!/")[0]
        elif source.startswith("file:") and source.endswith(".jar"):
            jar = source[len("file:"):]
        elif source.startswith("file:"):
            with open(os.path.join(source[len("file:"):], rel), "rb") as handle:
                return handle.read()
        else:
            return None
        archive = self.jars.get(jar) or self.jars.setdefault(jar, zipfile.ZipFile(jar))
        return archive.read(rel)

    def source_keys(self, name, source):
        """package path + file name of the sources a loaded class came from (its own file and inlined ones)."""
        if name not in self.keys:
            keys = set()
            try:
                data = self.read(name, source)
                source_file, smap = class_attrs(data) if data else (None, None)
            except (KeyError, OSError, ValueError, IndexError, struct.error, zipfile.BadZipFile) as error:
                raise ClassUnreadable(f"cannot read the class {name} from {source}: {error!r}") from error
            if data:
                if source_file:
                    keys.add(name.rsplit(".", 1)[0].replace(".", "/") + "/" + source_file)
                keys.update(p for p in smap_paths(smap or "") if p.endswith(SOURCE_EXT))
            self.keys[name] = keys
        return self.keys[name]


def source_key(path, text):
    found = PACKAGE.search(text)
    if found:
        return found.group(1).replace(".", "/") + "/" + os.path.basename(path)
    return re.split(r"/(?:kotlin|java)/", path, maxsplit=1)[-1]


def repo_index(root):
    """source key -> the repo files with it (expect and actual may share one)."""
    index = defaultdict(list)
    for path in git(root, "ls-files", "-z", "client").split("\0"):
        if path.endswith(SOURCE_EXT):
            try:
                with open(os.path.join(root, path), errors="replace") as handle:
                    index[source_key(path, handle.read())].append(path)
            except OSError:
                pass
    return index


def resource_dir(root, package):
    """The composeResources directory behind an app.fresence.<package>.resources class."""
    directory = MODULE_DIRS.get(RESOURCE_PACKAGE_MODULES.get(package, package))
    if not directory or not os.path.isdir(os.path.join(root, directory)):
        return None
    return f"{directory}/src/commonMain/composeResources/"


def read_results(xml_dir):
    times, names, failed = defaultdict(float), set(), set()
    for path in glob.glob(os.path.join(xml_dir, "TEST-*.xml")):
        for case in ET.parse(path).getroot().iter("testcase"):
            name = case.get("classname")
            names.add(name)
            times[name] += float(case.get("time") or 0)
            if case.find("failure") is not None or case.find("error") is not None:
                failed.add(name)
    return times, names, failed


def read_done(logs):
    """class -> (seconds, failed) of the classes a run finished before it was cut (done.tsv of the init script)."""
    done = {}
    try:
        with open(os.path.join(logs, DONE_FILE), errors="replace") as handle:
            for line in handle:
                name, _, rest = line.rstrip("\n").partition("\t")
                seconds, _, failed = rest.partition("\t")
                try:
                    done[name] = (float(seconds), failed == "1")
                except ValueError:
                    continue
    except FileNotFoundError:
        pass
    return done


def moves_test_results(path):
    if path.startswith(CORE_READS):
        return True
    return not (path.startswith(OUTSIDE) or IGNORED_NAMES.search(path))


def resume_logs(logs, commit, root):
    """Prepares the kept log dir of a recording cut at an earlier commit: its done.tsv and load logs stay when no file that moves
    test results changed since that commit (docs, dev/ and the like do not), else the dir is emptied. Returns the line to print."""
    kept = ""
    try:
        with open(os.path.join(logs, RESUME_COMMIT)) as handle:
            kept = handle.read().strip()
    except FileNotFoundError:
        pass
    if not (kept and read_done(logs)):
        reason = "no cut recording kept"
    elif kept != commit and not git_ok(root, "cat-file", "-e", kept + "^{commit}"):
        reason = f"{kept[:7]} is not in this repository"
    elif kept != commit and any(moves_test_results(path) for path in git(root, "diff", "--name-only", "--no-renames", kept, commit).splitlines()):
        reason = f"{kept[:7]} to {commit[:7]} changed test sources"
    else:
        return f"impact_map: resuming the recording cut at {kept[:7]}: {len(read_done(logs))} classes finished"
    shutil.rmtree(logs, ignore_errors=True)
    os.makedirs(logs)
    with open(os.path.join(logs, RESUME_COMMIT), "w") as handle:
        handle.write(commit + "\n")
    return f"impact_map: recording from scratch ({reason})"


def map_files(map_dir, suite="ui"):
    """The maps of a directory, newest first."""
    paths = glob.glob(os.path.join(map_dir, f"{MAP_PREFIXES[suite]}*.json"))
    return sorted(paths, key=lambda p: (os.path.getmtime(p), p), reverse=True)


def log_digest(path, reader):
    """(loaded repo class names, source keys of their files) of a class-load log or of its digest."""
    if path.endswith(".json"):
        with open(path) as handle:
            data = json.load(handle)
        return set(data["names"]), set(data["keys"])
    names, keys = set(), set()
    with open(path, errors="replace") as handle:
        for line in handle:
            found = LOAD_LINE.search(line.rstrip("\n"))
            if found and found.group(1).startswith(KEEP_PREFIXES):
                names.add(found.group(1))
                try:
                    keys |= reader.source_keys(found.group(1), found.group(2).strip())
                except ClassUnreadable as error:
                    raise SystemExit(f"impact_map: {error}; nothing written") from error
    return names, keys


def digest(logs):
    """Replaces every load-*.log of a directory by load-*.json: the class files are where the log was written, not where it is read."""
    reader, count = ClassReader(), 0
    for path in sorted(glob.glob(os.path.join(logs, "load-*.log"))):
        names, keys = log_digest(path, reader)
        target = path[:-len(".log")] + ".json"
        with open(target + ".tmp", "w") as handle:
            json.dump({"names": sorted(names), "keys": sorted(keys)}, handle)
        os.replace(target + ".tmp", target)
        os.remove(path)
        count += 1
    return count


def record(logs, xml_dir, commit, root, out_dir, now=None, suite="ui", clear_logs=False):
    times, xml_names, failed = read_results(xml_dir)
    for name, (seconds, red) in read_done(logs).items():
        if name not in xml_names:
            xml_names.add(name)
            times[name] = seconds
            if red:
                failed.add(name)
    index, reader, classes, recorded = repo_index(root), ClassReader(), {}, set()
    for log in sorted(glob.glob(os.path.join(logs, "load-*.log")) + glob.glob(os.path.join(logs, "load-*.json"))):
        loaded, keys = log_digest(log, reader)
        owners = sorted(loaded & xml_names)
        files = set()
        for key in keys:
            files.update(index.get(key, ()))
        for name in loaded:
            module = RES_PACKAGE.match(name)
            if module and (directory := resource_dir(root, module.group(1))):
                files.add(directory)
        for owner in owners:
            entry = classes.setdefault(owner, {"seconds": times[owner], "files": set()})
            entry["files"] |= files
            recorded.add(owner)
    missing = sorted(xml_names - recorded - failed)
    if not classes or missing:
        raise SystemExit(f"impact_map: {len(missing)} of {len(xml_names)} test classes have no load log, nothing written: {missing[:5]}")
    for name in failed:
        classes.setdefault(name, {"seconds": times[name], "files": set()})["failed"] = True
    recorded_at = int(now or time.time())
    data = {"commit": commit, "recorded": recorded_at,
            "classes": {name: {"seconds": round(v["seconds"], 3), "files": sorted(v["files"]), **({"failed": True} if v.get("failed") else {})}
                        for name, v in sorted(classes.items())}}
    out_dir = os.path.abspath(out_dir)
    os.makedirs(out_dir, exist_ok=True)
    out = os.path.join(out_dir, f"{MAP_PREFIXES[suite]}{commit}.json")
    handle, tmp = tempfile.mkstemp(dir=out_dir, suffix=".tmp")
    with os.fdopen(handle, "w") as stream:
        json.dump(data, stream)
    os.utime(tmp, (recorded_at, recorded_at))
    os.replace(tmp, out)
    for old in map_files(out_dir, suite)[MAP_KEEP:]:
        os.remove(old)
    if clear_logs:
        shutil.rmtree(logs, ignore_errors=True)
    return f"impact_map: {len(classes)} classes, {sum(v['seconds'] for v in classes.values()):.0f}s, commit {commit[:7]}, written to {out}"


def change_base(root, commit):
    """merge-base(HEAD, master), the map commit when master is missing."""
    return git(root, "merge-base", "HEAD", "master").strip() or commit


def changes_since(root, commit, with_head=False):
    """path -> A (not in the commit), M or D, for the working tree against the commit, untracked files included; with_head adds the
    working tree against HEAD, so an edit that puts back what a commit of the branch changed is still a change."""
    changed = {}
    for since in dict.fromkeys(("HEAD", commit) if with_head else (commit,)):
        tokens = git(root, "diff", "--name-status", "--no-renames", "-z", since).split("\0")
        for status, path in zip(tokens[0::2], tokens[1::2]):
            changed[path] = status[:1]
    for path in git(root, "ls-files", "-z", "--others", "--exclude-standard").split("\0"):
        if path:
            changed[path] = "A"
    return changed


def simple_outer(name):
    return name.rsplit(".", 1)[-1].split("$")[0]


def parsed_test_patterns(root, path):
    """--tests patterns of the classes a test source declares (the map knows nothing of a new or renamed one)."""
    try:
        with open(os.path.join(root, path), errors="replace") as handle:
            text = handle.read()
    except OSError:
        return []
    package = PACKAGE.search(text)
    prefix = package.group(1) + "." if package else ""
    return [p for name in TOP_CLASS.findall(text) for p in (prefix + name, f"{prefix}{name}$*")]


def slow_whole_classes(root, keep, suite="ui"):
    """The whole classes -PslowTests=skip leaves out of a module's test task (<module dir>/slow-tests.txt) unless kept."""
    try:
        with open(os.path.join(root, MODULE_DIRS[SUITE_MODULE[suite]], "slow-tests.txt")) as handle:
            entries = [line.strip() for line in handle if line.strip() and not line.startswith("#")]
    except OSError:
        return set()
    return {e for e in entries if "." not in e} - set(keep)


SERVER_STARTERS = r"fresence\.(next-dir|test-env)"
PROTO_READERS = r"\.\./protocol/protobuf/proto\b"
DETEKT_BASELINE = re.compile(r"^client/[\w/-]+/detekt-baseline\.xml$")
NIGHTLY_LIST = re.compile(r"^client/(?:ui/screens|engine/core)/nightly-tests\.txt$")
CATALOG = "client/gradle/libs.versions.toml"
CATALOG_SECTIONS = ("versions", "libraries", "plugins", "bundles")
CATALOG_ACCESSOR_PREFIX = {"versions": "libs.versions.", "libraries": "libs.", "plugins": "libs.plugins.", "bundles": "libs.bundles."}


def text_users(root, by_file, pattern):
    """Classes that loaded a source whose text matches the pattern."""
    files = git(root, "grep", "--untracked", "-l", "-E", pattern, "--", "client/*.kt").splitlines()
    return {n for path in files for n in by_file.get(path, set())}


def core_read_users(root, by_file, path):
    """Core classes a changed path of the real server or its protocol data reaches: the classes that start the server (it is built from
    everything here but tests and testdata) and the classes that name the protocol directory of the path."""
    users = set() if path.startswith("protocol/tests/testdata/") else text_users(root, by_file, SERVER_STARTERS)
    parts = path.split("/")
    if parts[0] == "protocol" and len(parts) > 3:
        users |= text_users(root, by_file, re.escape("/".join(parts[:3])))
    return users


def listed_class_changes(root, base, path):
    """Simple class names on the lines a list file (nightly-tests.txt) added or removed since base."""
    names = set()
    for line in git(root, "diff", "-U0", "--no-renames", base, "--", path).splitlines():
        if line[:1] in "+-" and line[:3] not in ("+++", "---"):
            text = line[1:].strip()
            if text and not text.startswith("#"):
                names.add(text.split(".")[0].split("#")[0])
    return names


def resource_users(root, by_file, path):
    """Classes that loaded a source naming the directory below the source set root or the file name of a test resource."""
    relative = re.sub(r"^client/[\w/-]+?/src/\w+/", "", path)
    directory = os.path.dirname(relative)
    tokens = [os.path.basename(path)] + ([directory] if directory and directory != "resources" else [])
    users = set()
    for token in tokens:
        users |= text_users(root, by_file, re.escape(token))
    return users


def build_users(by_file, path):
    """Classes that loaded a file of the module a module build file belongs to, None for a build file that reaches every module."""
    module = module_dir_of(path)
    if not module:
        return None
    return {n for f, ns in by_file.items() if module_dir_of(f) == module for n in ns}


def version_ref(entry):
    version = entry.get("version") if isinstance(entry, dict) else None
    return version.get("ref") if isinstance(version, dict) else None


def changed_catalog_entries(old, new):
    """(section, alias) of the catalog entries that differ, with the libraries and plugins of a changed version and the bundles of a changed library."""
    def table(catalog, section):
        return catalog.get(section, {})

    changed = {(section, alias) for section in CATALOG_SECTIONS for alias in table(old, section).keys() | table(new, section).keys()
               if table(old, section).get(alias) != table(new, section).get(alias)}
    versions = {alias for section, alias in changed if section == "versions"}
    for catalog in (old, new):
        for section in ("libraries", "plugins"):
            changed |= {(section, alias) for alias, entry in table(catalog, section).items() if version_ref(entry) in versions}
    libraries = {alias for section, alias in changed if section == "libraries"}
    for catalog in (old, new):
        changed |= {("bundles", alias) for alias, members in table(catalog, "bundles").items() if libraries & set(members)}
    return changed


def catalog_accessor(section, alias):
    return CATALOG_ACCESSOR_PREFIX[section] + re.sub(r"[-_]", ".", alias)


def catalog_users(root, base, by_file):
    """(classes, None) that loaded a file of a module whose build script reads a changed catalog entry, or of a module built on it;
    (None, reason) when a script of every module or the build logic reads one, or the catalog does not parse."""
    try:
        old = tomllib.loads(git(root, "show", f"{base}:{CATALOG}"))
        new = tomllib.loads(_read(root, CATALOG))
    except tomllib.TOMLDecodeError:
        return None, f"{CATALOG} does not parse"
    changed = changed_catalog_entries(old, new)
    if not changed:
        return set(), None
    accessors = "|".join(re.escape(catalog_accessor(*entry)) for entry in sorted(changed))
    by_name = "|".join(re.escape(alias) for _, alias in sorted(changed))
    if git(root, "grep", "--untracked", "-l", "-E", f'"({by_name})"', "--", "client/build-logic").strip():
        return None, f"the build logic reads a changed entry of {CATALOG}"
    modules = set()
    for script in git(root, "grep", "--untracked", "-l", "-E", rf"({accessors})\b", "--", "client/*.gradle.kts").splitlines():
        module = module_dir_of(script)
        if build_users(by_file, script) is None or module not in DIRECT_DEPS:
            return None, f"{script} reads a changed entry of {CATALOG}"
        modules |= {module} | dependents(module)
    return {n for f, ns in by_file.items() if module_dir_of(f) in modules for n in ns}, None


class Plan:
    """Outcome of select(): reason is set when the whole suite runs."""

    def __init__(self, suite="ui"):
        self.task = MAP_TASKS[suite]
        self.reason = None
        self.classes = set()
        self.patterns = []
        self.new_tests = 0
        self.total = 0
        self.share = 0.0
        self.info = ""
        self.skip = False
        self.budget = None
        self.seconds = 0.0
        self.left = 0
        self.left_seconds = 0.0
        self.widened = None
        self.postsubmit = []
        self.from_store = 0

    def message(self):
        if self.reason:
            return f"tools/test/verify: impact runs all {self.task} classes: {self.reason}{self.info}"
        if self.skip and self.postsubmit:
            return (f"tools/test/verify: impact selected {len(self.classes)} of {self.total} {self.task} classes, {self.seconds:.0f} s over the budget "
                    f"of {self.budget:.0f} s, left to the landing queue{self.info}")
        if self.skip:
            return f"tools/test/verify: impact selected 0 of {self.total} {self.task} classes, the task is left out{self.stored()}{self.info}"
        budget = f", {self.seconds:.0f} s of {self.budget:.0f} s" if self.budget is not None else ""
        left = f", {self.left} classes and {self.left_seconds:.0f} s left to the master loop" if self.left else ""
        widened = f", every class a candidate: {self.widened}" if self.widened else ""
        return (f"tools/test/verify: impact selected {len(self.classes) + self.new_tests} of {self.total} "
                f"{self.task} classes ({self.share:.0%} of time{budget}){left}{widened}{self.stored()}{self.info}")

    def stored(self):
        return f", {self.from_store} green from store" if self.from_store else ""

    def postsubmit_line(self):
        names = self.postsubmit[:POSTSUBMIT_NAMES]
        more = f" and {len(self.postsubmit) - len(names)} more" if len(self.postsubmit) > len(names) else ""
        return f"{', '.join(names)}{more}"


def age_text(seconds):
    seconds = max(0, int(seconds))
    if seconds < 3600:
        return f"{seconds // 60}m"
    return f"{seconds // 3600}h" if seconds < 86400 else f"{seconds // 86400}d"


def load_map(map_dir, root, suite="ui"):
    """(map, None) of the newest map whose commit is an ancestor of HEAD, else (None, reason)."""
    stale = []
    for path in map_files(map_dir, suite):
        try:
            with open(path) as handle:
                data = json.load(handle)
            data["commit"], data["classes"]
        except (OSError, ValueError, KeyError):
            continue
        if git_ok(root, "merge-base", "--is-ancestor", data["commit"], "HEAD"):
            return data, None
        stale.append(data["commit"][:7])
    if stale:
        return None, f"no map commit is an ancestor of HEAD ({', '.join(stale)})"
    return None, "no map (tools/test/verify --record-impact writes it)"


def select(map_dir, root, slow_skip=False, keep=(), max_share=MAX_SHARE, now=None, suite="ui", budget=LANDING_SECONDS, stamps=None,
           costs=None, class_seconds_cap=PRESUBMIT_CLASS_SECONDS, store=None, base=None):
    plan = Plan(suite)
    now = now or time.time()
    data, plan.reason = load_map(map_dir, root, suite)
    if not data:
        return plan
    commit, classes = data["commit"], data["classes"]
    plan.total = len(classes)
    plan.info = f", map {commit[:7]} {age_text(now - data.get('recorded', 0))}"
    snapshots = suite == "desktopApp"
    core = suite == "core"
    test_sets = SNAPSHOT_TEST_SETS if snapshots else CORE_TEST_SETS if core else UI_TEST_SETS
    cp_modules = CP_MODULES | {"desktopApp", "core"} if snapshots else CORE_CP_MODULES if core else CP_MODULES
    cp_sets = CP_SETS | {"testFixtures"} if core else CP_SETS
    ignored_modules = IGNORED_MODULES - {"desktopApp"} if snapshots else IGNORED_MODULES
    scanners = set() if snapshots or core else SCANNERS
    base = base or change_base(root, commit)
    changed = changes_since(root, base, with_head=True)
    by_file = defaultdict(set)
    for name, entry in classes.items():
        for path in entry["files"]:
            by_file[path].add(name)
    mapped_sets = {source_of(f) for f in by_file} - {None}
    selected, extra = set(), []

    def users_of(path):
        return by_file.get(path, set())

    def res_users(path):
        return {n for d, ns in by_file.items() if d.endswith("/") and path.startswith(d) for n in ns}

    def force(reason):
        plan.reason = reason
        return plan

    def cannot_judge(reason):
        if snapshots:
            return force(reason)
        plan.widened = plan.widened or reason
        return None

    def directory_users(path):
        directory = os.path.dirname(path) + "/"
        return {n for f, ns in by_file.items() if os.path.dirname(f) + "/" == directory and f != path for n in ns}

    const_names, unreached = set(), False
    for path in sorted(changed):
        status = changed[path]
        if path.startswith("protocol/protobuf/proto/"):
            if snapshots:
                return force(f"wire schema {path}")
            selected |= text_users(root, by_file, PROTO_READERS)
            continue
        if core and path.startswith(CORE_READS):
            if IGNORED_NAMES.search(path) or path.endswith("_test.go"):
                continue
            users = core_read_users(root, by_file, path)
            if not users:
                return force(f"{path} is read by the real server and the scenarios, and no class names it")
            selected |= users
            continue
        if path.startswith("protocol/tests/cases/"):
            selected |= {n for f, ns in by_file.items() if os.path.basename(f) == "TileRules.kt" for n in ns}
            continue
        if path in NO_TEST_READS or (not snapshots and DETEKT_BASELINE.match(path)):
            continue
        if path.startswith(OUTSIDE) or IGNORED_NAMES.search(path):
            continue
        if path.startswith(NATIVE_DIR) and not snapshots:
            if core and path.startswith(NATIVE_CARGO_TESTS):
                unreached = True
            elif core:
                if users := text_users(root, by_file, MLS_BINDING_USERS):
                    selected |= users
                else:
                    cannot_judge(f"{path} builds the MLS binding and no class names its package")
            continue
        if path.startswith("app/"):
            if snapshots:
                return force(f"old layout path {path}")
            cannot_judge(f"old layout path {path}")
            continue
        if not path.startswith("client/"):
            if is_build_file(path):
                if snapshots:
                    return force(f"build file {path}")
                cannot_judge(f"build file {path}")
            continue
        module = module_dir_of(path) or ""
        if path.endswith(SCANNED_EXT):
            selected |= {n for n in classes if simple_outer(n) in scanners}
        if module in ignored_modules or path.startswith(IGNORED_PATHS):
            continue
        if is_build_file(path):
            if snapshots:
                return force(f"build file {path}")
            if path == CATALOG:
                users, reason = catalog_users(root, base, by_file)
                if users is None:
                    cannot_judge(reason)
                else:
                    selected |= users
                    unreached = unreached or not users
                continue
            users = build_users(by_file, path)
            if users is None or len(users) == len(classes):
                cannot_judge(f"build file {path}")
            else:
                selected |= users
                unreached = unreached or (core and not users and module in DIRECT_DEPS and module not in cp_modules)
            continue
        if not snapshots and NIGHTLY_LIST.match(path):
            if module_dir_of(path) == ("core" if core else "screens"):
                named = listed_class_changes(root, base, path)
                selected |= {n for n in classes if simple_outer(n) in named}
            continue
        if snapshots and path == MANIFEST:
            selected |= manifest_classes(root, base, classes)
            continue
        values = VALUES_XML.match(path)
        if values and module in cp_modules:
            keys = changed_string_keys(root, base, path)
            users = None if keys is None else string_users(root, by_file, keys)
            if values.group(1):
                rendering = locale_classes(root, classes, test_sets, values.group(1))
                selected |= rendering if users is None else rendering & users
                continue
            if users is not None:
                selected |= users
                continue
        found = source_of(path)
        if not found:
            if cannot_judge(f"{path} is outside the source sets"):
                return plan
            continue
        module, source_set = found
        if snapshots and module in cp_modules:
            if "/theme/" in path or os.path.basename(path) in {"Theme.kt", "Colors.kt", "Typography.kt"}:
                return force(f"theme {path}")
            if any(part in path.split("/") for part in ("composeResources", "resources", "fonts")):
                return force(f"resource {path}")
        if "/composeResources/" in path:
            selected |= res_users(path)
            continue
        if (module, source_set) == ("screens", "jvmTest") and "/resources/" in path:
            if not snapshots and (readers := resource_users(root, by_file, path)):
                selected |= readers
            elif cannot_judge(f"test resource {path}"):
                return plan
            continue
        on_classpath = (source_set in cp_sets or (module, source_set) in test_sets) and module in cp_modules
        if not on_classpath and (module, source_set) not in mapped_sets:
            unreached = unreached or (core and module in DIRECT_DEPS and module not in cp_modules)
            continue
        if not path.endswith(SOURCE_EXT):
            if not snapshots and (readers := resource_users(root, by_file, path)):
                selected |= readers
            elif cannot_judge(f"{path} is not a source or a resource"):
                return plan
            continue
        is_test = (module, source_set) in test_sets
        if is_test and status != "D":
            extra += parsed_test_patterns(root, path)
        own_class = {n for n in classes if simple_outer(n) == os.path.basename(path)[:-3]}
        hit = own_class if snapshots and is_test and path.endswith("Test.kt") else users_of(path)
        if not hit and not is_test and status != "D" and not git_ok(root, "cat-file", "-e", f"{commit}:{path}"):
            hit = directory_users(path)
        selected |= hit
        unreached = unreached or (not hit and not is_test and status == "M" and git_ok(root, "cat-file", "-e", f"{commit}:{path}"))
        unparsed = False
        if path.endswith(".kt"):
            texts = git(root, "show", f"{base}:{path}") + "\n" + _read(root, path)
            names, unparsed = compiled_in_names(texts)
            const_names |= names
        if not hit and unparsed and status == "M" and not is_test and git_ok(root, "cat-file", "-e", f"{commit}:{path}"):
            if cannot_judge(f"{path} is loaded by no test and declares inline or typealias code whose name did not parse"):
                return plan
    if const_names:
        selected |= const_users(root, by_file, expand_consts(root, const_names))
    selected |= {n for n, entry in classes.items() if entry.get("failed")}
    if not selected:
        selected |= {n for n in classes if simple_outer(n) in scanners}
    if plan.widened:
        selected |= set(classes)
    skip = slow_whole_classes(root, keep, suite) if slow_skip and not snapshots else set()
    selected = {n for n in selected if simple_outer(n) not in skip and not _deleted_test(root, classes[n]["files"], n, test_sets)}
    if store and suite == "ui":
        _, found = store_answers(map_dir, root, store, names=selected, now=now)
        greens = {n for n, result in found.items() if result["result"] == "pass"}
        plan.from_store = len(greens)
        selected -= greens
    total_seconds = sum(e["seconds"] for e in classes.values()) or 1.0
    if snapshots and (seconds := sum(classes[n]["seconds"] for n in selected)) > budget:
        plan.postsubmit, plan.skip, plan.seconds, plan.budget, plan.classes = sorted(simple_outer(n) for n in selected), True, seconds, budget, selected
        return plan
    if not snapshots:
        touched = {n for n in selected if set(own_test_files(n, classes[n]["files"], test_sets)) & changed.keys()}
        guards = {n for n in selected if simple_outer(n) in scanners}
        seconds = class_seconds(classes, costs, now, suite)
        heavy = {n for n in selected - touched - guards if seconds[n] > class_seconds_cap}
        plan.postsubmit = sorted(simple_outer(n) for n in heavy)
        packages = {package_dir(p) for p in changed if source_of(p) and source_of(p) not in test_sets} - {None}
        near = {n for n in selected if {package_dir(f) for f in own_test_files(n, classes[n]["files"], test_sets)} & packages}
        kept = within_budget(selected - heavy, touched | guards, seconds, failure_counts(stamps, now, suite), classes, budget, near) \
            or {n for n in classes if simple_outer(n) in scanners}
        plan.budget, plan.seconds = budget, sum(seconds[n] for n in kept)
        plan.left, plan.left_seconds = len(selected - kept), sum(seconds[n] for n in selected - kept)
        selected = kept
    plan.share = sum(classes[n]["seconds"] for n in selected) / total_seconds
    plan.classes = selected
    plan.patterns = sorted(selected) + sorted(dict.fromkeys(p for p in extra if p not in selected))
    plan.new_tests = len({p for p in extra if not p.endswith("$*")} - selected)
    if not plan.patterns:
        if snapshots:
            plan.skip = True
            return plan
        if plan.from_store or unreached:
            plan.skip = True
            return plan
        return force("nothing to select")
    if snapshots and plan.share > max_share:
        return force(f"the selection is {plan.share:.0%} of the map time, over {max_share:.0%}")
    return plan


def own_test_files(name, files, test_sets=UI_TEST_SETS):
    return [f for f in files if os.path.basename(f) == simple_outer(name) + ".kt" and source_of(f) in test_sets]


def history_start(now):
    return time.strftime("%Y%m%dT%H%M%SZ", time.gmtime(now - HISTORY_DAYS * 86400))


def cost_class_rows(lines):
    """(fields, seconds) of the class rows of costs.tsv that are real test time: not outcome "asleep", not over the ceiling, and not longer
    than the wall seconds of the run row of their own stamp (a machine sleep is charged to the classes it ran through)."""
    rows = [line.rstrip("\n").split("\t") for line in lines]
    wall = {}
    for row in rows:
        if len(row) in (6, 7) and row[2] == "run":
            try:
                wall[row[1]] = float(row[5])
            except ValueError:
                pass
    for row in rows:
        if len(row) not in (6, 7) or row[2] != "class" or row[6:] == [ASLEEP]:
            continue
        try:
            seconds = float(row[5])
        except ValueError:
            continue
        if seconds <= COST_CLASS_CEILING_SECONDS and seconds <= wall.get(row[1], float("inf")) + COST_WALL_SLACK_SECONDS:
            yield row, seconds


def class_seconds(classes, costs, now, suite="ui"):
    """fqcn -> the median of its passed rows of the suite's task in costs over HISTORY_DAYS, else its map seconds."""
    recorded = defaultdict(list)
    start = time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime(now - HISTORY_DAYS * 86400))
    try:
        with open(costs or os.devnull) as handle:
            for row, seconds in cost_class_rows(handle):
                if build_digest.canonical_task(row[3]) == MAP_TASKS[suite] and row[0][:19] >= start and row[6:] in ([], ["pass"]):
                    recorded[SUITE_NAME.sub("", row[4])].append(seconds)
    except OSError:
        pass
    out = {}
    for name, entry in classes.items():
        rows = sorted(recorded.get(simple_outer(name), ()))
        out[name] = rows[len(rows) // 2] if rows else entry["seconds"]
    return out


def failure_counts(stamps, now, suite="ui"):
    """Simple class name -> the stamp logs of the last HISTORY_DAYS in which it failed in the suite's task."""
    counts = defaultdict(int)
    if not stamps or not os.path.isdir(stamps):
        return counts
    start = history_start(now)
    cache_path = os.path.join(stamps, FAILURE_CACHE if suite == "ui" else f"failure-classes-{suite}.cache")
    try:
        with open(cache_path) as handle:
            cached = json.load(handle)
    except (OSError, ValueError):
        cached = {}
    fresh = {}
    for entry in sorted(os.listdir(stamps)):
        stamp_time = STAMP_TIME.match(entry)
        if not entry.endswith(".log") or not stamp_time or stamp_time.group(1) < start:
            continue
        path = os.path.join(stamps, entry)
        size = os.path.getsize(path)
        hit = cached.get(entry)
        if hit and hit["size"] == size:
            fresh[entry] = hit
            continue
        with open(path, errors="replace") as handle:
            text = handle.read()
        real = build_digest.failures(text)[0] if TEST_FAILED.search(text) else []
        names = sorted({f.name.split(" > ")[0].split("$")[0] for f in real if f.kind == "test" and build_digest.canonical_task(f.task) in ("", MAP_TASKS[suite])})
        fresh[entry] = {"size": size, "failed": names}
    if fresh != cached:
        try:
            tmp = f"{cache_path}.{os.getpid()}"
            with open(tmp, "w") as handle:
                json.dump(fresh, handle)
            os.replace(tmp, cache_path)
        except OSError:
            pass
    for hit in fresh.values():
        for name in hit["failed"]:
            counts[name] += 1
    return counts


def package_dir(path):
    """The package directory of a Kotlin or Java source under <module dir>/src/<set>/kotlin|java/, None for any other path."""
    found = re.match(r"^client/[\w/-]+?/src/\w+/(?:kotlin|java)/(.+)/[^/]+$", path)
    return found.group(1) if found else None


def within_budget(selected, kept, seconds, failures, classes, budget, near=frozenset()):
    """kept, then the classes whose test sits in the package of a changed source (near), then the rest, each group by failures per
    test second, ties by fewer loaded files, each one taken while it fits the budget."""
    kept = set(kept)
    room = budget - sum(seconds[n] for n in kept)
    ranked = sorted(selected - kept, key=lambda n: (n not in near, -failures.get(simple_outer(n), 0) / max(seconds[n], 0.1),
                                                    len(classes[n]["files"]), n))
    for name in ranked:
        if seconds[name] <= room:
            kept.add(name)
            room -= seconds[name]
    return kept


def _read(root, path):
    try:
        with open(os.path.join(root, path), errors="replace") as handle:
            return handle.read()
    except OSError:
        return ""


def _deleted_test(root, files, name, test_sets=UI_TEST_SETS):
    own = own_test_files(name, files, test_sets)
    return bool(own) and not any(os.path.exists(os.path.join(root, f)) for f in own)


def string_entries(text):
    if not text.strip():
        return {}
    entries = {}
    for element in ET.fromstring(text):
        if element.get("name"):
            element.tail = None
            entries[element.get("name")] = ET.tostring(element)
    return entries


def changed_string_keys(root, commit, path):
    """Names of the strings, plurals and arrays a values xml added, removed or changed since commit; None when unreadable."""
    try:
        before, after = string_entries(git(root, "show", f"{commit}:{path}")), string_entries(_read(root, path))
    except ET.ParseError:
        return None
    return {k for k in before.keys() | after.keys() if before.get(k) != after.get(k)}


def string_users(root, by_file, keys):
    """Tests that loaded a file naming one of the keys through Res, or reading all strings of a module."""
    pattern = re.compile(STRING_REF.format(keys="|".join(re.escape(k) for k in sorted(keys)) or "(?!)"))
    files = git(root, "grep", "--untracked", "-l", "-E", r"\.(string|plurals|array)\.|Resources", "--", "client/*.kt").splitlines()
    return {n for path in files if pattern.search(_read(root, path)) for n in by_file.get(path, set())}


def locale_classes(root, classes, test_sets, language):
    """Classes whose own test source names the language tag, the only ones that render a values-<language> file."""
    tag = re.compile(r'"' + re.escape(language) + r'(?:[-_][A-Za-z]+)?"')
    out = set()
    for name, entry in classes.items():
        own = own_test_files(name, entry["files"], test_sets)
        if any(tag.search(_read(root, f)) for f in own):
            out.add(name)
    return out


def manifest_classes(root, commit, classes):
    """Classes whose golden entries the manifest diff added, removed or changed; an image directory is not always a class name."""
    groups = snapshot_store.class_groups(root)
    changed = set()
    for directory in MANIFEST_ENTRY.findall(git(root, "diff", "-U0", commit, "--", MANIFEST)):
        changed |= groups.get(directory, set()) | {directory}
    return {n for n in classes if simple_outer(n) in changed}


def files_naming(root, names):
    pattern = "|".join(re.escape(n) for n in sorted(names))
    return git(root, "grep", "--untracked", "-l", "-w", "-E", pattern, "--", "client/*.kt").splitlines()


def without_generics(text):
    depth, out = 0, []
    for char in text:
        depth += char == "<"
        if not depth:
            out.append(char)
        depth -= char == ">" and depth > 0
    return "".join(out)


def compiled_in_names(text):
    """Names of the const, inline and typealias declarations a user outside the file can see, and whether one did not parse."""
    names, unparsed = set(CONST_VAL.findall(text)), False
    for modifiers, rest in INLINE_DECL.findall(text):
        if "private" in modifiers.split():
            continue
        head = re.split(r"[(:={]", without_generics(rest), maxsplit=1)[0].strip()
        name = re.split(r"[.\s]+", head)[-1]
        if re.fullmatch(r"\w+", name):
            names.add(name)
        else:
            unparsed = True
    return names, unparsed


def derived_consts(text, names):
    """Consts of a source whose initializer names one of names."""
    lines, found = text.splitlines(), set()
    word = re.compile(r"\b(?:" + "|".join(re.escape(n) for n in names) + r")\b")
    for match in CONST_DECL.finditer(text):
        initializer = match.group(2).strip()
        row = text.count("\n", 0, match.start())
        while (not initializer or CONTINUES.search(initializer)) and row + 1 < len(lines):
            row += 1
            initializer += " " + lines[row].strip()
        if word.search(initializer):
            found.add(match.group(1))
    return found


def expand_consts(root, names):
    """names plus the consts computed from them, transitively: the compiler inlines each level into its own users."""
    names = set(names)
    while True:
        grown = {c for path in files_naming(root, names) for c in derived_consts(_read(root, path), names)} - names
        if not grown:
            return names
        names |= grown


def const_users(root, by_file, names):
    """Tests that loaded a file naming one of the consts: the compiler inlines them, so the user never loads the owner."""
    out = set()
    for path in files_naming(root, names):
        out |= by_file.get(path, set())
    return out


class NoKey(Exception):
    pass


def tree_hash(root):
    """The tree of HEAD plus every uncommitted and untracked file, through a copy of the index (tools/build/gradle tree_hash)."""
    index = git(root, "rev-parse", "--path-format=absolute", "--git-path", "index").strip()
    with tempfile.TemporaryDirectory() as tmp:
        copy = os.path.join(tmp, "index")
        if os.path.exists(index):
            with open(index, "rb") as src, open(copy, "wb") as dst:
                dst.write(src.read())
        env = {**os.environ, "GIT_INDEX_FILE": copy}
        added = subprocess.run(["git", "-C", root, "add", "-A"], env=env, capture_output=True)
        out = subprocess.run(["git", "-C", root, "write-tree"], env=env, capture_output=True, text=True)
    return out.stdout.strip() if added.returncode == 0 and out.returncode == 0 else None


def is_test_file(path):
    found = source_of(path)
    return found in UI_TEST_SETS


def reads_tree(text):
    """Whether a test source names repo paths or the checkout root: what it reads there is no input of the map."""
    if TREE_API.search(text):
        return True
    return any(not re.sub(r"^(?:\.\./)+", "", p).startswith(NOT_TREE_INPUTS) for p in TREE_PATH.findall(text))


def env_input(path):
    if path in NO_TEST_READS or path.startswith(NATIVE_DIR):
        return False
    if path.startswith(ENV_INPUTS) or is_build_file(path):
        return True
    if not path.startswith("client/") or source_of(path) or path.endswith(".md"):
        return False
    parts = path.split("/")
    return module_dir_of(path) not in IGNORED_MODULES and not path.startswith(IGNORED_PATHS)


class KeyContext:
    """The inputs of class keys at the working tree of root against the map commit."""

    def __init__(self, root, data, now=None):
        self.root, self.commit, self.classes = root, data["commit"], data["classes"]
        self.day = time.strftime("%Y-%m-%d", time.gmtime(now or time.time()))
        listed = git(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard").split("\0")
        self.stats = {}
        for path in listed:
            try:
                found = os.stat(os.path.join(root, path)) if path else None
            except OSError:
                continue
            if found and stat.S_ISREG(found.st_mode):
                self.stats[path] = [found.st_mtime_ns, found.st_ctime_ns, found.st_size, found.st_ino]
        self.paths = sorted(self.stats)
        self.index_path = git(root, "rev-parse", "--path-format=absolute", "--git-path", INDEX_FILE).strip()
        (self.index, indexed_decls), self.index_dirty = self.load_index(), False
        self.digests, self.texts, self.refs_of, self.records = {}, {}, {}, {}
        self.package, self.packages, self.decls, self.inlined = {}, defaultdict(set), defaultdict(set), set()
        declared = hashlib.sha256()
        for path in self.paths:
            if path.startswith("client/") and path.endswith(SOURCE_EXT):
                record = self.record(path)
                if record is None:
                    continue
                self.package[path] = record["package"]
                self.packages[record["package"]].add(path)
                if record["inlined"]:
                    self.inlined.add(path)
                for name in record["names"]:
                    self.decls[(record["package"], name)].add(path)
                declared.update(f"{path} {record['package']} {' '.join(record['names'])}\n".encode())
        self.decls_digest = declared.hexdigest()
        if self.decls_digest != indexed_decls:
            for cached in self.index.values():
                cached.pop("refs", None)
            self.index_dirty = True
        self.changed = changes_since(root, self.commit)
        self.env = self.files_digest(p for p in self.paths if env_input(p))
        self.save_index()
        self._loose = self._tree = None

    def load_index(self):
        try:
            with open(self.index_path) as handle:
                data = json.load(handle)
            return (data["files"], data["decls"]) if data.get("version") == INDEX_VERSION else ({}, None)
        except (OSError, ValueError, KeyError, AttributeError):
            return {}, None

    def save_index(self):
        if not self.index_dirty:
            return
        settled = time.time_ns() - RACY_SECONDS * 10**9
        files = {p: e for p, e in self.index.items() if p in self.stats and e["stat"][0] < settled and e["stat"][1] < settled}
        try:
            handle, tmp = tempfile.mkstemp(dir=os.path.dirname(self.index_path), suffix=".tmp")
            with os.fdopen(handle, "w") as stream:
                json.dump({"version": INDEX_VERSION, "decls": self.decls_digest, "files": files}, stream)
            os.replace(tmp, self.index_path)
        except OSError:
            pass
        self.index_dirty = False

    def entry(self, path):
        """The index entry of a listed file, emptied when its stat moved."""
        cached = self.index.get(path)
        if cached is None or cached["stat"] != self.stats[path]:
            cached = self.index[path] = {"stat": self.stats[path]}
            self.index_dirty = True
        return cached

    def record(self, path):
        """package, top-level declared names, whether one is inlined, the identifiers and imports of a source."""
        if path in self.records:
            return self.records[path]
        cached = self.entry(path) if path in self.stats else {}
        if "package" not in cached:
            text = self.text(path)
            if text is None:
                self.records[path] = None
                return None
            package = PACKAGE.search(text)
            names, inlined = set(), False
            for modifiers, kind, header in TOP_DECL.findall(text):
                if "private" in modifiers.split():
                    continue
                inlined = inlined or kind == "typealias" or "const" in modifiers.split()
                names.update(IDENT.findall(header))
            cached.update(package=package.group(1) if package else "", names=sorted(names), inlined=inlined,
                          idents=" ".join(sorted(set(IDENT.findall(text)))), imports=IMPORT.findall(text))
            self.index_dirty = self.index_dirty or path in self.stats
        self.records[path] = cached
        return cached

    def text(self, path):
        if path not in self.texts:
            try:
                with open(os.path.join(self.root, path), errors="replace") as handle:
                    self.texts[path] = handle.read()
            except FileNotFoundError:
                self.texts[path] = None
            except OSError as error:
                raise NoKey(f"{path} is unreadable: {error}") from error
        return self.texts[path]

    def digest(self, path):
        if path not in self.digests and path in self.stats and "digest" in self.entry(path):
            self.digests[path] = self.entry(path)["digest"]
        if path not in self.digests:
            try:
                with open(os.path.join(self.root, path), "rb") as handle:
                    self.digests[path] = hashlib.sha256(handle.read()).hexdigest()
            except FileNotFoundError:
                self.digests[path] = "-"
            except OSError as error:
                raise NoKey(f"{path} is unreadable: {error}") from error
            if path in self.stats:
                self.entry(path)["digest"] = self.digests[path]
                self.index_dirty = True
        return self.digests[path]

    def files_digest(self, paths):
        h = hashlib.sha256()
        for path in sorted(paths):
            h.update(f"{path} {self.digest(path)}\n".encode())
        return h.hexdigest()

    def refs(self, path):
        """Files with a top-level declaration of a name the source uses (an overload, a const or typealias the compiler copies in):
        its package, its imports (every prefix may be the package), wildcard packages."""
        if path not in self.refs_of:
            record, found = self.record(path), set()
            if record is not None and "refs" in record:
                found = set(record["refs"])
            elif record is not None:
                package = self.package.get(path, "")
                for name in record["idents"].split():
                    found |= self.decls.get((package, name), set())
                for imported, star in record["imports"]:
                    parts = imported.replace("`", "").split(".")
                    if star:
                        found |= self.packages.get(".".join(parts), set())
                    for i in range(1, len(parts)):
                        for name in parts[i:]:
                            found |= self.decls.get((".".join(parts[:i]), name), set())
                if path in self.package:
                    record["refs"] = sorted(found)
                    self.index_dirty = True
            self.refs_of[path] = found
        return self.refs_of[path]

    def flag(self, path, name, test):
        record = self.record(path)
        if record is None:
            return False
        if name not in record:
            record[name] = bool(test(self.text(path) or ""))
            self.index_dirty = self.index_dirty or path in self.stats
        return record[name]

    def inputs(self, name):
        entry = self.classes.get(name)
        if not entry or not entry.get("files"):
            raise NoKey(f"{name} has no map entry")
        files, dirs = set(), set()
        for path in entry["files"]:
            if path.endswith("/"):
                dirs.add(path)
                files |= {p for p in self.paths if p.startswith(path)}
            else:
                files.add(path)
        todo = [p for p in files if p.endswith(SOURCE_EXT)]
        seen = set(todo)
        while todo:
            for ref in self.refs(todo.pop()):
                files.add(ref)
                if ref in self.inlined and ref not in seen:
                    seen.add(ref)
                    todo.append(ref)
        return files, dirs

    def reach(self, sources):
        """Every source a name in sources leads to, transitively: what a class may load once its recorded files moved."""
        found = set(sources)
        todo = list(found)
        while todo:
            for ref in self.refs(todo.pop()):
                if ref not in found:
                    found.add(ref)
                    todo.append(ref)
        return found

    def loose_drift(self):
        """The changed files since the map that no name leads to: resources, schemas, other languages."""
        if self._loose is None:
            self._loose = self.files_digest(p for p in self.changed if p.startswith(DRIFT_ROOTS) and not p.endswith(SOURCE_EXT)
                                            and p not in NO_TEST_READS)
        return self._loose

    def tree(self):
        if self._tree is None:
            self._tree = tree_hash(self.root)
            if not self._tree:
                raise NoKey("the tree hash failed")
        return self._tree

    def key(self, name):
        """sha256 of the inputs of a test class, NoKey when one of them cannot be judged."""
        files, dirs = self.inputs(name)
        h = hashlib.sha256(f"{KEY_VERSION} {STORE_TASK} {name}\nenv {self.env}\n".encode())
        h.update(self.files_digest(files).encode())
        if any(p in self.changed for p in files) or any(p.startswith(d) for p in self.changed for d in dirs):
            reached = self.reach(p for p in files if p.endswith(SOURCE_EXT)) - files
            h.update(f"\nreach {self.files_digest(reached)}\nloose {self.loose_drift()}".encode())
        tests = [p for p in self.classes[name]["files"] if is_test_file(p)]
        # A map older than a rename names files that are gone, and nothing leads from them to what the class loads now.
        moved = any(self.digest(p) == "-" for p in files)
        if moved or simple_outer(name) in SCANNERS or any(self.flag(p, "tree", reads_tree) for p in tests):
            h.update(f"\ntree {self.tree()}".encode())
        if any(self.flag(p, "clock", READS_CLOCK.search) for p in tests):
            h.update(f"\nday {self.day}".encode())
        return h.hexdigest()

    def keys(self, names):
        out = {}
        for name in names:
            try:
                out[name] = self.key(name)
            except NoKey:
                continue
        self.save_index()
        return out


def store_dir(store):
    return os.path.join(store, STORE_DIR)


def store_record(store, name, key):
    try:
        with open(os.path.join(store_dir(store), name, key + ".json")) as handle:
            result = json.load(handle)
    except (OSError, ValueError):
        return None
    return result if isinstance(result, dict) else None


def store_lookup(store, keys):
    """class -> the stored verdict of its key; a partial record is none."""
    found = {}
    for name, key in keys.items():
        result = store_record(store, name, key)
        if result and result.get("result") in ("pass", "fail"):
            found[name] = result
    return found


def passed_methods(record):
    cases = (record or {}).get("cases")
    return {m for m, outcome in cases.items() if outcome == "pass"} if isinstance(cases, dict) else set()


def store_answers(map_dir, root, store, names=None, now=None):
    """(KeyContext or None, class -> stored result) for the classes of the newest usable map."""
    data, _ = load_map(map_dir, root)
    if not data:
        return None, {}
    ctx = KeyContext(root, data, now)
    return ctx, store_lookup(store, ctx.keys(sorted(names if names is not None else data["classes"])))


def prop_name(arg):
    return arg[2:].split("=", 1)[0].removeprefix("fresence.")


def args_storable(args, environ=None):
    """Whether a run with these tools/build/gradle arguments and environment gives each class the verdict its key stands for."""
    environ = os.environ if environ is None else environ
    if any(HARNESS_JVM_OPTIONS.sub("", environ.get(name, "")).strip() for name in TEST_JVM_ENV) or any(k.startswith(("ORG_GRADLE_PROJECT_", "ORG_GRADLE_SYSTEM")) for k in environ):
        return False
    for arg in args:
        if arg.startswith(("-P", "-D")) and prop_name(arg) not in STORE_PROPS:
            return False
        if arg in ("-I", "-g") or arg.startswith(("--init-script", "--gradle-user-home", "--project-dir", "-p")):
            return False
    return True


def split_tasks(args):
    """(the --tests patterns of :screens:jvmTest or None when it is not a task, whether other tasks are named, the args without them)."""
    patterns, others, rest, task, i = None, False, [], None, 0
    while i < len(args):
        arg = args[i]
        if arg == "--tests" and i + 1 < len(args):
            if build_digest.is_store_task(task):
                patterns.append(args[i + 1])
            else:
                rest += args[i:i + 2]
            i += 2
            continue
        if arg.startswith("--tests="):
            if build_digest.is_store_task(task):
                patterns.append(arg[len("--tests="):])
            else:
                rest.append(arg)
        elif not arg.startswith("-") and (i == 0 or args[i - 1] not in ("-x", "--exclude-task")):
            task = arg
            if build_digest.is_store_task(arg):
                patterns = patterns if patterns is not None else []
            else:
                others = True
                rest.append(arg)
        else:
            rest.append(arg)
        i += 1
    return patterns, others, rest


def class_matches(pattern, name):
    """Whether a --tests pattern runs the whole class name (or its outer class): a method pattern matches no class."""
    rx = re.compile("".join(".*" if c == "*" else re.escape(c) for c in pattern))
    names = {name, name.split("$")[0]}
    if pattern[:1].isupper():
        names |= {n.rsplit(".", 1)[-1] for n in set(names)}
    return any(rx.fullmatch(n) for n in names)


def declared_tests(ctx):
    """Top-level classes of every test source set of the tree: a simple name -Dfresence.skipTests leaves out reaches all of them."""
    names = set()
    for path in ctx.paths:
        found = source_of(path)
        if found and ("test" in found[1].lower() or found[1] == "frameProbe") and path.endswith(SOURCE_EXT):
            text = ctx.text(path) or ""
            package = PACKAGE.search(text)
            prefix = package.group(1) + "." if package else ""
            names |= {prefix + n for n in TOP_CLASS.findall(text)}
    return names


def skippable(runs, found, classes, declared):
    """Simple names of runs that -Dfresence.skipTests may leave out: `*.N` and `*.N$*` reach classes with a stored result only."""
    by_simple = defaultdict(set)
    for name in set(classes) | declared:
        by_simple[name.rsplit(".", 1)[-1]].add(name)
    out = []
    for name in sorted(runs):
        simple = name.rsplit(".", 1)[-1]
        reached = by_simple[simple] | {n for s, ns in by_simple.items() if s.startswith(simple + "$") for n in ns}
        if reached <= set(found):
            out.append(simple)
    return out


def without_patterns(args, dropped, drop_task):
    out, task, i = [], None, 0
    while i < len(args):
        arg = args[i]
        if build_digest.is_store_task(task) and arg == "--tests" and i + 1 < len(args):
            if not drop_task and args[i + 1] not in dropped:
                out += args[i:i + 2]
            i += 2
            continue
        if build_digest.is_store_task(task) and arg.startswith("--tests="):
            if not drop_task and arg[len("--tests="):] not in dropped:
                out.append(arg)
            i += 1
            continue
        if not arg.startswith("-") and (i == 0 or args[i - 1] not in ("-x", "--exclude-task")):
            task = arg
            if build_digest.is_store_task(arg) and drop_task:
                i += 1
                continue
        out.append(arg)
        i += 1
    return out


def skipped_class_names(args):
    """Whole classes the run already leaves out through -Dfresence.skipTests; a Class#method unit leaves out one method only."""
    return {n for a in args if a.startswith("-Dfresence.skipTests=") for n in a.split("=", 1)[1].split(",") if n and "#" not in n}


def with_skips(args, names):
    prior = [a for a in args if a.startswith("-Dfresence.skipTests=")]
    merged = [n for a in prior for n in a.split("=", 1)[1].split(",") if n] + names
    return [a for a in args if a not in prior] + ["-Dfresence.skipTests=" + ",".join(dict.fromkeys(merged))]


def stale_map_note(map_dir, root, now=None):
    data, _ = load_map(map_dir, root)
    if not data:
        return None
    drifted = sum(p.startswith(DRIFT_ROOTS) for p in changes_since(root, data["commit"]))
    if drifted < STALE_MAP_FILES:
        return None
    hours = ((now or time.time()) - data["recorded"]) / 3600
    return (f"tools/build/gradle: result store reuse is coarse: map {data['commit'][:7]} is {hours:.0f} h old and {drifted} files changed since, "
            "a class whose input changed is keyed on every source its names reach until tools/test/verify --record-impact writes a fresh map")


def in_part(task, name):
    if task == build_digest.UI_REST_TASK:
        return not any(in_part(part, name) for part in build_digest.UI_PART_PATTERNS)
    return any(class_matches(p, name) for p in build_digest.UI_PART_PATTERNS[task])


def store_scope(args):
    """(--tests patterns, predicate of the classes the run reaches) of a run of :screens:jvmTest tasks, None when there is none or the run
    mixes several of them with --tests filters. A part reaches its own classes, the whole task and the umbrella every class."""
    patterns, _, _ = split_tasks(args)
    named = [a for i, a in enumerate(args) if build_digest.is_store_task(a) and (i == 0 or args[i - 1] not in ("-x", "--exclude-task"))]
    if patterns is None or (len(named) > 1 and patterns):
        return None
    parts = [t for t in named if t in build_digest.UI_PART_TASKS]
    if len(parts) < len(named):
        return patterns, lambda name: True
    return patterns, lambda name: any(in_part(t, name) for t in parts)


def answer(map_dir, root, store, args, now=None, environ=None):
    """(new args, red lines, note) of a tools/build/gradle run: classes with a stored result for their key do not run."""
    scope = store_scope(args)
    if scope is None or not args_storable(args, environ):
        return args, [], None
    patterns, reaches = scope
    data, _ = load_map(map_dir, root)
    if not data:
        return args, [], None
    names = {n for n in data["classes"] if reaches(n)}
    if patterns:
        outers = {simple_outer(n) for n in names if any(class_matches(p, n) for p in patterns)}
        names = {n for n in names if simple_outer(n) in outers}
    left_out = skipped_class_names(args)
    names = {n for n in names if n not in left_out and simple_outer(n) not in left_out}
    ctx = KeyContext(root, data, now)
    keys = ctx.keys(sorted(names))
    found = store_lookup(store, keys)
    if not found and not any((store_record(store, n, k) or {}).get("result") == "partial" for n, k in keys.items()):
        return args, [], None
    declared = declared_tests(ctx)
    added = {os.path.basename(p).rsplit(".", 1)[0] for p, status in ctx.changed.items() if is_test_file(p) and status == "A"}
    dropped = set()
    for pattern in patterns:
        matched = {n for n in set(ctx.classes) | declared if class_matches(pattern, n)}
        if DROPPABLE.match(pattern) and matched and matched <= set(found) and not any(class_matches(pattern, n) for n in added):
            dropped.add(pattern)
    kept = [p for p in patterns if p not in dropped]
    drop_task = bool(patterns) and not kept
    out = without_patterns(args, dropped, drop_task)
    runs = set() if drop_task else {n for n in found if not kept or any(class_matches(p, n) for p in kept)}
    skip = skippable(runs, found, ctx.classes, declared)
    if skip:
        out = with_skips(out, skip)
    answered = {n for n in runs if n.rsplit(".", 1)[-1] in skip}
    answered |= {n for n in found if any(class_matches(p, n) for p in dropped)}
    running = set() if drop_task else {n for n in names - set(found) if not kept or any(class_matches(p, n) for p in kept)}
    units = resumed_methods(store, keys, running, set(ctx.classes) | declared)
    if units:
        out = with_skips(out, units)
    if not answered and not units:
        return args, [], None
    reds = [(n, found[n]) for n in sorted(answered) if found[n]["result"] == "fail"]
    red_lines = [(f"{n.rsplit('.', 1)[-1]}[{STORE_PLATFORM}] > {r.get('case') or 'class'} FAILED", r.get("failure", "")) for n, r in reds]
    red_names = f" ({', '.join(n.rsplit('.', 1)[-1] for n, _ in reds)})" if reds else ""
    classes = f"{len(answered)} {STORE_TASK} classes, {len(answered) - len(reds)} green, {len(reds)} red{red_names}"
    methods = f"{len(units)} passed methods of {len({u.split('#')[0] for u in units})} partly run classes" if units else ""
    note = f"tools/build/gradle: from store: {', '.join(t for t in (classes if answered else '', methods) if t)}, --no-reuse runs them"
    return out, red_lines, note


def resumed_methods(store, keys, running, known):
    """Class#method skip units of the methods that passed under the same key in a run that did not cover their class whole; one of
    them still runs, so a class whose every method passed before is not filtered empty and its run completes the record."""
    simple_count = defaultdict(int)
    for name in known:
        simple_count[name.rsplit(".", 1)[-1]] += 1
    units = []
    for name in sorted(running):
        simple = name.rsplit(".", 1)[-1]
        if "$" in name or simple_count[simple] != 1 or name not in keys:
            continue
        record = store_record(store, name, keys[name])
        if record and record.get("result") == "partial":
            units += [f"{simple}#{m}" for m in sorted(m for m in passed_methods(record) if PLAIN_METHOD.match(m))[1:]]
    return units


def xml_results(roots, since):
    """class -> {"cases": {case: set of outcomes}, "seconds", "failure", "case"} of the :screens:jvmTest XML newer than since."""
    out = {}
    for root in roots:
        for path in glob.glob(os.path.join(root, "screens", "test-results", "jvmTest*", "TEST-*.xml")):
            if os.path.getmtime(path) < since:
                continue
            try:
                cases = ET.parse(path).getroot().iter("testcase")
                for case in cases:
                    name = case.get("classname")
                    entry = out.setdefault(name, {"cases": defaultdict(set), "seconds": 0.0, "failure": "", "case": ""})
                    entry["seconds"] += float(case.get("time") or 0)
                    bad = case.find("failure") if case.find("failure") is not None else case.find("error")
                    if bad is not None:
                        entry["cases"][case.get("name")].add("fail")
                        if not entry["case"]:
                            text = (bad.get("message") or bad.text or "").strip()
                            entry["failure"] = text.splitlines()[0][:300] if text else ""
                            entry["case"] = case.get("name")
                    elif case.find("skipped") is not None:
                        entry["cases"][case.get("name")].add("skipped")
                    else:
                        entry["cases"][case.get("name")].add("pass")
            except (ET.ParseError, OSError):
                continue
    return out


def store_results(map_dir, root, store, xml_roots, since, tree, status, run, host, args, now=None, environ=None):
    """Writes the result of each class the run ran whole under its key; returns the note for the log."""
    scope = store_scope(args)
    if scope is None or not args_storable(args, environ):
        return None
    patterns, reaches = scope
    results = {n: r for n, r in xml_results(xml_roots, since).items() if reaches(n)}
    if not results:
        return None
    if not tree or tree_hash(root) != tree:
        return "tools/build/gradle: the tree changed during the run, no result stored"
    data, _ = load_map(map_dir, root)
    if not data:
        return None
    ctx = KeyContext(root, data, now)
    stopped = any(a.startswith("-Dfresence.failFast=") for a in args) and status != 0
    method_lists = [ctx.text(path) or "" for prop, path in METHOD_SKIPS.items()
                    if any(a.startswith(("-D", "-P")) and prop_name(a) == prop and a.endswith("=skip") for a in args)]
    direct_filter = any(a.startswith(("-D", "-P")) and prop_name(a) == "tests" for a in args)
    split = shard_split_classes(ctx, args)
    units = skip_units(args)
    keys = ctx.keys(results)
    written = 0
    for name, key in keys.items():
        entry = results[name]
        cases = defaultdict(set)
        for case, outcomes in entry["cases"].items():
            cases[TARGET_CASE.sub("", case or "")] |= outcomes
        if any({"fail", "pass"} <= o for o in cases.values()):
            continue
        meta = {"case": entry["case"], "failure": entry["failure"], "run": run, "host": host, "seconds": round(entry["seconds"], 3),
                "tree": tree, "time": int(now or time.time())}
        if any("fail" in o for o in cases.values()):
            record_result(store, name, key, {"result": "fail", **meta})
            written += 1
            continue
        whole = (not direct_filter and not stopped and (not patterns or any(class_matches(p, name) for p in patterns))
                 and not any(re.search(rf"\b{re.escape(simple_outer(name))}\b", text) for text in method_lists)
                 and name.split("$")[0] not in split)
        prior = store_record(store, name, key) or {}
        before = passed_methods(prior) if prior.get("result") == "partial" else set()
        passes = {m for m, o in cases.items() if o == {"pass"}} | before
        complete = whole and units.get(name.rsplit(".", 1)[-1], set()) <= before
        if not complete and (not passes or prior.get("result") in ("pass", "fail")):
            continue
        record_result(store, name, key, {"result": "pass" if complete else "partial", "cases": {m: "pass" for m in sorted(passes)}, **meta})
        written += 1
    return f"tools/build/gradle: stored {written} {STORE_TASK} class results" if written else None


def skip_units(args):
    """simple class name -> the methods the Class#method units of -Dfresence.skipTests leave out."""
    units = defaultdict(set)
    for arg in args:
        if arg.startswith(("-D", "-P")) and prop_name(arg) == "skipTests":
            for unit in arg.split("=", 1)[1].split(","):
                simple, _, method = unit.partition("#")
                if method:
                    units[simple].add(method)
    return units


def shard_split_classes(ctx, args):
    """Top-level classes a -PtestShard run splits by method: no shard runs one of them whole."""
    if not any(a.startswith(("-D", "-P")) and prop_name(a) == "testShard" for a in args):
        return set()
    return {line.split("#", 1)[0] for line in (ctx.text(SHARD_METHODS) or "").splitlines() if "#" in line}


def record_result(store, name, key, result):
    directory = os.path.join(store_dir(store), name)
    os.makedirs(directory, exist_ok=True)
    handle, tmp = tempfile.mkstemp(dir=directory, suffix=".tmp")
    with os.fdopen(handle, "w") as stream:
        json.dump(result, stream)
    os.replace(tmp, os.path.join(directory, key + ".json"))
    for old in sorted(glob.glob(os.path.join(directory, "*.json")), key=os.path.getmtime, reverse=True)[STORE_KEPT:]:
        os.remove(old)


def main(argv):
    parser = argparse.ArgumentParser(prog="impact_map.py")
    sub = parser.add_subparsers(dest="cmd", required=True)
    rec = sub.add_parser("record")
    rec.add_argument("--logs", required=True)
    rec.add_argument("--xml", required=True)
    rec.add_argument("--commit", required=True)
    rec.add_argument("--root", required=True)
    rec.add_argument("--out-dir", required=True)
    rec.add_argument("--suite", choices=MAP_PREFIXES, default="ui")
    rec.add_argument("--clear-logs", action="store_true")
    res = sub.add_parser("resume")
    res.add_argument("--logs", required=True)
    res.add_argument("--commit", required=True)
    res.add_argument("--root", required=True)
    dig =sub.add_parser("digest")
    dig.add_argument("--logs", required=True)
    sel = sub.add_parser("select")
    sel.add_argument("--map-dir", required=True)
    sel.add_argument("--root", required=True)
    sel.add_argument("--slow-skip", action="store_true")
    sel.add_argument("--keep", default="")
    sel.add_argument("--max-share", type=float, default=MAX_SHARE)
    sel.add_argument("--suite", choices=MAP_PREFIXES, default="ui")
    sel.add_argument("--budget", type=float, default=float(os.environ.get("FRESENCE_LANDING_SECONDS") or LANDING_SECONDS))
    sel.add_argument("--stamps")
    sel.add_argument("--costs")
    sel.add_argument("--store")
    sel.add_argument("--base")
    for name in ("answer", "store"):
        cmd = sub.add_parser(name)
        cmd.add_argument("--root", required=True)
        cmd.add_argument("--map-dir", required=True)
        cmd.add_argument("--store", required=True)
        if name == "store":
            for option in ("--xml", "--since", "--tree", "--run", "--host"):
                cmd.add_argument(option, required=True)
            cmd.add_argument("--status", type=int, required=True)
        cmd.add_argument("gradle_args", nargs=argparse.REMAINDER)
    args = parser.parse_args(argv)
    if args.cmd == "digest":
        print(f"impact_map: digested {digest(args.logs)} class-load logs")
        return 0
    if args.cmd == "record":
        print(record(args.logs, args.xml, args.commit, args.root, args.out_dir, suite=args.suite, clear_logs=args.clear_logs))
        return 0
    if args.cmd == "resume":
        print(resume_logs(args.logs, args.commit, args.root))
        return 0
    gradle_args = args.gradle_args[1:] if args.cmd in ("answer", "store") and args.gradle_args[:1] == ["--"] else \
        getattr(args, "gradle_args", None)
    gradle_args = gradle_args and build_digest.unfiled(gradle_args)
    if args.cmd == "answer":
        out, reds, note = answer(args.map_dir, args.root, args.store, gradle_args)
        for arg in out:
            print(f"args\t{arg}")
        for line, failure in reds:
            print(f"red\t{line}\t{failure}")
        if note:
            print(f"note\t{note}")
        stale = stale_map_note(args.map_dir, args.root) if args_storable(gradle_args) else None
        if stale:
            print(f"note\t{stale}")
        left, others, _ = split_tasks(out)
        if left is None and not others:
            print("run\t0")
        return 0
    if args.cmd == "store":
        since = os.path.getmtime(args.since) if os.path.exists(args.since) else float("inf")
        note = store_results(args.map_dir, args.root, args.store, [d for d in args.xml.split(":") if d], since, args.tree, args.status,
                             args.run, args.host, gradle_args)
        if note:
            print(note)
        return 0
    plan = select(args.map_dir, args.root, args.slow_skip, [k for k in args.keep.split(",") if k], args.max_share, suite=args.suite,
                  budget=args.budget, stamps=args.stamps, costs=args.costs, store=args.store, base=args.base)
    print(plan.message())
    if plan.skip:
        print(SKIP_TASK)
    elif not plan.reason:
        print("\n".join(plan.patterns))
    if plan.postsubmit and not plan.reason:
        print(POSTSUBMIT_PREFIX + plan.postsubmit_line())
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
