"""ktlint of the given Kotlin files without gradle, read by tools/test/verify (scoped runs) and tools/hooks/pre-commit.

python3 -I ktlint_check.py [--root DIR] [--relative] [--fix] [--task <:module:ktlintCheck>]... [--] <paths>...
python3 -I ktlint_check.py --fetch

Lints the .kt and .kts files among the paths (a directory is walked) that the gradle ktlint of client/build.gradle.kts would lint: in the
module directories of verify_scope.py except baselineprofile and in client/build-logic, nothing under a "generated" directory, not
protocol/Types.kt and protocol/TileRules.kt.
Paths are taken relative to --root (default: the current directory), so the root may be a worktree or a checkout of the index.
The rules and their settings come from client/.editorconfig of the root, as in gradle.

--fix rewrites the files with every autocorrect of those rules (unused imports among them) and prints what is left.
A violation prints as "<file>:<line>:<column> <message> (<rule>)", the file absolute or, with --relative, relative to the root.
Each --task prints "> Task <task>" (with " FAILED" when a file of that module has a violation) in the form of a gradle log, so tools/test/verify
stamps and digests read the result as if gradle ran it; a module with a violation and no --task prints its own task line.
Exit status: 0 clean, 1 violations, 3 the tool is not available (download failed); callers fall back to gradle or let the commit pass.

ktlint 1.8.0 (the CLI, ktlint-engine in client/gradle/libs.versions.toml) and the compose rules 0.6.8 are fetched by SHA-256 into
unsynced/tools/ktlint-1.8.0 of the main checkout (FRESENCE_KTLINT_DIR overrides it, FRESENCE_KTLINT_MIRROR takes the three files from a
directory or URL instead of the internet). The CLI loads one rule set jar, so the two compose-rules jars are merged into one.
"""
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import verify_scope  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
KTLINT_VERSION = "1.8.0"
COMPOSE_RULES_VERSION = "0.6.8"
MAVEN = "https://repo1.maven.org/maven2/io/nlopez/compose/rules"
ARTIFACTS = {
    "ktlint": (f"https://github.com/pinterest/ktlint/releases/download/{KTLINT_VERSION}/ktlint",
               "a3fd620207d5c40da6ca789b95e7f823c54e854b7fade7f613e91096a3706d75"),
    f"ktlint-{COMPOSE_RULES_VERSION}.jar": (f"{MAVEN}/ktlint/{COMPOSE_RULES_VERSION}/ktlint-{COMPOSE_RULES_VERSION}.jar",
                                            "be00995f535e866a075200bf8c385962438603c3a17254bb255b3c2c07a951ef"),
    f"common-ktlint-{COMPOSE_RULES_VERSION}.jar": (f"{MAVEN}/common-ktlint/{COMPOSE_RULES_VERSION}/common-ktlint-{COMPOSE_RULES_VERSION}.jar",
                                                   "ecd04db72cc8ce20cc9c99a84450443906f81f20553e1aa4c9b7b2b6638ed549"),
}
MERGED = f"compose-rules-{COMPOSE_RULES_VERSION}-merged.jar"
NOT_LINTED_MODULES = {"baselineprofile"}
GENERATED = {"Types.kt", "TileRules.kt"}
UNAVAILABLE = 3
JVM_OPTS = "-XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xshare:auto"


def main_checkout():
    git = subprocess.run(["git", "-C", str(ROOT), "rev-parse", "--path-format=absolute", "--git-common-dir"],
                         capture_output=True, text=True)
    return Path(git.stdout.strip()).parent if git.returncode == 0 and git.stdout.strip() else ROOT


def tool_dir():
    return Path(os.environ.get("FRESENCE_KTLINT_DIR") or main_checkout() / "unsynced" / "tools" / f"ktlint-{KTLINT_VERSION}")


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def download(name, url, sha, target):
    mirror = os.environ.get("FRESENCE_KTLINT_MIRROR")
    if mirror:
        url = mirror.rstrip("/") + "/" + name if "://" in mirror else str(Path(mirror) / name)
        if "://" not in url:
            url = Path(url).resolve().as_uri()
    fd, tmp = tempfile.mkstemp(dir=target.parent, prefix=name + ".")
    try:
        with os.fdopen(fd, "wb") as out, urllib.request.urlopen(url, timeout=120) as response:
            while block := response.read(1 << 20):
                out.write(block)
        if sha256(tmp) != sha:
            raise ValueError(f"{url} does not match its pinned SHA-256")
        os.chmod(tmp, 0o755)
        os.replace(tmp, target)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)


def merge_jars(first, second, target):
    """One jar with the entries of both; the rule set provider service file comes from the first, an entry in both keeps the first."""
    seen = set()
    fd, tmp = tempfile.mkstemp(dir=target.parent, prefix=target.name + ".")
    os.close(fd)
    try:
        with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as out:
            for source in (first, second):
                with zipfile.ZipFile(source) as jar:
                    for info in jar.infolist():
                        if info.filename not in seen:
                            seen.add(info.filename)
                            out.writestr(info, jar.read(info.filename))
        os.chmod(tmp, 0o644)
        os.replace(tmp, target)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)


def ensure(directory=None):
    """(ktlint executable, merged rule set jar), downloading what is missing or does not match its SHA-256."""
    directory = Path(directory or tool_dir())
    directory.mkdir(parents=True, exist_ok=True)
    fresh = False
    for name, (url, sha) in ARTIFACTS.items():
        path = directory / name
        if not path.exists() or sha256(path) != sha:
            download(name, url, sha, path)
            fresh = True
    merged = directory / MERGED
    if fresh or not merged.exists():
        merge_jars(directory / f"ktlint-{COMPOSE_RULES_VERSION}.jar", directory / f"common-ktlint-{COMPOSE_RULES_VERSION}.jar", merged)
    return directory / "ktlint", merged


def module_and_dir(rel):
    """(gradle name, directory) of the module or build logic holding the path, (None, None) outside both."""
    path = Path(rel).as_posix()
    if path.startswith(verify_scope.BUILD_LOGIC):
        return "build-logic", verify_scope.BUILD_LOGIC.rstrip("/")
    module = verify_scope.owner(path)
    return (module, verify_scope.MODULE_DIRS[module]) if module else (None, None)


def module_of(rel):
    return module_and_dir(rel)[0]


def lintable(rel):
    """Whether gradle's ktlint lints this path (relative to the repository root)."""
    rel = Path(rel)
    module, directory = module_and_dir(rel)
    if rel.suffix not in (".kt", ".kts") or module is None or module in NOT_LINTED_MODULES or "generated" in rel.parts:
        return False
    inside = rel.relative_to(directory).parts
    if rel.suffix == ".kts":
        return len(inside) == 1
    return inside[0] == "src" and not (rel.parent.name == "protocol" and rel.name in GENERATED)


def expand(root, paths):
    root = Path(root)
    found = []
    for path in paths:
        rel = os.path.normpath(path)
        target = root / rel
        if target.is_dir():
            found += [str(p.relative_to(root)) for p in sorted(target.rglob("*")) if p.is_file() and "build" not in p.relative_to(root).parts]
        elif target.is_file():
            found.append(rel)
    return [rel for rel in dict.fromkeys(found) if lintable(rel)]


def lint(root, files, directory=None, fix=False):
    """[(file relative to root, line, column, message, rule)] sorted; raises OSError when the tool cannot be had."""
    if not files:
        return []
    ktlint, merged = ensure(directory)
    env = dict(os.environ, JAVA_OPTS=(os.environ.get("JAVA_OPTS", "") + " " + JVM_OPTS).strip())
    with tempfile.TemporaryDirectory() as out:
        report_file = Path(out) / "report.json"
        run = subprocess.run([str(ktlint), *(["-F"] if fix else []), "-R", str(merged), f"--reporter=json,output={report_file}", *files],
                             cwd=root, env=env, capture_output=True, text=True)
        if run.returncode not in (0, 1) or not report_file.exists():
            raise OSError(f"ktlint exited {run.returncode}: {(run.stdout + run.stderr).strip()[-500:]}")
        entries = json.loads(report_file.read_text() or "[]")
    found = []
    for entry in entries:
        rel = os.path.relpath(entry["file"], os.path.realpath(root))
        found += [(rel, e["line"], e["column"], e["message"].split("\n")[0], e["rule"]) for e in entry["errors"]]
    return sorted(found)


def report(root, found, tasks, relative):
    failed = {f":{module_of(rel)}:ktlintCheck" for rel, *_ in found}
    lines = []
    for task in list(dict.fromkeys([*tasks, *sorted(failed)])):
        lines.append(f"> Task {task}" + (" FAILED" if task in failed else ""))
        for rel, line, column, message, rule in found:
            if f":{module_of(rel)}:ktlintCheck" == task:
                where = rel if relative else str(Path(os.path.realpath(root)) / rel)
                lines.append(f"{where}:{line}:{column} {message} ({rule})")
    return lines


def main(argv):
    root, relative, tasks, paths, fetch, fix = os.getcwd(), False, [], [], False, False
    args = iter(argv)
    for arg in args:
        if arg == "--root":
            root = next(args)
        elif arg == "--relative":
            relative = True
        elif arg == "--task":
            tasks.append(next(args))
        elif arg == "--fix":
            fix = True
        elif arg == "--fetch":
            fetch = True
        elif arg == "--":
            paths += list(args)
        else:
            paths.append(arg)
    try:
        if fetch:
            print(*ensure(), sep="\n")
            return 0
        found = lint(root, expand(root, paths), fix=fix)
    except (OSError, ValueError) as error:
        print(f"ktlint_check: {error}", file=sys.stderr)
        return UNAVAILABLE
    print("\n".join(report(root, found, tasks, relative)))
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
