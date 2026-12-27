"""The gradle tasks tools/test/verify runs for the paths it was given, read by tools/test/verify: python3 -I verify_scope.py <paths>...

Prints one task per line, a line "! no-go" when no gradle task runs and no path can change a Go build or test (dev/tools, dev/hooks, tools/test/verify, tools/build/gradle, .claude, docs: tools/test/verify then runs no Go), a line "! guard-reads" when a client test source or TestPlugin.kt changed (tools/test/verify then runs DeclaredGuardReadsTest), then lines "+ <gradle argument>" for every batch, then lines "# <note>".
A single line "--full" means the whole FULL_SET of tools/test/verify.
No task line and no "--full" means no gradle module is touched (Go and docs paths: tools/test/verify runs Go alone).

A touched module runs its own tests (Android lint and the debug APK are in the nightly set of tools/test/verify), its ktlintCheck, and the compile tasks of every module that depends on it
(DIRECT_DEPS, from the project(...) lines of the build.gradle.kts in each MODULE_DIRS directory), so an API break still fails.
A touched module also runs its detekt task, and any scoped set runs :architecture:test (Konsist rules, report mode).
A touched module also runs the :screens:jvmTest classes PINNED_UI_TESTS names for it, unless ui is touched too and its impact selection decides.
Test-only paths do not compile downstream consumers. Published test fixtures still reach consumers. A build file, the version catalog or client/build-logic/ is the build class:
the compile tasks of every module (gradle configures the whole build for them), plus the own tasks of a module whose build file it is;
the landing queue runs the full set for it, since a build file reaches every input key. Another path in client/ (and any path under the old app/)
outside a module of DIRECT_DEPS (watchdog, baselineprofile) means the whole set. The snapshot suite
(:desktopApp:verifyRoborazziJvm) is in no set but the nightly one; tools/test/verify adds the snapshot classes a change reaches itself (impact_map.py, recordRoborazziJvm --tests), this module only compiles the sources.
The tests listed in <module dir>/slow-tests.txt of a touched module are
skipped (-PslowTests=skip, client/build.gradle.kts), except a class whose name starts with the name of a touched file or whose declared inputs
match a touched path: a line "# inputs <Class> <path glob>..." in the list names them (fnmatch on the repo path); the full set and the landing queue still run the class.

A new or changed @Test function (its own text differs from the merge base; an edit of a helper or a fixture alone repeats nothing) also
gets "<task>Repeat" with its --tests pattern: REPEATS runs side by side, one failure red. A method of an abstract class repeats in each
concrete subclass. Seconds come from test-weights*.tsv, else from the median of the class in the --costs file. A class in slow-tests.txt
or nightly-tests.txt, one with no measured time, or one past REPEAT_SECONDS is printed as "~ <task><TAB><pattern>" for tools/test/verify
--nightly; "^ <seconds>" is what the repeats take out of the landing budget. `--deferred <file>` prints the gradle arguments of the
recorded "~" lines.

The first output line is "@ <label>", the change class of CLASSES (widest first).
A change of docs without executable inputs runs no task at all (tools/test/verify then runs no Go either). A Kotlin edit of a UI module
(screens, design, card, media) whose removed lines declare no public API (--base and --head name the revisions the diff is taken
between, default the merge base with master and the working tree) does not compile the consumers of the module;
without a diff for the file it widens to the consumer compiles.
"""
import fnmatch
import re
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import test_shard  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]

# Keys are the gradle module names; keep in agreement with client/settings.gradle.kts.
MODULE_DIRS = {
    "model": "client/engine/model",
    "demo": "client/engine/demo",
    "core": "client/engine/core",
    "design": "client/ui/design",
    "media": "client/ui/media",
    "card": "client/ui/card",
    "screens": "client/ui/screens",
    "androidApp": "client/apps/android",
    "baselineprofile": "client/apps/android/baselineprofile",
    "desktopApp": "client/apps/desktop",
    "desktopRender": "client/ui/render",
    "webDemo": "client/apps/web",
    "architecture": "client/testing/architecture",
    "watchdog": "client/testing/watchdog",
}
OWN = {
    "model": [":model:jvmTest"],
    "demo": [":demo:jvmTest"],
    "core": [":core:test"],
    "design": [":design:jvmTest"],
    "media": [":media:jvmTest"],
    "card": [":card:jvmTest"],
    "screens": [":screens:jvmTest"],
    "androidApp": [":androidApp:testDebugUnitTest"],
    "desktopApp": [":desktopApp:test"],
    "desktopRender": [":desktopRender:compileKotlin"],
    "webDemo": [":webDemo:compileKotlinWasmJs"],
    "architecture": [":architecture:test"],
}
COMPILE = {
    "model": [":model:compileKotlinJvm"],
    "demo": [":demo:compileKotlinJvm"],
    "core": [":core:compileKotlin"],
    "design": [":design:compileKotlinJvm"],
    "media": [":media:compileKotlinJvm"],
    "card": [":card:compileKotlinJvm"],
    "screens": [":screens:compileKotlinJvm"],
    "androidApp": [":androidApp:compileGithubDebugKotlin", ":androidApp:compileGithubDebugUnitTestKotlin"],
    "desktopApp": [":desktopApp:compileKotlin", ":desktopApp:compileTestKotlin", ":desktopApp:compileSnapshotKotlin"],
    "desktopRender": [":desktopRender:compileKotlin"],
    "webDemo": [":webDemo:compileKotlinWasmJs"],
    "architecture": [":architecture:compileTestKotlin"],
}
DESKTOP_SNAPSHOT = ":desktopApp:compileSnapshotKotlin"
DIRECT_DEPS = {
    "model": [],
    "demo": ["model"],
    "core": ["model"],
    "design": ["model"],
    "media": ["design"],
    "card": ["model", "design", "media"],
    "screens": ["model", "card", "demo"],
    "webDemo": ["screens", "demo"],
    "androidApp": ["core", "screens", "demo"],
    "desktopApp": ["core", "screens", "demo"],
    "desktopRender": ["desktopApp", "core", "screens", "demo"],
    "architecture": [],
}
ORDER = ["model", "demo", "core", "design", "media", "card", "screens", "androidApp", "desktopApp", "desktopRender", "webDemo", "architecture"]
ARCH_TEST = ":architecture:test"
PINNED_UI_TESTS = {"media": ["*.MediaFlickerTest", "*.SeriesPlayerTest"]}
LINK_JOURNEYS = ["*.PhoneJoinsComputerJourneyTest", "*.ComputerJoinsPhoneJourneyTest"]
INVITE_JOURNEYS = ["*.FriendJoinsByInviteJourneyTest"]
MEDIA_JOURNEYS = ["*.PhotoAndStickerJourneyTest"]
KICK_JOURNEYS = ["*.KickAndLeaveJourneyTest"]
OFFLINE_JOURNEYS = ["*.OfflineEditJourneyTest"]
UNLINK_JOURNEYS = ["*.UnlinkJourneyTest"]
OFFLINE_PHOTO_JOURNEYS = ["*.OfflinePhotoJourneyTest"]
INCOGNITO_JOURNEYS = ["*.IncognitoJourneyTest"]
JOURNEYS = {
    "client/ui/screens/src/commonMain/*/ui/connection/*.kt": OFFLINE_JOURNEYS,
    "client/engine/core/src/main/*/client/rpc/OutboxLoop.kt": OFFLINE_JOURNEYS + OFFLINE_PHOTO_JOURNEYS,
    "client/engine/core/src/main/*/client/store/OutboxStore.kt": OFFLINE_PHOTO_JOURNEYS,
    "client/engine/core/src/main/*/client/delivery/Stream.kt": OFFLINE_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/rooms/Invite*.kt": INVITE_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/rooms/Join*.kt": INVITE_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/offer/*.kt": INVITE_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/media/*.kt": MEDIA_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/room/sticker/*.kt": MEDIA_JOURNEYS,
    "client/engine/core/src/main/*/client/media/*.kt": MEDIA_JOURNEYS + OFFLINE_PHOTO_JOURNEYS,
    "client/engine/core/src/main/*/client/rooms/*.kt": INVITE_JOURNEYS + KICK_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/rooms/RoomPage.kt": KICK_JOURNEYS,
    "client/engine/model/src/commonMain/*/model/CardProjection.kt": INCOGNITO_JOURNEYS,
    "client/engine/model/src/commonMain/*/model/CardView.kt": INCOGNITO_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/room/HoldMenu*.kt": INCOGNITO_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/status/StatusState.kt": INCOGNITO_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/onboarding/*Link*.kt": LINK_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/LeaveForLinking.kt": LINK_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/settings/DeviceLinkLayers.kt": LINK_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/onboarding/First*.kt": ["*.FirstRunJourneyTest"],
    "client/engine/core/src/main/*/client/identity/*.kt": LINK_JOURNEYS + UNLINK_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/settings/Devices*.kt": UNLINK_JOURNEYS,
    "client/ui/screens/src/commonMain/*/ui/app/StartScreens.kt": UNLINK_JOURNEYS,
}
SHIPPED_LIBRARY_TEST =":core:mlsShippedLibraryTest"
SHIPPED_LIBRARY_INPUTS = (f"{MODULE_DIRS['core']}/native/", f"{MODULE_DIRS['core']}/build.gradle.kts")
# Not a gradle task: tools/test/verify runs cargo_deny.py for it.
CARGO_DENY = ":core:cargoDeny"
LIMITS_TEST = "app.fresence.client.rpc.LimitsTest"
LIMIT_TEXTS_TEST = "app.fresence.uikit.LimitTextsTest"
LIMITS_TABLE = "client/engine/model/src/commonMain/kotlin/app/fresence/model/Limits.kt"
# Has to cover every refusal form LimitsTest.kt reads from the Go sources.
LIMIT_REFUSAL = re.compile(r"CodeResourceExhausted|StatusTooManyRequests|StatusRequestEntityTooLarge|(?i:reason)")
# The source sets test_sources() of impact_map_test.py reads.
CLIENT_TEST_SOURCE = re.compile(r"client/(?:[^/]+/)+src/[^/]*[Tt]est[^/]*/.+\.kt$")
EDITORCONFIG = "client/.editorconfig"
ANDROID_LINTED = {"design", "media", "card", "screens", "androidApp"}
LINT_NOTE = "Android lint and the debug APK left to the nightly set (tools/test/verify --nightly)"
BUILD_NAMES = {"gradle.properties", "libs.versions.toml", "compose-stability.conf", "gradle-wrapper.properties"}
BUILD_LOGIC = "client/build-logic/"
BUILD_NOTE = "build logic: every module compiles here, the landing queue runs the full set (a build file reaches every input key)"
UI_MODULES = {"screens", "design", "card", "media"}
TEST_PREFIXES = (f"{MODULE_DIRS['core']}/src/test/",) + tuple(
    f"{MODULE_DIRS[module]}/src/{source}/" for module in UI_MODULES | {"model", "demo"}
    for source in ("commonTest", "jvmTest", "jvmAndAndroidTest"))
DOC_PREFIXES = ("docs/",)
DOC_INPUTS = set()
SERVER_PREFIXES = ("server/", "cli/", "packaging/", "protocol/go/gen/")
NO_PROTOCOL_MODULE = ("protocol/protobuf/proto/", "protocol/go/gen/")
GO_FREE_PREFIXES = ("tools/", "dev/tools/", "dev/hooks/", ".claude/")
GO_FREE_FILES = {"dev/verify", "dev/gradle"}
GESTURE_FILE = re.compile(r"Gesture|Drag|Swipe|Pointer|Draw|Canvas|Shader|Render|Motion|Anim|Transition|Frame|Scroll|Pager")
PHASE_FILE = re.compile(r"(?:Phase|ViewModel|Model|State)s?\.kt$")
DOCS, UI_TEST, UI_PRIVATE, PHASE, GESTURE, API, PROTOCOL, STORAGE, SERVER, BUILD = (
    "docs", "ui-test", "ui-private", "phase", "gesture", "public-api", "protocol", "storage-sync-e2ee", "server", "build")
MODULE, FULL, OTHER = "module", "full", "other"
CLASSES = [FULL, BUILD, PROTOCOL, STORAGE, API, GESTURE, PHASE, UI_PRIVATE, MODULE, UI_TEST, SERVER, OTHER, DOCS]
PRIVATE_CLASSES = {UI_TEST, UI_PRIVATE, PHASE, GESTURE}
DECLARATION = re.compile(r"^(?P<indent> *)(?:@[\w.]+(?:\([^)]*\))?\s+)*(?P<mods>(?:[a-z]+ )*)(?P<kw>fun|class|interface|typealias|object +\w|val|var)\b")
MEMBER_MODS = {"override", "open", "abstract", "const", "lateinit", "public", "final", "expect", "actual"}
LOCAL_OR_PARAMETER = re.compile(r"^ +(?:val|var) +\w+ *: *[^=]*(?:= *[^()]*)?[,)] *(?::.*)?\{? *$")
PARAMETER = re.compile(r"^ +\w+ *: *[^=]*(?:= *[^()]*)?[,)] *$|^ *\) *: *\S")


def is_build_file(path):
    parts = path.split("/")
    return (parts[-1].endswith(".gradle.kts") or parts[-1] in BUILD_NAMES or "gradle" in parts[:-1]
            or path.startswith(BUILD_LOGIC))


def build_paths(paths):
    return [p for p in paths if p.startswith("client/") and is_build_file(p.rstrip("/"))]


def dependents(module):
    found, todo = set(), [module]
    while todo:
        current = todo.pop()
        for other, deps in DIRECT_DEPS.items():
            if current in deps and other not in found:
                found.add(other)
                todo.append(other)
    return found


def owner(path):
    """The module of MODULE_DIRS whose directory holds the path, the deepest one when they nest; None outside every module."""
    holding = [(len(directory), module) for module, directory in MODULE_DIRS.items() if path == directory or path.startswith(directory + "/")]
    return max(holding)[1] if holding else None


def source_of(path):
    """(module, source set) of a file under <module dir>/src/<set>/, None for any other path."""
    module = owner(path)
    if not module:
        return None
    parts = path[len(MODULE_DIRS[module]) + 1:].split("/")
    return (module, parts[1]) if len(parts) > 2 and parts[0] == "src" else None


def module_of(path):
    if (path == "protocol" or path.startswith("protocol/")) and not f"{path}/".startswith(NO_PROTOCOL_MODULE):
        return "model"
    if path.split("/")[0] not in ("app", "client") or path.endswith(".md"):
        return None
    module = owner(path)
    return module if module in DIRECT_DEPS else "*"


def public_declaration(line):
    """True when a removed source line can be part of what another module compiles against."""
    found = DECLARATION.match(line)
    if not found:
        return bool(PARAMETER.match(line))
    mods = found["mods"].split()
    if "private" in mods or "internal" in mods:
        return False
    if found["kw"] in ("val", "var") and found["indent"] and not set(mods) & MEMBER_MODS:
        return bool(LOCAL_OR_PARAMETER.match(line))
    return True


def git_lines(root, *args):
    done = subprocess.run(["git", "-C", str(root), *args], capture_output=True, text=True, errors="replace")
    return done.stdout if done.returncode == 0 else None


def removed_lines(paths, base=None, head=None, root=ROOT):
    """{path: the lines the change removed} of the Kotlin and Go paths; a new file has none, and so has a path with no change against a base that is not HEAD; with the base at HEAD
    (a commit on master, no revisions given) an unchanged path is left out, its change may sit in HEAD."""
    paths = [p for p in paths if p.endswith((".kt", ".go"))]
    if not paths:
        return {}
    given = bool(base or head)
    base = base or (git_lines(root, "merge-base", "master", "HEAD") or "HEAD").strip()
    unchanged_is_known = given or base != (git_lines(root, "rev-parse", "HEAD") or "").strip()
    out = git_lines(root, "diff", "-U0", "--no-renames", base, *([head] if head else []), "--", *paths)
    removed, current, in_hunk = {}, None, False
    for line in (out or "").splitlines():
        if line.startswith("diff --git "):
            current, in_hunk = line.rsplit(" b/", 1)[1], False
            removed.setdefault(current, [])
        elif line.startswith("@@"):
            in_hunk = True
        elif in_hunk and line.startswith("-"):
            removed[current].append(line[1:])
    for path in paths:
        existed = git_lines(root, "cat-file", "-e", f"{base}:{path}") is not None
        exists = git_lines(root, "cat-file", "-e", f"{head}:{path}") is not None if head else (Path(root) / path).exists()
        if path not in removed and exists and (not existed or unchanged_is_known):
            removed[path] = []
    return removed


def classify_path(path, removed=None):
    """The class of CLASSES one path belongs to; removed is {path: removed lines}, without it a UI source widens to public-api."""
    path = path.rstrip("/")
    if path in DOC_INPUTS:
        return OTHER
    if path.startswith(DOC_PREFIXES) or ("/" not in path and path.endswith(".md")) or (path.startswith(("app/", "client/")) and path.endswith(".md")) or (
            path.startswith(".claude/skills/") and path.endswith("/SKILL.md")):
        return DOCS
    if path.startswith("client/") and is_build_file(path):
        return BUILD
    module = module_of(path)
    if module == "*":
        return FULL
    if module == "model":
        return PROTOCOL
    if module == "core":
        return STORAGE
    if module in UI_MODULES:
        if path.startswith(TEST_PREFIXES):
            return UI_TEST
        if removed is None or path not in removed or any(public_declaration(line) for line in removed[path]):
            return API
        name = Path(path).name
        return GESTURE if GESTURE_FILE.search(name) else PHASE if PHASE_FILE.search(name) else UI_PRIVATE
    if module:
        return MODULE
    return SERVER if path.startswith(SERVER_PREFIXES) else OTHER


def go_free(paths):
    """True when no path can change a Go build or test: harness scripts and docs only."""
    return all(classify_path(p) == DOCS or (p.startswith(GO_FREE_PREFIXES) and not p.endswith(".go")) or p in GO_FREE_FILES
               for p in paths)


def classify(paths, removed=None):
    found = {classify_path(p, removed) for p in paths}
    return next((c for c in CLASSES if c in found), DOCS)


def server_source(path):
    return path.startswith("server/") and path.endswith(".go") and not path.endswith("_test.go")


def names_a_limit_refusal(path, removed, root=ROOT):
    source = root / path
    text = [source.read_text(errors="replace")] if source.is_file() else []
    return any(LIMIT_REFUSAL.search(t) for t in text + (removed or {}).get(path, []))


def limit_tasks(paths, touched, removed):
    wanted = (("core", LIMITS_TEST, any(server_source(p) and names_a_limit_refusal(p, removed) for p in paths)),
              ("design", LIMIT_TEXTS_TEST, LIMITS_TABLE in paths))
    return [arg for module, test, hit in wanted if hit and module not in touched for arg in (*OWN[module], "--tests", test)]


def reads_need_the_guard(paths):
    return any(CLIENT_TEST_SOURCE.match(p) or (p.startswith(BUILD_LOGIC) and p.endswith("/TestPlugin.kt")) for p in paths)


def scope(paths, removed=None):
    """(tasks, notes) for the paths, or (["--full"], []) for the whole set."""
    touched, lint_only = set(), set()
    build = build_paths(paths)
    for path in paths:
        if path == EDITORCONFIG:
            lint_only.update(ORDER)
            continue
        if path in build:
            if (module := module_of(path.rstrip("/"))) in DIRECT_DEPS:
                touched.add(module)
            continue
        module = module_of(path.rstrip("/"))
        if module == "*":
            return ["--full"], []
        if module:
            touched.add(module)
    if not touched and not build:
        return limit_tasks(paths, touched, removed) + [f":{m}:ktlintCheck" for m in ORDER if m in lint_only], []
    production = set(touched)
    for module in touched:
        own = [p for p in paths if module_of(p.rstrip("/")) == module and p not in build]
        if own and all(p.startswith(TEST_PREFIXES) or classify_path(p, removed) in PRIVATE_CLASSES for p in own):
            production.discard(module)
    downstream = (set(ORDER) if build else set().union(*(dependents(m) for m in production))) - touched
    tasks = []
    for module in ORDER:
        if module in touched:
            tasks += OWN[module]
            if module == "desktopApp":
                tasks.append(DESKTOP_SNAPSHOT)
            if module == "core" and any(p.startswith(SHIPPED_LIBRARY_INPUTS) for p in paths):
                tasks.append(SHIPPED_LIBRARY_TEST)
            if module == "core" and any(p.startswith(f"{MODULE_DIRS['core']}/native/") for p in paths):
                tasks.append(CARGO_DENY)
        elif module in downstream:
            tasks += COMPILE[module]
    tasks += [f":{m}:detekt" for m in ORDER if m in touched]
    if "architecture" not in touched:
        tasks.append(ARCH_TEST)
    tasks = list(dict.fromkeys(tasks))
    pinned = list(dict.fromkeys(t for m in ORDER if m in touched for t in PINNED_UI_TESTS.get(m, [])))
    if pinned and "screens" not in touched:
        tasks += OWN["screens"] + [a for t in pinned for a in ("--tests", t)]
    journeys = list(dict.fromkeys(t for glob, tests in JOURNEYS.items() if any(fnmatch.fnmatch(p, glob) for p in paths) for t in tests))
    if journeys and "desktopApp" not in touched:
        tasks += OWN["desktopApp"] + [a for t in journeys for a in ("--tests", t)]
    tasks += limit_tasks(paths, touched, removed)
    tasks += [f":{m}:ktlintCheck" for m in ORDER if m in touched | lint_only]
    notes = []
    if touched & ANDROID_LINTED:
        notes.append(LINT_NOTE)
    return tasks, notes


def listed_classes(module, name, root=ROOT):
    listed = root / MODULE_DIRS[module] / name
    if not listed.is_file():
        return []
    lines = (line.strip() for line in listed.read_text().splitlines())
    return list(dict.fromkeys(line.split(".")[0] for line in lines if line and not line.startswith("#")))


def slow_classes(module, root=ROOT):
    return listed_classes(module, "slow-tests.txt", root)


INPUTS_LINE = re.compile(r"^#\s*inputs\s+(\w+)\s+(\S.*)$")


def declared_inputs(module, root=ROOT):
    listed = root / MODULE_DIRS[module] / "slow-tests.txt"
    if not listed.is_file():
        return {}
    found = {}
    for line in listed.read_text().splitlines():
        if match := INPUTS_LINE.match(line.strip()):
            found.setdefault(match.group(1), []).extend(match.group(2).split())
    return found


def nightly_classes(module, root=ROOT):
    return listed_classes(module, "nightly-tests.txt", root)


def slow_test_args(paths, root=ROOT):
    """(gradle arguments, notes) that skip the slow tests of the touched modules; a nightly class stays out even when its file is touched."""
    modules = {module_of(p.rstrip("/")) for p in paths}
    names = {Path(p).stem for p in paths if p.endswith(".kt")}
    skipped, kept, notes = False, [], []
    for module in ORDER:
        if module not in modules:
            continue
        classes = slow_classes(module, root)
        own_kept = [c for c in classes if any(c.startswith(n) for n in names)]
        inputs = declared_inputs(module, root)
        own_kept += [c for c in classes if c not in own_kept and any(fnmatch.fnmatch(p, g) for g in inputs.get(c, []) for p in paths)]
        kept += own_kept
        if not classes:
            continue
        skipped = True
        notes.append(f"{len(classes) - len([c for c in own_kept if c in classes])} slow test classes of {module} left to the merge batch "
                     f"({MODULE_DIRS[module]}/slow-tests.txt)" + (f", kept: {', '.join(own_kept)}" if own_kept else ""))
    kept = list(dict.fromkeys(kept))
    args = (["-PslowTests=skip"] if skipped else []) + (["-PslowTestsKeep=" + ",".join(kept)] if kept else [])
    return args, notes


REPEATABLE = {m: OWN[m][0] for m in ("model", "demo", "core", "design", "media", "card", "screens", "desktopApp")}
TEST_SETS = {"commonTest", "jvmTest", "jvmAndAndroidTest", "test"}
REPEATS = 10
REPEAT_SECONDS = 30
SUBCLASS = (r"^ *(?:[a-z]+ +)*class +(\w+)(?:<[^<>]*>)?(?: *\([^()]*\))?\s*:\s*"
            r"(?:[\w.]+(?:<[^<>]*>)?(?:\([^()]*\))?\s*,\s*)*{}(?:<[^<>]*>)?\s*\(")
TEST_ANNOTATION = re.compile(r"^( *)@(?:org\.junit\.)?Test\b")
TEST_NAME = re.compile(r"\bfun\s+(?:`([^`]+)`|(\w+))")
CLASS_NAME = re.compile(r"^( *)(?:[a-z]+ )*(?:class|object) +(\w+)")


def test_methods(text):
    """{(qualified class, method): the text of its @Test function}."""
    lines = text.splitlines()
    package = next((line.split()[1] for line in lines if line.startswith("package ")), "")
    classes, found = [], {}
    for at, line in enumerate(lines):
        if opened := CLASS_NAME.match(line):
            classes = [c for c in classes if c[0] < len(opened[1])] + [(len(opened[1]), opened[2])]
        if not (annotation := TEST_ANNOTATION.match(line)):
            continue
        indent, end, named = len(annotation[1]), at, None
        while end < len(lines):
            stripped = lines[end].lstrip()
            depth = len(lines[end]) - len(stripped)
            if not named:
                named = TEST_NAME.search(lines[end])
            elif stripped and depth <= indent and not (depth == indent and stripped[0] in "})"):
                break
            end += 1
        outer = "$".join(name for depth, name in classes if depth < indent)
        if named and outer:
            found[".".join(filter(None, [package, outer])), named[1] or named[2]] = "\n".join(lines[at:end]).rstrip()
    return found


def package_of(text):
    return next((line.split()[1] for line in text.splitlines() if line.startswith("package ")), "")


def test_sources(module, word, head=None, root=ROOT):
    """The texts of the module's test sources that hold the word."""
    listed = git_lines(root, "grep", "-l", "-w", "-e", word, *([head] if head else ["--untracked"]), "--",
                       *(f"{MODULE_DIRS[module]}/src/{name}" for name in sorted(TEST_SETS))) or ""
    return [(git_lines(root, "show", path) or "") if head else (Path(root) / path).read_text(errors="replace")
            for path in listed.splitlines()]


def running_classes(module, cls, text, head=None, root=ROOT):
    """The classes whose run executes the @Test functions declared in cls: itself, or the concrete subclasses of an abstract one."""
    simple = re.split(r"[.$]", cls)[-1]
    if not re.search(rf"^ *(?:[a-z]+ +)*(?:abstract|sealed) +(?:[a-z]+ +)*class +{simple}\b", text, re.M):
        return [cls]
    return [runner for source in test_sources(module, simple, head, root)
            for name in re.findall(SUBCLASS.format(simple), source, re.M)
            for runner in running_classes(module, ".".join(filter(None, [package_of(source), name])), source, head, root)]


def test_pattern(cls, method):
    return f"{cls}." + re.sub(r"[,;=#]", "*", method)


def changed_methods(paths, base=None, head=None, root=ROOT):
    """[(module, qualified class, method, methods of that class, classes that run it)] of the @Test functions that are new or differ from base."""
    base = base or (git_lines(root, "merge-base", "master", "HEAD") or "HEAD").strip()
    status = git_lines(root, "diff", "--name-status", "-M", base, *([head] if head else []), "--", *paths) or ""
    rows = [line.split("\t") for line in status.splitlines()]
    files = [(row[-1], row[1]) for row in rows if row[0][0] != "D"]
    if not head:
        untracked = git_lines(root, "ls-files", "--others", "--exclude-standard", "--", *paths) or ""
        files += [(path, path) for path in untracked.splitlines()]
    found = []
    for path, old in files:
        module, source_set = source_of(path) or (None, None)
        if not (path.endswith(".kt") and source_set in TEST_SETS and module in (*REPEATABLE, "androidApp")):
            continue
        new = git_lines(root, "show", f"{head}:{path}") if head else (Path(root) / path).read_text(errors="replace")
        methods = test_methods(new or "")
        before = {(cls.rsplit(".", 1)[-1], name): source
                  for (cls, name), source in test_methods(git_lines(root, "show", f"{base}:{old}") or "").items()}
        for (cls, name), source in methods.items():
            if before.get((cls.rsplit(".", 1)[-1], name)) != source:
                runners = running_classes(module, cls, new, head, root) if module in REPEATABLE else [cls]
                found.append((module, cls, name, sum(other == cls for other, _ in methods), runners))
    return found


def recorded_weights(module, root=ROOT):
    weights = {}
    for name in ("test-weights.tsv", "test-weights.methods.tsv"):
        listed = Path(root) / MODULE_DIRS[module] / name
        if listed.is_file():
            rows = (line.split("\t") for line in listed.read_text().splitlines() if "\t" in line and not line.startswith("#"))
            weights.update({row[0]: float(row[1]) for row in rows})
    return weights


def repeat_tasks(wanted):
    """Gradle arguments for {task: [patterns]}: the "<task>Repeat" rule of skip-tests.init.gradle runs each pattern REPEATS times."""
    return [arg for task, patterns in wanted.items()
            for arg in [f"{task}Repeat", *(a for p in patterns for a in ("--tests", p))]]


def repeats(changed, root=ROOT, costs=None):
    """(tasks, deferred (task, pattern), class seconds, notes): classes that fit REPEAT_SECONDS repeat now, the rest and the
    classes with no measured time in nightly. A method takes its recorded weight, else its share of its class's seconds: the
    test-weights line, else the median of the class in costs.tsv."""
    classes, notes, measured = {}, [], {}
    for module, cls, name, count, runners in changed:
        short = cls.rsplit(".", 1)[-1]
        if module not in REPEATABLE:
            notes.append(f"{short}.{name} is not repeated: {module} tests have no repeat task")
            continue
        if not runners:
            notes.append(f"{short}.{name} is not repeated: no class of the {module} tests extends the abstract {short}")
            continue
        task = REPEATABLE[module]
        if task not in measured:
            measured[task] = test_shard.cost_weights(costs, task, time.time()) if costs else {}
        weights = recorded_weights(module, root)
        for runner in runners:
            top = test_shard.top_level(runner)
            whole = weights.get(runner) or measured[task].get(top) or measured[task].get(top.rsplit(".", 1)[-1])
            seconds = weights.get(f"{runner}#{name}", None if whole is None else whole / count)
            entry = classes.setdefault((module, runner), [0.0, []])
            entry[0] = None if seconds is None or entry[0] is None else entry[0] + seconds * REPEATS
            entry[1].append(test_pattern(runner, name))
    wanted, deferred, late, unmeasured, total = {}, [], [], [], 0.0
    for (module, cls), (seconds, patterns) in sorted(classes.items(), key=lambda item: (item[1][0] is None, item[1][0] or 0.0)):
        simple = cls.rsplit(".", 1)[-1].split("$")[0]
        listed = simple in slow_classes(module, root) + nightly_classes(module, root)
        if not listed and seconds is not None and total + seconds <= REPEAT_SECONDS:
            total += seconds
            wanted.setdefault(REPEATABLE[module], []).extend(patterns)
        else:
            deferred += [(REPEATABLE[module], pattern) for pattern in patterns]
            (unmeasured if seconds is None and not listed else late).append(simple)
    if wanted:
        notes.append(f"{sum(map(len, wanted.values()))} changed test methods run {REPEATS} times each, about {total:.0f} class seconds")
    if late:
        notes.append(f"too slow to repeat within {REPEAT_SECONDS} s, their {REPEATS} runs are left to nightly: {', '.join(late)}")
    if unmeasured:
        notes.append(f"no measured time yet, their {REPEATS} runs are left to nightly: {', '.join(unmeasured)}")
    return repeat_tasks(wanted), deferred, round(total), notes


def deferred_tasks(lines, root=ROOT):
    """Gradle arguments of the recorded "task<TAB>pattern" lines whose method a test class still runs."""
    wanted, declared = {}, {}
    for task, pattern in sorted({tuple(line.split("\t", 1)) for line in lines if "\t" in line}):
        module = task.split(":")[1]
        if module not in declared:
            runners, declared[module] = {}, set()
            for text in test_sources(module, "Test", None, root):
                for cls, name in test_methods(text):
                    if cls not in runners:
                        runners[cls] = running_classes(module, cls, text, None, root)
                    declared[module].update(test_pattern(runner, name) for runner in runners[cls])
        if pattern in declared[module]:
            wanted.setdefault(task, []).append(pattern)
    return repeat_tasks(wanted)


def main(argv):
    if argv[:1] == ["--deferred"]:
        print("\n".join(deferred_tasks(Path(argv[1]).read_text().splitlines())))
        return 0
    argv, options = list(argv), {}
    for flag in ("--base", "--head", "--costs"):
        if flag in argv:
            at = argv.index(flag)
            options[flag[2:]] = argv[at + 1]
            del argv[at:at + 2]
    ui_sources = [p for p in argv if module_of(p.rstrip("/")) in UI_MODULES and not p.startswith(TEST_PREFIXES)]
    diffed = ui_sources + [p for p in argv if server_source(p)]
    removed = removed_lines(diffed, options.get("base"), options.get("head")) if diffed else None
    tasks, notes = scope(argv, removed)
    if build_paths(argv):
        notes.append(BUILD_NOTE)
    args, slow_notes = slow_test_args(argv) if tasks and tasks != ["--full"] else ([], [])
    skip_go = [] if tasks or not go_free(argv) else ["! no-go"]
    guards = ["! guard-reads"] if reads_need_the_guard(argv) else []
    repeated, extra = [], []
    if tasks != ["--full"] and (changed := changed_methods(argv, options.get("base"), options.get("head"))):
        repeated, deferred, seconds, repeat_notes = repeats(changed, costs=options.get("costs"))
        extra = [f"^ {seconds}"] + [f"~ {task}\t{pattern}" for task, pattern in deferred]
        notes += repeat_notes
    print("\n".join([f"@ {classify(argv, removed)}"] + tasks + repeated + skip_go + guards + [f"+ {a}" for a in args] + extra
                    + [f"# {n}" for n in notes + slow_notes]))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
