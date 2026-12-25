"""Failures of a tools/build/gradle or tools/test/verify log, for the end of a failed run and for dev/board: python3 -I tools/build/build_digest.py <log>.

Kinds print in a fixed order with tests last, at most LIMIT lines in all, each kind cut to its share with "and N more".
A failed task nothing was parsed for gets Gradle's own "What went wrong" block. Only the part after the last ATTEMPT
marker counts: tools/build/gradle writes one before each retry of an explore render.

python3 -I tools/build/build_digest.py <log> <entries json> <since sha> sorts the failures of the log against entries of the
red master record ({"entries": [{"check", "line"}]}, tools/test/verify_stamps.py sort): a failure with the check name and first
line of an entry (line numbers of source files aside) is master's. The new ones come first under "new against master <sha>:",
the rest as a count; with none new, one count line per kind; with none of master's, the plain digest. A test that passed on
retry is no failure.
"""
import collections
import json
import re
import shlex
import sys
from dataclasses import dataclass
from pathlib import Path

LIST_ARGS = ("-Dfresence.skipTests", "-Dfresence.tests")

LIMIT = 40
TEST_LINES = 40
MESSAGE_LINES = 3
CAUSE_FRAMES = 3
LINE_WIDTH = 240
ATTEMPT = "tools/build/gradle: attempt "
ORDER = ("compile", "go", "lint", "ktlint", "gradle", "test", "flaky")
NOUNS = {"compile": "compile errors", "go": "Go failures", "lint": "lint errors", "ktlint": "ktlint violations",
         "gradle": "Gradle failures", "test": "failed tests", "flaky": "flaky tests"}
ROOT = Path(__file__).resolve().parents[2]

GO_FAIL = re.compile(r"^--- FAIL: (\S+)")
GO_PACKAGE_FAIL = re.compile(r"^FAIL\t(\S+)")
GO_DIAGNOSTIC = re.compile(r"^(?:vet: )?(?:\./)?(\S+?\.go):(\d+):\d+: (.*)$")
KOTLIN_FAIL = re.compile(r"^(\S+?)(?:\[(\w+)\])? > (.+?)(?:\[\w+\])? FAILED$")
FLAKY = re.compile(r"^flaky_test (.+)$")
KOTLIN_COMPILE =re.compile(r"^e: (?:file://)?(\S+?\.kts?):(\d+)(?::\d+)? (.*)$")
KTLINT = re.compile(r"^(/\S+\.kts?):(\d+):(\d+) (.*)$")
LINT = re.compile(r"^(/\S+):(\d+): Error: (.*)$")
CAUSE = re.compile(r"^(Suppressed|Caused by):(?: (.*))?$")
STACK_LINE = re.compile(r"^at \S")
FRAME = re.compile(r"^\s+at (?:\S+//)?app\.fresence\.\S+\((\S+?\.kts?:\d+)\)$")
TEST_FILE = re.compile(r"^\w+Test\.kt:")
TASK = re.compile(r"^> Task (\S+)(?: (\S+))?$")
STORE_TASK = ":screens:jvmTest"
UI_PARTS_TASK = ":screens:jvmTestParts"
UI_PART_PATTERNS = {
    ":screens:jvmTestCard": ("app.fresence.card.*",),
    ":screens:jvmTestEditor": ("app.fresence.ui.editor.*", "app.fresence.ui.rooms.*", "app.fresence.ui.security.*", "app.fresence.ui.season.*",
                          "app.fresence.ui.feedback.*"),
    ":screens:jvmTestRoom": ("app.fresence.ui.room.*",),
    ":screens:jvmTestGuards": ("app.fresence.ui.app.ViewerEntryParityTest", "app.fresence.ui.app.NoNetworkInUiTest",
                          "app.fresence.ui.app.RingOverFillGuardTest", "app.fresence.ui.app.KeyboardRulesTest",
                          "app.fresence.ui.app.DesktopPointerRulesTest", "app.fresence.ui.app.TranslationsTest",
                          "app.fresence.ui.app.ShellClockGuardTest", "app.fresence.ui.app.TwitchyScreensTest",
                          "app.fresence.ui.app.ComposeReportRatchetsTest", "app.fresence.ui.settings.LicensesTest"),
}
UI_REST_TASK = ":screens:jvmTestRest"
UI_PART_TASKS = (*UI_PART_PATTERNS, UI_REST_TASK)
STORE_TASKS = (STORE_TASK, *UI_PART_TASKS, UI_PARTS_TASK)
SNAPSHOT_TASKS = {":desktopApp:verifyRoborazziJvm", ":desktopApp:snapshotTest"}
SEEDED_CLASS = re.compile(r"^\S*(?:Chaos|Twitchy)\w*Test\b")
LINE_NUMBER =re.compile(r"(\.kts?)(?::\d+)+")
WRONG = "* What went wrong:"
WRONG_END = re.compile(r"^\* (Try|Exception is|Get more help):|^BUILD FAILED")
WRONG_TASK = re.compile(r"Execution failed for task '([^']+)'")
WORKTREE = re.compile(r"(?:file://)?/\S*?/(?:unsynced/(?:offload/unsynced/)?wt/[^/\s]+|unsynced/offload|\.claude/worktrees/[^/\s]+)/(?=client/|app/|server/|cli/|packaging/|protocol/)")
RENAMED_MODULES = {"ui": "screens", "ui-kit": "design", "protocol": "model", "arch-test": "architecture", "test-watchdog": "watchdog"}
OLD_MODULE_TASK = re.compile(rf"^:({'|'.join(RENAMED_MODULES)}):")


@dataclass
class Failure:
    kind: str
    task: str
    name: str
    detail: str = ""
    where: str = ""
    platform: str = ""
    qualified: str = ""
    extra: tuple = ()

    def rows(self):
        return [*self.line().splitlines(), *self.extra]

    def line(self):
        where = f" ({self.where})" if self.where and self.kind == "go" else ""
        text = {"compile": f"e: {self.name} {self.detail}", "lint": f"lint {self.name}: {self.detail}",
                "ktlint": f"{self.name} {self.detail}", "gradle": self.detail,
                "test": f"{self.name}: {self.detail}" if self.detail else self.name,
                "flaky": f"{self.name} passed on retry"}.get(self.kind, f"{self.name}{where}: {self.detail}")
        return text if len(text) <= LINE_WIDTH else text[:LINE_WIDTH - 3] + "..."


def relative(text):
    text = WORKTREE.sub("", text)
    return text.replace(f"file://{ROOT}/", "").replace(f"{ROOT}/", "")


def last_attempt(text):
    lines = text.splitlines()
    starts = [i for i, line in enumerate(lines) if line.startswith(ATTEMPT)]
    return lines[starts[-1] + 1:] if starts else lines


def belongs(failure, task):
    name = task.rsplit(":", 1)[-1]
    if failure.kind == "compile":
        return "ompile" in name or name.startswith("ksp")
    if failure.platform:
        return name == f"{failure.platform}Test" or (failure.platform == "jvm" and task in UI_PART_TASKS)
    return name == "test" or name.endswith("UnitTest") or not name.endswith("Test")


def test_detail(lines, i):
    first, frame = "", ""
    for line in lines[i + 1:]:
        if line and not line[0].isspace():
            break
        stripped = line.strip()
        if not first and stripped:
            first = relative(stripped)
        elif m := FRAME.match(line):
            frame = frame or m[1]
            if TEST_FILE.match(m[1]):
                frame = m[1]
                break
    return f"{first} ({frame})" if frame and frame not in first else first


def test_extra(lines, i):
    body = []
    for line in lines[i + 1:]:
        if line and not line[0].isspace():
            break
        if line.strip():
            body.append(line.strip())
    message, causes, frames, head = [], [], 0, True
    for n, text in enumerate(body):
        if m := CAUSE.match(text):
            head, frames = False, 0
            title = m[2] or (body[n + 1] if n + 1 < len(body) else "")
            causes.append(f"{m[1]}: {title}")
        elif STACK_LINE.match(text):
            head = False
            if causes and frames < CAUSE_FRAMES:
                causes.append(f"  {text}")
                frames += 1
        elif head and n and len(message) < MESSAGE_LINES:
            message.append(text)
    rows = [relative(row) for row in [*message, *causes]] if causes else []
    return tuple(row if len(row) <= LINE_WIDTH else row[:LINE_WIDTH - 3] + "..." for row in rows[:TEST_LINES - 1])


def wrong_blocks(lines):
    blocks, block = [], None
    for line in lines:
        if line.strip() == WRONG:
            block = []
        elif block is not None:
            if WRONG_END.match(line):
                blocks.append(block)
                block = None
            elif line.strip() and not line.startswith("> Run with"):
                block.append(relative(line.rstrip()))
    if block:
        blocks.append(block)
    return blocks


def settle_retries(found, flaky):
    out, seen = [], set()
    for f in found:
        if f.kind == "test" and (f.name in flaky or f.name in seen):
            continue
        seen.add(f.name)
        out.append(f)
    return out + [Failure("flaky", "", name) for name in sorted(flaky)]


def parse(text):
    lines = last_attempt(text)
    found, failed, pending, pending_go, after_failed_line = [], [], [], [], {}
    block = ""
    for i, line in enumerate(lines):
        if m := TASK.match(line):
            block = m[1] if m[2] == "FAILED" else ""
            if block:
                failed.append(block)
                for f in [f for f in pending if belongs(f, block)]:
                    f.task = block
                    pending.remove(f)
                    found.append(f)
        elif m := GO_FAIL.match(line):
            detail = lines[i + 1].strip() if i + 1 < len(lines) else ""
            pending_go.append(Failure("go", "go", m[1], detail))
        elif m := GO_PACKAGE_FAIL.match(line):
            for f in pending_go:
                f.where = m[1].removeprefix("github.com/ug3n/Fresence/")
            found += pending_go
            pending_go = []
        elif m := GO_DIAGNOSTIC.match(line):
            diagnostic = Failure("go", "go", f"{m[1].rsplit('/', 1)[-1]}:{m[2]}", m[3], m[1])
            if diagnostic not in found:
                found.append(diagnostic)
        elif m := KOTLIN_FAIL.match(line):
            test = Failure("test", "", f"{m[1].rsplit('.', 1)[-1]} > {m[3]}", test_detail(lines, i), platform=m[2] or "", qualified=m[1],
                           extra=test_extra(lines, i))
            pending.append(test)
            if block and belongs(test, block):
                after_failed_line[id(test)] = block
        elif m := KOTLIN_COMPILE.match(line):
            pending.append(Failure("compile", "", f"{relative(m[1])}:{m[2]}", m[3]))
        elif block and "ktlint" in block and (m := KTLINT.match(line)):
            found.append(Failure("ktlint", block, f"{relative(m[1])}:{m[2]}:{m[3]}", m[4]))
        elif block and "lint" in block.lower() and (m := LINT.match(line)):
            lint = Failure("lint", block, f"{relative(m[1])}:{m[2]}", m[3])
            if lint not in found:
                found.append(lint)
    for f in pending:
        f.task = f.task or after_failed_line.get(id(f), "")
    found = settle_retries(found + pending,{m[1] for line in lines if (m := FLAKY.match(line))})
    covered = {f.task for f in found}
    for wrong in wrong_blocks(lines):
        m = WRONG_TASK.search(wrong[0]) if wrong else None
        if wrong and not (m and m[1] in covered):
            found.append(Failure("gradle", m[1] if m else "", "", "\n".join(wrong)))
    return found, failed


def by_task(text):
    """The board's view: failures per task, "go" for the Go checks."""
    found, failed = parse(text)
    out = {}
    for f in found:
        if f.kind == "flaky":
            continue
        if f.kind == "gradle":
            if f.task:
                first = next((line for line in f.detail.splitlines()[1:] if line.strip()), f.detail).lstrip("> ").strip()
                out.setdefault(f.task, []).append({"name": f.task, "detail": first})
        else:
            out.setdefault(f.task or "?", []).append({"name": f.name, "detail": f.detail, **({"where": f.where} if f.where else {})})
    for task in failed:
        out.setdefault(task, [])
    return out


def shares(sizes, budget):
    out, left = {}, budget
    for n, (kind, size) in enumerate(sorted(sizes.items(), key=lambda kv: kv[1])):
        out[kind] = min(size, left // (len(sizes) - n))
        left -= out[kind]
    return out


def render(found, failed, limit=LIMIT):
    head = [f"failed: {' '.join(failed)}"] if failed else []
    rows = {kind: [] for kind in ORDER}
    for f in found:
        rows[f.kind] += [f"  {line}" if n else line for n, line in enumerate(f.rows())]
    rows = {kind: lines for kind, lines in rows.items() if lines}
    if not rows and not head:
        return []
    out = head[:]
    share = shares({kind: len(lines) for kind, lines in rows.items()}, limit - len(head))
    for kind in ORDER:
        lines = rows.get(kind, [])
        if not lines:
            continue
        if len(lines) <= share[kind]:
            out += lines
        else:
            kept = lines[:max(share[kind] - 1, 0)]
            more = sum(1 for line in lines[len(kept):] if not line.startswith("  "))
            out += kept + [f"  and {more} more {NOUNS[kind]}" if more else f"  and {len(lines) - len(kept)} more lines"]
    return out


def digest(text, limit=LIMIT):
    found, failed = parse(text)
    return render(found, failed, limit)


def failures(text):
    """Failures without the flaky tests, a failed task nothing was parsed for counting as one; then the flaky tests and the failed tasks."""
    found, failed = parse(text)
    real = [f for f in found if f.kind != "flaky"]
    covered = {f.task for f in real}
    real += [Failure("gradle", task, "", f"{task} failed") for task in dict.fromkeys(failed) if task not in covered]
    return real, [f for f in found if f.kind == "flaky"], failed


def snapshot_record_hint(text):
    real, _, _ = failures(text)
    if not real or any(f.kind != "test" or f.task not in
                       {":desktopApp:test", ":desktopApp:verifyRoborazziJvm", ":desktopApp:snapshotTest"} or
                       not re.search(r"Roborazzi: .*\.png (?:is changed|is added|does not exist)", f.detail)
                       for f in real):
        return []
    classes = sorted({f.name.split(" > ", 1)[0] for f in real})
    command = "tools/build/gradle :desktopApp:recordRoborazziJvm" + "".join(f" --tests {shlex.quote('*.' + name)}" for name in classes)
    return [command, "Record these snapshots, then run tools/test/verify once."]


def record_kind(failure):
    """The kind a failure has in the red record of the master loop."""
    if failure.kind == "gradle":
        return "task"
    if failure.kind == "test" and failure.task in SNAPSHOT_TASKS:
        return "snapshot"
    return failure.kind


def check_name(failure):
    if failure.kind == "test":
        name, _, method = failure.name.partition(" > ")
        return f"{failure.task} {failure.qualified or name}.{method}".strip()
    where = failure.where if failure.kind == "go" else ""
    return " ".join(part for part in (failure.task, where, failure.name) if part) or "?"


def without_line_numbers(text):
    """Commits that land after a failure shift the line numbers in its name and frame, not the failure."""
    return LINE_NUMBER.sub(r"\1", text)


def unfiled(args):
    """tools/build/gradle arguments with the lists it passed as @<file> (args_with_list_files) read back."""
    return [f"{name}={Path(value[1:]).read_text()}" if name in LIST_ARGS and value.startswith("@") else arg
            for arg in args for name, _, value in [arg.partition("=")]]


def is_store_task(task):
    """Whether the task runs :screens:jvmTest classes: the whole task, one of its parts or the umbrella of the parts."""
    return task in STORE_TASKS


def renamed_task(task):
    """The task under the module names of client/settings.gradle.kts; records and costs.tsv rows may hold the older ones."""
    return OLD_MODULE_TASK.sub(lambda found: f":{RENAMED_MODULES[found[1]]}:", task)


def canonical_task(task):
    """The task a class of :screens:jvmTest is recorded under (costs.tsv, failure cache): a part or the umbrella counts as the whole task."""
    task = renamed_task(task)
    return STORE_TASK if is_store_task(task) else task


def recorded_check(entry):
    """The check of a record entry; a test entry written before stored reds carried their task has the store's task."""
    check = renamed_task(entry.get("check", ""))
    return f"{STORE_TASK} {check}" if entry.get("kind") == "test" and not check.startswith(":") else check


def held_by(failure, entry):
    if without_line_numbers(recorded_check(entry)) !=without_line_numbers(check_name(failure)):
        return False
    return (failure.kind == "test" and bool(SEEDED_CLASS.search(failure.name))) or without_line_numbers(entry.get("line", "")) == without_line_numbers(failure.line())


def against_master(text, entries):
    """The failures of text no entry of the red master record holds, the ones an entry holds, the flaky tests of text and its failed tasks."""
    mine, flaky, failed = failures(text)
    unique = list({(f.kind, f.task, f.name): f for f in mine}.values())
    held = [f for f in unique if any(held_by(f, entry) for entry in entries)]
    return [f for f in unique if f not in held], held, flaky, failed


def digest_against_master(text, entries, sha, limit=LIMIT):
    new, old, flaky, failed = against_master(text, entries)
    if not old:
        return digest(text, limit)
    if not new:
        counts = collections.Counter(f.kind for f in old)
        return [f"{counts[kind]} {NOUNS[kind]}" for kind in ORDER if counts[kind]]
    tasks = {f.task for f in new}
    lines = render(new + flaky, [task for task in failed if task in tasks], limit - 2)
    return [f"new against master {sha}:", *lines, f"and {len(old)} that are also red on master"]


def main():
    if len(sys.argv) not in (2, 4):
        sys.exit("usage: build_digest.py <log> [<record entries json> <since sha>]")
    path = Path(sys.argv[1])
    if not path.exists():
        return
    text = path.read_text(errors="replace")
    if len(sys.argv) == 4:
        lines = digest_against_master(text, json.loads(sys.argv[2]).get("entries", []), sys.argv[3])
    else:
        lines = digest(text)
    print("\n".join(lines + snapshot_record_hint(text)))


if __name__ == "__main__":
    main()
