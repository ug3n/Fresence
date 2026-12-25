# /// script
# requires-python = ">=3.11"
# ///
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time
import unittest


HOOKS = Path(__file__).resolve().parents[1] / "hooks"


class RelayPolicyTest(unittest.TestCase):
    def test_relay_coordinators_wait_for_notifications_without_wake_timers_or_empty_replies(self):
        root = Path.home()
        for path in (".claude/agents/orchestrator.md", ".claude/skills/orchestrate/SKILL.md"):
            with self.subTest(path=path):
                text = (root / path).read_text()
                self.assertIn("wait for task notifications", text)
                self.assertIn("nothing new gets no reply text", text)
                self.assertNotIn("background Bash `sleep`", text)
                self.assertNotIn("background Bash until-loop", text)


class LaneCapTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.codex = tempfile.TemporaryDirectory()
        self.addCleanup(self.codex.cleanup)
        self.env = dict(
            os.environ, FRESENCE_LANES_DIR=self.tmp.name, FRESENCE_LANES="2", FRESENCE_CODEX_JOBS=self.codex.name,
            FRESENCE_LIMITS_FILE=str(Path(self.tmp.name) / "no-limits.json"),
            FRESENCE_PROJECTS_DIR=str(Path(self.codex.name) / "projects"),
            FRESENCE_SESSIONS_DIR=str(Path(self.codex.name) / "sessions"),
        )
        common = subprocess.run(
            ["git", "-C", HOOKS, "rev-parse", "--path-format=absolute", "--git-common-dir"],
            text=True, capture_output=True, check=True,
        ).stdout.strip()
        self.main = str(Path(common).parent)

    def session(self, session_id, pid=None, cwd=None, started=None):
        pid = pid or os.getpid()
        stat = Path(f"/proc/{pid}/stat")
        proc_start = stat.read_text().rsplit(")", 1)[1].split()[19] if stat.exists() else "1"
        sessions = Path(self.env["FRESENCE_SESSIONS_DIR"])
        sessions.mkdir(exist_ok=True)
        (sessions / f"{session_id}.json").write_text(json.dumps({
            "pid": pid, "sessionId": session_id, "cwd": cwd or self.main, "procStart": proc_start,
            "startedAt": int((started or time.time() - 36000) * 1000),
        }))

    def transcript(self, agent_id, session_id="s1", agent_type="general-purpose", silent=0, project=None, **meta):
        slug = re.sub(r"[^A-Za-z0-9]", "-", project or self.main)
        directory = Path(self.env["FRESENCE_PROJECTS_DIR"]) / slug / session_id / "subagents"
        directory.mkdir(parents=True, exist_ok=True)
        (directory / f"agent-{agent_id}.meta.json").write_text(json.dumps({"agentType": agent_type} | meta))
        log = directory / f"agent-{agent_id}.jsonl"
        log.write_text("{}\n")
        written = time.time() - silent
        os.utime(log, (written, written))

    def assertLanes(self, count):
        self.env["FRESENCE_LANES"] = "1"
        result = self.spawn()
        if count:
            self.assertIn(f"{count} agents and 0 Codex jobs", result.stderr)
        else:
            self.assertEqual(result.returncode, 0, result.stderr)

    def test_an_agent_whose_stop_was_refused_still_counts(self):
        self.session("s1")
        for agent_id, agent_type in (("a1", "general-purpose"), ("o1", "orchestrator")):
            self.start(agent_id, agent_type)
            self.transcript(agent_id, agent_type=agent_type)
            self.hook("SubagentStop", agent_id=agent_id)
        self.assertLanes(1)
        self.env["FRESENCE_RELAYS"] = "1"
        self.assertIn("1 orchestrators are already running", self.spawn("orchestrator").stderr)

    def test_a_finished_or_stopped_or_read_only_agent_takes_no_place(self):
        self.session("s1")
        self.start("done")
        self.transcript("done", finished=True)
        self.transcript("killed", stoppedByUser=True)
        self.transcript("reader", agent_type="Explore")
        self.assertLanes(0)

    def test_a_dead_agent_does_not_hold_a_place(self):
        self.session("gone", pid=2**22 + 7)
        self.start("crashed")
        self.transcript("crashed", "gone", silent=900)
        self.session("live")
        self.transcript("hung", "live", silent=4 * 3600)
        self.session("resumed", started=time.time() - 60)
        self.transcript("before-resume", "resumed", silent=900)
        self.transcript("interrupted", "live")
        log = next(Path(self.env["FRESENCE_PROJECTS_DIR"]).rglob("agent-interrupted.jsonl"))
        interrupt = {"content": [{"type": "text", "text": "[Request interrupted by user]"}]}
        log.write_text(json.dumps({"type": "user", "message": interrupt}, separators=(",", ":")) + "\n")
        self.assertLanes(0)

    def test_a_long_agent_keeps_its_place_past_three_hours(self):
        self.session("s1")
        self.start("a1")
        self.transcript("a1", silent=1200)
        old = time.time() - 4 * 3600
        os.utime(Path(self.tmp.name) / "a1", (old, old))
        self.assertLanes(1)

    def test_an_agent_still_writing_counts_without_a_session_record(self):
        self.transcript("a1", "cleared")
        self.assertLanes(1)

    def test_agents_of_another_project_take_no_place(self):
        other = self.main + "-notes"
        self.session("s1", cwd=other)
        self.transcript("a1", project=other, silent=900)
        self.transcript("a2", project="/elsewhere/project")
        self.assertLanes(0)

    def hook(self, event, **fields):
        return subprocess.run(
            [HOOKS / "lane-cap"], input=json.dumps({"hook_event_name": event, **fields}), env=self.env, text=True,
            capture_output=True,
        )

    def start(self, agent_id, agent_type="general-purpose"):
        self.assertEqual(self.hook("SubagentStart", agent_id=agent_id, agent_type=agent_type).returncode, 0)

    def spawn(self, subagent_type=None):
        tool_input = {"prompt": "do it"} | ({"subagent_type": subagent_type} if subagent_type else {})
        return self.hook("PreToolUse", tool_name="Agent", tool_input=tool_input)

    def test_a_lane_past_the_limit_is_refused_with_the_count_and_the_limit(self):
        self.start("a1")
        self.assertEqual(self.spawn().returncode, 0)
        self.start("a2")
        refused = self.spawn()
        self.assertEqual(refused.returncode, 2)
        self.assertIn("2 agents and 0 Codex jobs are already working and this box builds for 2", refused.stderr)

    def test_a_finished_lane_frees_its_place(self):
        self.start("a1")
        self.start("a2")
        self.hook("SubagentStop", agent_id="a1")
        self.assertEqual(self.spawn().returncode, 0)

    def test_read_only_agents_neither_take_a_place_nor_wait_for_one(self):
        self.start("e1", "Explore")
        self.start("s1", "scout")
        self.start("a1")
        self.assertEqual(self.spawn().returncode, 0)
        self.start("a2")
        self.assertEqual(self.spawn("Explore").returncode, 0)
        self.assertEqual(self.spawn("general-purpose").returncode, 2)

    def test_an_orchestrator_does_not_take_the_place_of_its_own_lane(self):
        self.start("o1", "orchestrator")
        self.start("a1")
        self.assertEqual(self.spawn().returncode, 0)

    def test_a_lane_that_never_reported_its_stop_is_forgotten_after_three_hours(self):
        self.start("a1")
        self.start("a2")
        old = time.time() - 4 * 3600
        os.utime(Path(self.tmp.name) / "a1", (old, old))
        self.assertEqual(self.spawn().returncode, 0)

    def test_an_agent_id_cannot_name_a_file_outside_the_lanes_directory(self):
        self.start("../../escape")
        self.assertEqual(sorted(p.name for p in Path(self.tmp.name).iterdir()), ["escape", "relays"])

    def codex_job(self, name, pid, status="running", root=None):
        jobs = Path(self.codex.name) / name / "jobs"
        jobs.mkdir(parents=True, exist_ok=True)
        root = root or str(HOOKS.parents[1] / "unsynced" / "wt" / name)
        (jobs / "task.json").write_text(json.dumps({"status": status, "pid": pid, "workspaceRoot": root}))

    def test_a_running_codex_job_of_this_repo_takes_a_lane(self):
        self.start("a1")
        self.codex_job("readings", os.getpid())
        refused = self.spawn()
        self.assertEqual(refused.returncode, 2)
        self.assertIn("1 agents and 1 Codex jobs", refused.stderr)

    def test_a_codex_job_whose_process_is_gone_or_finished_or_elsewhere_takes_no_lane(self):
        self.start("a1")
        self.codex_job("dead", 2**22 + 7)
        self.codex_job("done", os.getpid(), status="completed")
        self.codex_job("other", os.getpid(), root="/elsewhere/project")
        self.assertEqual(self.spawn().returncode, 0)

    def test_a_third_relay_is_refused_while_two_orchestrators_run(self):
        self.start("o1", "orchestrator")
        self.assertEqual(self.spawn("orchestrator").returncode, 0)
        self.start("o2", "orchestrator")
        refused = self.spawn("orchestrator")
        self.assertEqual(refused.returncode, 2)
        self.assertIn("2 orchestrators are already running", refused.stderr)
        self.hook("SubagentStop", agent_id="o1")
        self.assertEqual(self.spawn("orchestrator").returncode, 0)

    def test_limits_saved_on_the_board_apply_unless_the_environment_sets_them(self):
        limits = Path(self.codex.name) / "limits.json"
        limits.write_text(json.dumps({"relays": 1, "lanes": 3}))
        self.env = {k: v for k, v in self.env.items() if k != "FRESENCE_LANES"} | {"FRESENCE_LIMITS_FILE": str(limits)}
        self.start("o1", "orchestrator")
        self.assertIn("this box takes 1", self.spawn("orchestrator").stderr)
        self.start("a1")
        self.start("a2")
        self.assertEqual(self.spawn().returncode, 0)
        self.start("a3")
        self.assertIn("this box builds for 3", self.spawn().stderr)

    def test_orchestrators_do_not_count_against_the_lanes(self):
        self.start("o1", "orchestrator")
        self.start("o2", "orchestrator")
        self.start("a1")
        self.assertEqual(self.spawn().returncode, 0)


class SubagentRulesTest(unittest.TestCase):
    def test_the_rules_arrive_as_context_of_the_subagent(self):
        out = subprocess.run([HOOKS / "subagent-rules"], input="{}", text=True, capture_output=True, check=True).stdout
        output = json.loads(out)["hookSpecificOutput"]
        self.assertEqual(output["hookEventName"], "SubagentStart")
        for rule in ("heredoc", "waiter loops", "tools/build/gradle", "git stash", "COMMIT_PATHS", "tools/test/verify --wait"):
            self.assertIn(rule, output["additionalContext"])
        self.assertIn("return the request id", output["additionalContext"])
        self.assertIn("only when explicitly asked to wait", output["additionalContext"])


class LaneBuildRulesTest(unittest.TestCase):
    def call(self, command, agent="a1", **tool_input):
        payload = {"tool_name": "Bash", "cwd": str(HOOKS), "tool_input": {"command": command, **tool_input}}
        if agent:
            payload["agent_id"] = agent
        return subprocess.run([HOOKS / "no-gradlew"], input=json.dumps(payload), text=True, capture_output=True)

    def assertRefused(self, result, mention):
        self.assertEqual(result.returncode, 2, result.stderr)
        self.assertIn(mention, result.stderr)

    def assertPasses(self, result):
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_a_lane_build_with_offload_off_is_refused_and_names_the_alternative(self):
        self.assertRefused(self.call("FRESENCE_OFFLOAD_OFF=1 tools/build/gradle :screens:jvmTest", run_in_background=True), "free host")

    def test_a_phone_or_stand_run_keeps_offload_off(self):
        stand = "ANDROID_SERIAL=x FRESENCE_OFFLOAD_OFF=1 FRESENCE_STAND_URL=http://10.0.2.2:18080 tools/build/gradle :core:test --rerun"
        self.assertPasses(self.call(stand, run_in_background=True))

    def test_the_main_session_is_never_refused(self):
        for command in ("FRESENCE_OFFLOAD_OFF=1 tools/build/gradle :screens:jvmTest", "tools/test/verify", "tools/build/gradle :core:test"):
            with self.subTest(command=command):
                self.assertPasses(self.call(command, agent=None))

    def test_a_blocking_verify_in_a_lane_is_refused_in_favour_of_submit(self):
        self.assertRefused(self.call("tools/test/verify client/ui/screens/A.kt"), "--submit")
        self.assertRefused(self.call("git commit -q -m x && tools/test/verify client/ui/screens/A.kt"), "--submit")

    def test_submit_wait_on_and_the_probe_of_verify_pass(self):
        for command in (
            "tools/test/verify --submit client/ui/screens/A.kt",
            "tools/test/verify --wait 20261220-1",
            "tools/test/verify --on abc123 -- :screens:jvmTest",
            "FRESENCE_VERIFY_PROBE=1 tools/test/verify client/ui/screens/A.kt",
        ):
            with self.subTest(command=command):
                self.assertPasses(self.call(command))

    def test_a_foreground_test_or_assemble_build_without_a_timeout_is_refused(self):
        for command in ("tools/build/gradle :screens:jvmTest --tests '*A*'", "tools/build/gradle :androidApp:assembleDev", "tools/run/android build", "tools/build/gradle :screens:lintAndroidMain"):
            with self.subTest(command=command):
                self.assertRefused(self.call(command), "run_in_background")

    def test_a_build_in_the_background_or_with_an_explicit_timeout_passes(self):
        self.assertPasses(self.call("tools/build/gradle :screens:jvmTest", run_in_background=True))
        self.assertPasses(self.call("tools/build/gradle :screens:jvmTest", timeout=600000))
        self.assertPasses(self.call("tools/run/android build", timeout=600000))

    def test_short_and_unrelated_commands_pass_in_the_foreground(self):
        for command in ("tools/build/gradle :screens:ktlintCheck", "tools/build/gradle --stop", "tools/build/gradle :screens:compileAndroidMain", "tools/run/android status", "rg tools/test/verify docs", "git commit -m 'run tools/build/gradle :screens:jvmTest'"):
            with self.subTest(command=command):
                self.assertPasses(self.call(command))


if __name__ == "__main__":
    unittest.main()
