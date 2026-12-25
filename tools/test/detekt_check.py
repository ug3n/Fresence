"""detekt of the given Kotlin files without gradle, read by tools/hooks/pre-commit.

python3 -I detekt_check.py [--root DIR] [--] <paths>...

Checks the .kt files among the paths that the gradle detekt of client/build-logic/src/main/kotlin/BasePlugin.kt checks: the main source
sets of the module directories of verify_scope.py except baselineprofile and watchdog. Paths are relative to --root (default: the current directory), so the
root may be a checkout of the index. Each module runs with client/detekt.yml, its own detekt.yml and its detekt-baseline.xml of the root.
A violation prints as "<file>:<line>:<column> <message> [<rule>]", the file relative to the root.
Exit status: 0 clean, 1 violations, 3 the tool is not available or did not run.

The detekt CLI and the compose rules of client/gradle/libs.versions.toml are fetched by SHA-256 into unsynced/tools/detekt-<version> of
the main checkout (FRESENCE_DETEKT_DIR overrides it, FRESENCE_KTLINT_MIRROR takes the files from a directory or URL).
"""
import concurrent.futures
import os
import re
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ktlint_check  # noqa: E402
import verify_scope  # noqa: E402

DETEKT_VERSION = "2.0.0-alpha.8"
COMPOSE_RULES_VERSION = "0.7.0"
MAVEN = "https://repo1.maven.org/maven2/io/nlopez/compose/rules"
CLI = f"detekt-cli-{DETEKT_VERSION}-all.jar"
ARTIFACTS = {
    CLI: (f"https://github.com/detekt/detekt/releases/download/v{DETEKT_VERSION}/{CLI}",
          "ccd64e300167dea08270c51b67d5aee0cf1d5f89b1be9f03da8a9dfd4f7dcc4c"),
    f"detekt-{COMPOSE_RULES_VERSION}.jar": (f"{MAVEN}/detekt/{COMPOSE_RULES_VERSION}/detekt-{COMPOSE_RULES_VERSION}.jar",
                                            "f38f8e9ab178399d6a99afacdd797145610ec777b91cd6184d8986ccd8d65777"),
    f"common-detekt-{COMPOSE_RULES_VERSION}.jar": (f"{MAVEN}/common-detekt/{COMPOSE_RULES_VERSION}/common-detekt-{COMPOSE_RULES_VERSION}.jar",
                                                   "b898b9dcb8f5bf4e82b00ea03d6c085fa035972c4a9c379250605f3d3c9da998"),
}
SOURCE_SETS = ("main", "commonMain", "jvmMain", "androidMain", "jvmAndAndroidMain", "wasmJsMain")
NOT_CHECKED_MODULES = {"baselineprofile", "watchdog"}
UNAVAILABLE = 3
FOUND = 2
ISSUE = re.compile(r"^e: (.+?):(\d+):(\d+):? (.*) \[(\w+)\]$", re.M)


def tool_dir():
    return Path(os.environ.get("FRESENCE_DETEKT_DIR") or ktlint_check.main_checkout() / "unsynced" / "tools" / f"detekt-{DETEKT_VERSION}")


def ensure(directory=None):
    """(CLI jar, compose rule jars), downloading what is missing or does not match its SHA-256."""
    directory = Path(directory or tool_dir())
    directory.mkdir(parents=True, exist_ok=True)
    for name, (url, sha) in ARTIFACTS.items():
        path = directory / name
        if not path.exists() or ktlint_check.sha256(path) != sha:
            ktlint_check.download(name, url, sha, path)
    jar, *rules = [directory / name for name in ARTIFACTS]
    return jar, rules


def checked(rel):
    source = verify_scope.source_of(Path(rel).as_posix())
    if not source:
        return False
    module, source_set = source
    return module not in NOT_CHECKED_MODULES and source_set in SOURCE_SETS and rel.endswith(".kt")


def run_module(root, module, files, jar, rules):
    root = Path(os.path.realpath(root))
    directory = root / verify_scope.MODULE_DIRS[module]
    configs = [p for p in (root / "client/detekt.yml", directory / "detekt.yml") if p.exists()]
    baseline = directory / "detekt-baseline.xml"
    command = ["java", *ktlint_check.JVM_OPTS.split(), "-jar", str(jar), "--config", os.pathsep.join(map(str, configs)),
               "--plugins", os.pathsep.join(map(str, rules)), "--base-path", str(root / "client"),
               "--input", os.pathsep.join(str(root / f) for f in files)]
    if baseline.exists():
        command += ["--baseline", str(baseline)]
    run = subprocess.run(command, cwd=root, capture_output=True, text=True)
    output = run.stdout + run.stderr
    found = [(os.path.relpath(m[1], root), int(m[2]), int(m[3]), m[4], m[5]) for m in ISSUE.finditer(output)]
    if run.returncode not in (0, FOUND) or (run.returncode == FOUND) != bool(found):
        raise OSError(f"detekt exited {run.returncode}: {output.strip()[-500:]}")
    return found


def check(root, paths, directory=None):
    """[(file relative to root, line, column, message, rule)] sorted; raises OSError when the tool cannot be had or does not run."""
    modules = {}
    for path in paths:
        rel = os.path.normpath(path)
        if checked(rel) and (Path(root) / rel).is_file():
            modules.setdefault(verify_scope.owner(Path(rel).as_posix()), []).append(rel)
    if not modules:
        return []
    jar, rules = ensure(directory)
    with concurrent.futures.ThreadPoolExecutor() as pool:
        results = pool.map(lambda item: run_module(root, *item, jar, rules), modules.items())
        return sorted(issue for found in results for issue in found)


def main(argv):
    root, paths = os.getcwd(), []
    args = iter(argv)
    for arg in args:
        if arg == "--root":
            root = next(args)
        elif arg == "--":
            paths += list(args)
        else:
            paths.append(arg)
    try:
        found = check(root, paths)
    except (OSError, ValueError) as error:
        print(f"detekt_check: {error}", file=sys.stderr)
        return UNAVAILABLE
    for rel, line, column, message, rule in found:
        print(f"{rel}:{line}:{column} {message} [{rule}]")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
