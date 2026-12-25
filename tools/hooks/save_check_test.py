# /// script
# requires-python = ">=3.11"
# ///
import contextlib
import importlib.util
import io
import json
import os
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

TOOL = Path(__file__).resolve().parent / "save_check.py"
SOURCE = "client/ui/screens/src/commonMain/kotlin/Foo.kt"
FAKE_SELECT = """import os, sys
if os.environ.get("EXPECT_SUITE"):
    assert sys.argv[sys.argv.index("--suite") + 1] == os.environ["EXPECT_SUITE"]
print("2 classes")
for line in os.environ.get("FAKE_PATTERNS", "FooTest\\nBarTest").split("\\n"):
    print(line)
"""
FAKE_DIGEST = """print("failed tests:")
print("Execution failed for task ':screens:jvmTest'.")
print("  FooTest > bar FAILED")
print("    expected 1 but was 2")
"""
FAKE_GRADLE ="""#!/bin/sh
[ "$FRESENCE_SAVE_JOB" = 1 ] && [ "$FRESENCE_SEED_OFF" = 1 ] || exit 9
echo "$@" >> "$FAKE_CALLS"
sleep "${FAKE_SECONDS:-0}"
if [ -n "$FAKE_RED" ]; then
  echo "> Task :screens:compileKotlinJvm"
  echo "> Task :screens:jvmTest FAILED"
  echo "tools/build/gradle: failed (exit 1) in 3s, waited 0s, on here, log /tmp/fake-run.log" >&2
  exit 1
fi
if [ -n "$FAKE_BUSY" ]; then
  echo "tools/build/gradle: no slot in 30s, giving up" >&2
  exit 1
fi
echo "tools/build/gradle: passed in 3s, log /x" >&2
"""


class SaveCheckTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        for args in (["init", "-q"], ["-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "i"]):
            subprocess.run(["git", "-C", str(self.root), *args], check=True)
        for folder in ("tools/test", "tools/build"):
            (self.root / folder).mkdir(parents=True)
        (self.root / "tools/test/impact_map.py").write_text(FAKE_SELECT)
        (self.root / "tools/build/build_digest.py").write_text(FAKE_DIGEST)
        gradle = self.root / "tools/build/gradle"
        gradle.write_text(FAKE_GRADLE)
        gradle.chmod(0o755)
        self.calls = self.root / "calls.txt"
        self.env = {**os.environ, "FAKE_CALLS": str(self.calls), "FRESENCE_SAVE_CHECK_DEBOUNCE": "0.5"}
        self.env.pop("FRESENCE_SAVE_CHECK", None)

    def tearDown(self):
        self.tmp.cleanup()

    def load_tool(self):
        spec = importlib.util.spec_from_file_location("save_check_under_test", TOOL)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module

    def payload(self, file, event, session="s1"):
        (self.root / file).parent.mkdir(parents=True, exist_ok=True)
        (self.root / file).touch()
        return {"session_id": session, "cwd": str(self.root), "hook_event_name": event,
                "tool_input": {"file_path": f"{self.root}/{file}"}}

    def hook(self, command, session="s1", file=SOURCE, event="PostToolUse", env=None):
        payload = self.payload(file, event, session)
        done = subprocess.run([sys.executable, "-I", str(TOOL), command], input=json.dumps(payload), capture_output=True,
                              text=True, env=env or self.env, check=True)
        return done.stdout

    def state(self, session="s1"):
        return json.loads((self.root / f"unsynced/check/save/{session}-.json").read_text())

    def wait_done(self, session="s1"):
        deadline = time.time() + 15
        while time.time() < deadline:
            try:
                if self.state(session)["status"] != "pending":
                    return self.state(session)
            except (OSError, ValueError):
                pass
            time.sleep(0.05)
        self.fail("no verdict in 15 s")

    def runs(self):
        return self.calls.read_text().splitlines() if self.calls.exists() else []

    def test_save_gives_one_verdict_with_class_count(self):
        self.hook("save")
        self.wait_done()
        text = json.loads(self.hook("show"))["hookSpecificOutput"]["additionalContext"]
        self.assertRegex(text, r"^save-check: 2 classes green in \d+ s")
        self.assertEqual(self.runs(), ["-Dfresence.failFast=1 :screens:jvmTest --tests FooTest --tests BarTest"])

    def test_verdict_is_shown_once(self):
        self.hook("save")
        self.wait_done()
        self.assertTrue(self.hook("show"))
        self.assertEqual(self.hook("show"), "")
        self.assertEqual(self.hook("show", event="UserPromptSubmit"), "")

    def test_core_edits_check_the_core_classpath(self):
        self.env["EXPECT_SUITE"] = "core"
        self.hook("save", file="client/engine/core/src/main/kotlin/Feed.kt")
        self.assertEqual(self.wait_done()["status"], "green")
        self.assertEqual(self.runs(), ["-Dfresence.failFast=1 :core:test --tests FooTest --tests BarTest"])

    def test_a_media_test_edit_checks_that_file_without_running_the_ui_suite(self):
        file = "client/ui/media/src/commonTest/kotlin/ViewerTest.kt"
        (self.root / file).parent.mkdir(parents=True)
        (self.root / file).write_text("package app.media\ninternal class ViewerTest {}\n")
        self.hook("save", file=file)
        self.assertEqual(self.wait_done()["status"], "green")
        self.assertEqual(self.runs(), ["-Dfresence.failFast=1 :media:jvmTest --tests app.media.ViewerTest --tests app.media.ViewerTest$*"])

    def test_only_the_coordinator_collects_each_finished_submit_once(self):
        folder = self.root / "unsynced/check/submit"
        pending = folder / "sessions/s1"
        pending.mkdir(parents=True)
        (pending / "req").touch()
        self.assertEqual(self.hook("show"), "")
        result = {"id": "req", "exit": 1, "message": "presubmit red at abc"}
        (folder / "req.verdict.json").write_text(json.dumps(result))
        self.assertEqual(self.hook("show", session="s2"), "")
        hook = self.payload(SOURCE, "PostToolUse")
        with contextlib.redirect_stdout(io.StringIO()) as output:
            self.load_tool().show({**hook, "agent_id": "worker"})
        self.assertEqual(output.getvalue(), "")
        self.env["FRESENCE_SAVE_CHECK"] = "0"
        message = json.loads(self.hook("show", event="UserPromptSubmit"))["hookSpecificOutput"]["additionalContext"]
        self.assertIn("req exit 1: presubmit red at abc", message)
        self.assertEqual(self.hook("show"), "")

    def test_pending_job_shows_nothing(self):
        self.hook("save")
        self.assertEqual(self.hook("show"), "")
        self.wait_done()

    def test_two_saves_inside_the_debounce_run_one_job(self):
        self.hook("save")
        self.hook("save")
        self.wait_done()
        time.sleep(1)
        self.assertEqual(len(self.runs()), 1)

    def test_save_during_a_run_cancels_it_and_only_the_new_verdict_shows(self):
        self.env["FAKE_SECONDS"] = "3"
        self.hook("save")
        deadline = time.time() + 10
        while not self.runs() and time.time() < deadline:
            time.sleep(0.05)
        self.env["FAKE_SECONDS"] = "0"
        self.hook("save")
        self.wait_done()
        time.sleep(1)
        self.assertEqual(len(self.runs()), 2)
        self.assertEqual(self.hook("show").count("save-check"), 1)

    def test_red_verdict_names_the_failure(self):
        self.env["FAKE_RED"] = "1"
        self.hook("save")
        self.wait_done()
        text = json.loads(self.hook("show"))["hookSpecificOutput"]["additionalContext"]
        self.assertIn("save-check: red", text)
        self.assertIn("FooTest > bar FAILED", text)
        self.assertIn("expected 1 but was 2", text)
        self.assertNotIn("> Task", text)
        self.assertNotIn("Execution failed", text)

    def test_show_racing_a_save_does_not_swallow_the_new_verdict(self):
        self.hook("save")
        self.wait_done()
        module = self.load_tool()
        real_read, slow = module.read_state, [True]

        def read_then_wait(path):
            state = real_read(path)
            if slow:
                slow.clear()
                time.sleep(1)
            return state

        module.read_state = read_then_wait
        self.env["FAKE_SECONDS"] = "2"
        payload = self.payload(SOURCE, "PostToolUse")
        with contextlib.redirect_stdout(io.StringIO()):
            shower = threading.Thread(target=module.show, args=(payload,))
            shower.start()
            time.sleep(0.3)
            module.save(payload, self.env)
            shower.join()
        deadline = time.time() + 15
        while len(self.runs()) < 2 and time.time() < deadline:
            time.sleep(0.05)
        self.assertEqual(len(self.runs()), 2)
        self.assertEqual(self.wait_done()["status"], "green")
        self.assertIn("save-check", self.hook("show"))

    def test_busy_queue_is_not_shown(self):
        self.env["FAKE_BUSY"] = "1"
        self.hook("save")
        self.assertEqual(self.wait_done()["status"], "skipped")
        self.assertEqual(self.hook("show"), "")

    def test_whole_suite_selection_runs_nothing(self):
        self.env["FAKE_PATTERNS"] = ""
        self.hook("save")
        self.assertEqual(self.wait_done()["status"], "skipped")
        self.assertEqual(self.runs(), [])

    def test_no_pattern_selection_compiles_only(self):
        self.env["FAKE_PATTERNS"] = "--skip"
        self.hook("save")
        self.wait_done()
        self.assertEqual(self.runs(), [":screens:jvmTestClasses"])
        self.assertIn("compile green", self.hook("show"))

    def test_opt_out_starts_nothing(self):
        env = {**self.env, "FRESENCE_SAVE_CHECK": "0"}
        self.hook("save", env=env)
        time.sleep(1.2)
        self.assertEqual(self.runs(), [])
        self.assertFalse((self.root / "unsynced").exists())
        self.assertEqual(self.hook("show", env=env), "")

    def test_other_files_start_nothing(self):
        for file in ("README.md", "client/ui/screens/src/androidMain/kotlin/Foo.kt", "client/apps/android/src/main/kotlin/Foo.kt", "dev/tools/x.kt"):
            self.hook("save", file=file)
        time.sleep(1.2)
        self.assertEqual(self.runs(), [])

    def test_sessions_keep_their_own_verdicts(self):
        self.hook("save", session="a")
        self.wait_done("a")
        self.assertEqual(self.hook("show", session="b"), "")
        self.assertTrue(self.hook("show", session="a"))


if __name__ == "__main__":
    unittest.main()
