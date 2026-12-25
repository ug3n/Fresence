#!/usr/bin/env python3
"""Check on save, for the agent edit loop.

Hooks from .claude/settings.json (python3 -I tools/hooks/save_check.py <command>, the hook JSON on stdin):
save  PostToolUse(Write|Edit): an edit of a client/ Kotlin source on a supported classpath stops the job of the session that is
      still waiting or running and starts a detached one for this tree. The job waits FRESENCE_SAVE_CHECK_DEBOUNCE seconds (2),
      checks an edited test file directly or asks impact_map.py for affected UI or core classes (budget 30 test seconds), runs them through
      tools/build/gradle (compile and tests in the warm daemon; the queue and its memory gate decide, a run without a spare slot is
      dropped) and writes unsynced/check/save/<session>.json of the tree.
show  PostToolUse(any) and UserPromptSubmit: prints save verdicts once and delivers finished submissions to their coordinator.
FRESENCE_SAVE_CHECK=0 turns save checks off. A queue-busy, no-selection or whole-suite result is not shown.
"""
import contextlib
import fcntl
import json
import os
import re
import signal
import subprocess
import sys
import time
from pathlib import Path

DEBOUNCE_SECONDS = 2.0
SELECT_BUDGET = "30"
SOURCE = re.compile(r"^client/(?:engine|ui)/(screens|design|media|card|demo|model|core)/src/(commonMain|jvmMain|jvmAndAndroidMain|commonTest|jvmTest|main|test)/.+\.kt$")
LOG_LINE = re.compile(r"^(?:tools/build|dev)/gradle: .*, log (\S+)$", re.M)
FAIL_FAST = "-Dfresence.failFast=1"
WRAPPER_LINES = ("tools/build/gradle:", "dev/gradle:", "> Task", "Execution failed for task")
GIVING_UP = re.compile(r"(?:tools/build|dev)/gradle: no (slot|place) in \d+s, giving up")
LINE_WIDTH = 200
DIGEST_LINES = 3


def git(cwd, *args):
    done = subprocess.run(["git", "-C", str(cwd), *args], capture_output=True, text=True)
    return done.stdout.strip() if done.returncode == 0 else ""


def tree_root(path):
    path = Path(path)
    return git(path if path.is_dir() else path.parent, "rev-parse", "--show-toplevel")


def main_checkout(root):
    common = git(root, "rev-parse", "--path-format=absolute", "--git-common-dir")
    return str(Path(common).parent) if common else root


def state_path(root, hook):
    key = re.sub(r"[^A-Za-z0-9_-]", "", f"{hook.get('session_id') or 'none'}-{hook.get('agent_id') or ''}")
    return Path(root) / "unsynced/check/save" / f"{key}.json"


def read_state(path):
    try:
        return json.loads(path.read_text())
    except (OSError, ValueError):
        return {}


def write_state(path, state):
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(f".{os.getpid()}.tmp")
    tmp.write_text(json.dumps(state))
    os.replace(tmp, path)


@contextlib.contextmanager
def locked(path):
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path.with_suffix(".lock"), "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        yield


def alive(pid):
    try:
        os.kill(pid, 0)
    except OSError:
        return False
    return True


def save(hook, env):
    file = (hook.get("tool_input") or {}).get("file_path") or ""
    root = tree_root(file) if file else ""
    if not root or not file.startswith(root + "/") or not SOURCE.match(file[len(root) + 1:]):
        return
    path = state_path(root, hook)
    with locked(path):
        old = read_state(path)
        if old.get("status") == "pending" and old.get("pid") and alive(old["pid"]):
            try:
                os.killpg(old["pid"], signal.SIGTERM)
            except OSError:
                pass
        gen = time.time_ns()
        cmd = [sys.executable, "-I", os.path.abspath(__file__), "job", root, str(path), str(gen)]
        job = subprocess.Popen(cmd, start_new_session=True, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                               stderr=subprocess.DEVNULL, close_fds=True, env=env)
        write_state(path, {"gen": gen, "status": "pending", "pid": job.pid, "saved": time.time(), "file": file[len(root) + 1:]})


def show(hook):
    cwd = hook.get("cwd") or os.getcwd()
    root = tree_root(cwd)
    if not root:
        return
    messages = []
    path = state_path(root, hook)
    if os.environ.get("FRESENCE_SAVE_CHECK") != "0" and path.exists():
        with locked(path):
            state = read_state(path)
            if state.get("status") in ("green", "red") and not state.get("shown"):
                write_state(path, {**state, "shown": True})
                messages.append(state["text"])
    session = hook.get("session_id") or ""
    if not hook.get("agent_id") and re.fullmatch(r"[A-Za-z0-9_-]+", session):
        folder = Path(main_checkout(root)) / "unsynced/check/submit"
        for marker in sorted((folder / "sessions" / session).glob("*")):
            verdict = read_state(folder / f"{marker.name}.verdict.json")
            if verdict.get("id") != marker.name or "exit" not in verdict:
                continue
            try:
                marker.unlink()
            except FileNotFoundError:
                continue
            messages.append(f"tools/test/verify {marker.name} exit {verdict['exit']}: {verdict.get('message', '')}")
    if messages:
        print(json.dumps({"hookSpecificOutput": {"hookEventName": hook.get("hook_event_name") or "PostToolUse",
                                                 "additionalContext": "\n".join(messages)}}))


def select(root, main, suite):
    cmd = [sys.executable, "-I", f"{root}/tools/test/impact_map.py", "select", "--suite", suite, "--map-dir",
           os.environ.get("FRESENCE_IMPACT_DIR") or f"{main}/unsynced/impact", "--root", root, "--budget", SELECT_BUDGET,
           "--stamps", f"{main}/unsynced/check/stamps", "--costs", f"{main}/unsynced/check/costs.tsv"]
    done = subprocess.run(cmd, capture_output=True, text=True)
    lines = [line for line in done.stdout.splitlines() if line]
    if done.returncode != 0 or not lines:
        return None
    patterns = [line for line in lines[1:] if not line.startswith("#")]
    if patterns == ["--skip"]:
        return []
    return patterns or None


def digest(root, output):
    log = LOG_LINE.search(output)
    run = subprocess.run([sys.executable, "-I", f"{root}/tools/build/build_digest.py", log.group(1)], capture_output=True, text=True) if log else None
    text = run.stdout if run and run.returncode == 0 and run.stdout.strip() else output
    lines = [line.strip() for line in text.splitlines() if line.strip() and not line.startswith(WRAPPER_LINES)]
    shown = [line[:LINE_WIDTH] for line in lines[:DIGEST_LINES]]
    return " | ".join(shown) + (f" (+{len(lines) - DIGEST_LINES} more)" if len(lines) > DIGEST_LINES else "")


def job(root, path, gen):
    path = Path(path)
    time.sleep(float(os.environ.get("FRESENCE_SAVE_CHECK_DEBOUNCE", DEBOUNCE_SECONDS)))
    state = read_state(path)
    if state.get("gen") != int(gen):
        return
    module, source_set = SOURCE.match(state["file"]).groups()
    if source_set in ("test", "commonTest", "jvmTest"):
        sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "test"))
        from impact_map import parsed_test_patterns
        task = ":core:test" if module == "core" else f":{module}:jvmTest"
        patterns = parsed_test_patterns(root, state["file"])
    else:
        suite = "core" if module == "core" else "ui"
        task = ":core:test" if suite == "core" else ":screens:jvmTest"
        patterns = select(root, main_checkout(root), suite)
    if patterns is None:
        with locked(path):
            if read_state(path).get("gen") == int(gen):
                write_state(path, {**state, "status": "skipped", "text": "no selection"})
        return
    args = [FAIL_FAST, task, *[a for p in patterns for a in ("--tests", p)]] if patterns else [task + "Classes"]
    started = time.time()
    env = {**os.environ, "FRESENCE_OFFLOAD_OFF": "1", "FRESENCE_SAVE_JOB": "1", "FRESENCE_SEED_OFF": "1", "FRESENCE_CORE_SPREAD": "off"}
    done = subprocess.run([f"{root}/tools/build/gradle", *args], capture_output=True, text=True, env=env, cwd=root)
    output = done.stdout + done.stderr
    seconds = round(time.time() - started)
    if read_state(path).get("gen") != int(gen):
        return
    if done.returncode == 0:
        what = f"{sum(not p.endswith('$*') for p in patterns)} classes" if patterns else "compile"
        result = {"status": "green", "text": f"save-check: {what} green in {seconds} s ({state.get('file')})"}
    elif done.returncode == 3 or GIVING_UP.search(output):
        result = {"status": "skipped", "text": "build queue busy"}
    else:
        result = {"status": "red", "text": f"save-check: red in {seconds} s ({state.get('file')}): {digest(root, output)}"}
    with locked(path):
        if read_state(path).get("gen") == int(gen):
            write_state(path, {**state, **result, "done": time.time(), "seconds": seconds})


def main(argv):
    if argv[0] != "show" and os.environ.get("FRESENCE_SAVE_CHECK") == "0":
        return
    if argv[0] == "job":
        job(argv[1], argv[2], argv[3])
        return
    try:
        hook = json.load(sys.stdin)
    except ValueError:
        return
    if argv[0] == "save":
        save(hook, os.environ.copy())
    elif argv[0] == "show":
        show(hook)


if __name__ == "__main__":
    main(sys.argv[1:])
