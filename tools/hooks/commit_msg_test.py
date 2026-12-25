#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.11"
# ///
"""Tests of tools/hooks/commit-msg and the leak scan of tools/hooks/pre-commit: uv run tools/hooks/commit_msg_test.py"""
import datetime
import json
import os
import subprocess
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

HOOK = Path(__file__).resolve().parent / "commit-msg"
PRE_COMMIT = Path(__file__).resolve().parent / "pre-commit"
HOT_HOOK = Path(__file__).resolve().parent / "hot_code_warn.py"
ROOT = "Root-Cause: the bar read two sources, one source now"
FIX = "fix(ui): the bar stays put\n\n" + ROOT + "\nStructural: none - one-off\n{}"
STAGED = "client/ui/screens/src/commonMain/Bar.kt"
TEST = "client/ui/screens/src/jvmTest/BarTest.kt"


class Repo(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.pick_state = Path(tmp.name) / "pick"
        self.pick_state.mkdir()
        env = mock.patch.dict(os.environ, {
            "GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_SYSTEM": "/dev/null",
            "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t", "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@t",
            "PICK_STATE_DIR": str(self.pick_state),
        })
        env.start()
        self.addCleanup(env.stop)
        self.root = Path(tmp.name) / "repo"
        self.root.mkdir()
        self.written = 0
        self.git("init", "-q", "-b", "master")

    def git(self, *args):
        return subprocess.run(["git", "-C", str(self.root), *args], check=True, capture_output=True, text=True).stdout

    def commit(self, message, *paths):
        for path in paths:
            target = self.root / path
            target.parent.mkdir(parents=True, exist_ok=True)
            self.written += 1
            target.write_text(f"{message} {self.written}")
            self.git("add", path)
        self.git("commit", "-q", "-m", message)
        return self.git("rev-parse", "HEAD").strip()

    def commit_files(self, message, files):
        for path, text in files.items():
            target = self.root / path
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(text)
            self.git("add", path)
        self.git("commit", "-q", "-m", message)

    def hook(self, message, *staged):
        for path in staged:
            target = self.root / path
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text("changed")
            self.git("add", path)
        file = self.root / "msg"
        file.write_text(message)
        return subprocess.run([str(HOOK), str(file)], cwd=self.root, capture_output=True, text=True)


class RegressedBy(Repo):
    def setUp(self):
        super().setUp()
        self.origin = self.commit("feat(ui): the bar", "client/ui/screens/src/commonMain/Origin.kt")
        self.git("switch", "-q", "-c", "lane")
        self.off_master = self.commit("feat(ui): not landed", "client/ui/screens/src/commonMain/Lane.kt")

    def test_a_trailer_naming_a_commit_on_master_passes(self):
        done = self.hook(FIX.format(f"Regressed-By: {self.origin}"), STAGED, TEST)
        self.assertEqual((0, ""), (done.returncode, done.stderr))

    def test_an_abbreviated_sha_on_master_passes(self):
        self.assertEqual(0, self.hook(FIX.format(f"Regressed-By: {self.origin[:9]}"), STAGED, TEST).returncode)

    def test_a_trailer_naming_a_commit_off_master_is_refused(self):
        done = self.hook(FIX.format(f"Regressed-By: {self.off_master}"), STAGED, TEST)
        self.assertEqual(1, done.returncode)
        self.assertIn("is not a commit on master", done.stderr)

    def test_a_trailer_naming_nothing_is_refused(self):
        for value in ("0123456789abcdef0123456789abcdef01234567", "", "not-a-sha"):
            self.assertEqual(1, self.hook(FIX.format(f"Regressed-By: {value}"), STAGED, TEST).returncode, value)

    def test_a_fix_without_the_trailer_still_passes_with_its_test(self):
        self.assertEqual(0, self.hook(FIX.format(""), STAGED, TEST).returncode)

    def test_a_fix_of_code_without_a_root_cause_is_refused(self):
        done = self.hook("fix(ui): the bar stays put\n\nNo-Test: visual", STAGED)
        self.assertEqual(1, done.returncode)
        self.assertIn("Root-Cause", done.stderr)

    def test_a_fix_of_docs_needs_no_root_cause(self):
        self.assertEqual(0, self.hook("fix(docs): typo", "docs/note.md").returncode)

    def test_the_trailer_on_a_commit_that_is_not_a_fix_is_checked_too(self):
        self.assertEqual(1, self.hook(f"docs: note\n\nRegressed-By: {self.off_master}", "docs/note.md").returncode)


class Structural(Repo):
    def setUp(self):
        super().setUp()
        self.commit("feat(ui): the bar", "client/ui/screens/src/commonMain/Origin.kt")

    def fix(self, *trailers):
        return self.hook("fix(ui): the bar stays put\n\n" + ROOT + "\n" + "\n".join(trailers), STAGED, TEST)

    def fake_gh(self, output, code=0):
        bin_dir = self.root.parent / "bin"
        bin_dir.mkdir(exist_ok=True)
        gh = bin_dir / "gh"
        gh.write_text(f"#!/bin/sh\necho '{output}'\nexit {code}\n")
        gh.chmod(0o755)
        patch = mock.patch.dict(os.environ, {"PATH": f"{bin_dir}:{os.environ['PATH']}"})
        patch.start()
        self.addCleanup(patch.stop)

    def test_a_fix_without_the_trailer_is_refused(self):
        done = self.fix()
        self.assertEqual(1, done.returncode)
        self.assertIn("Structural", done.stderr)

    def test_done_and_none_with_a_reason_pass(self):
        for value in ("done", "none - the contract is already one source"):
            self.assertEqual(0, self.fix(f"Structural: {value}").returncode, value)

    def test_a_malformed_value_is_refused(self):
        for value in ("", "none", "none -", "later", "#", "#abc", "maybe #12"):
            self.assertEqual(1, self.fix(f"Structural: {value}").returncode, value)

    def test_an_open_issue_passes(self):
        self.fake_gh("OPEN")
        self.assertEqual((0, ""), (lambda d: (d.returncode, d.stderr))(self.fix("Structural: #12")))

    def test_a_closed_issue_is_refused(self):
        self.fake_gh("CLOSED")
        done = self.fix("Structural: #12")
        self.assertEqual(1, done.returncode)
        self.assertIn("not OPEN", done.stderr)

    def test_an_unknown_issue_is_refused(self):
        self.fake_gh("GraphQL: Could not resolve to an Issue with the number of 99999.", 1)
        self.assertEqual(1, self.fix("Structural: #99999").returncode)

    def test_an_issue_is_not_checked_when_gh_cannot_answer(self):
        self.fake_gh("error connecting to api.github.com", 1)
        self.assertEqual(0, self.fix("Structural: #12").returncode)

    def test_a_fix_of_docs_needs_no_structural(self):
        self.assertEqual(0, self.hook("fix(docs): typo", "docs/note.md").returncode)


BAR = "client/ui/card/src/commonMain/kotlin/Bar.kt"
BAZ = "client/ui/card/src/commonMain/kotlin/Baz.kt"
OTHER = "client/ui/screens/src/commonMain/kotlin/Other.kt"


class ApproachGate(Repo):
    def setUp(self):
        super().setUp()
        self.commit("feat(card): the bar", BAR, BAZ)

    def answer(self, pick_id, outcome="chosen", age_days=0, saved_only=False, paths=("client/ui/card/",), evidence=("unsynced/cause.log",)):
        spec = {"question": "which approach", "options": ["a", "b"]}
        if paths is not None:
            spec["paths"] = list(paths)
        if evidence is not None:
            spec["evidence"] = list(evidence)
            for name in evidence:
                if name.startswith("unsynced/"):
                    (self.root / name).parent.mkdir(parents=True, exist_ok=True)
                    (self.root / name).write_text("frame 12: the stage state is read twice\n")
        when = (datetime.datetime.now() - datetime.timedelta(days=age_days)).isoformat(timespec="seconds")
        body = json.dumps({"outcome": outcome, "choice": ["a"] if outcome == "chosen" else [], "time": when})
        if not saved_only:
            (self.pick_state / f"{pick_id}.json").write_text(json.dumps(spec))
            (self.pick_state / f"{pick_id}.answer.json").write_text(body)
            return
        evidence = self.root / "unsynced/pick" / pick_id
        evidence.mkdir(parents=True)
        (evidence / "spec.json").write_text(json.dumps(spec))
        (evidence / "answer.json").write_text(body)
        (self.pick_state / "saved").mkdir(exist_ok=True)
        (self.pick_state / "saved" / pick_id).write_text(str(self.root))

    def fixes(self, count):
        for n in range(count):
            self.commit(f"fix(card): patch {n}", BAR, BAZ)

    def stage_fix(self, *trailers):
        return self.hook(FIX.format("\n".join(trailers)), BAR, BAZ, TEST)

    def test_the_third_fix_on_the_same_files_is_stopped_naming_files_count_and_commits(self):
        self.fixes(2)
        done = self.stage_fix()
        self.assertEqual(1, done.returncode)
        for text in ("Bar.kt", "Baz.kt", "2 earlier fixes", "fix(card): patch 0", "fix(card): patch 1", "approach review", "pick"):
            self.assertIn(text, done.stderr)
        self.assertRegex(done.stderr, r"[0-9a-f]{7,} fix\(card\): patch 1")

    def test_the_second_fix_passes(self):
        self.fixes(1)
        self.assertEqual((0, ""), (lambda d: (d.returncode, d.stderr))(self.stage_fix()))

    def test_fixes_of_other_files_do_not_count(self):
        self.fixes(3)
        self.assertEqual(0, self.hook(FIX.format(""), OTHER, TEST).returncode)

    def test_one_shared_file_of_two_staged_does_not_count(self):
        self.fixes(3)
        self.assertEqual(0, self.hook(FIX.format(""), BAR, OTHER, TEST).returncode)

    def test_a_single_staged_file_counts_when_earlier_fixes_touched_it(self):
        self.fixes(2)
        self.assertEqual(1, self.hook(FIX.format(""), BAR, TEST).returncode)

    def test_test_and_resource_files_do_not_count(self):
        for n in range(3):
            self.commit(f"fix(card): patch {n}", TEST, "client/ui/card/src/commonMain/composeResources/values/strings.xml")
        self.assertEqual(0, self.hook(FIX.format(""), TEST, "client/ui/card/src/commonMain/composeResources/values/strings.xml").returncode)

    def test_fixes_older_than_14_days_do_not_count(self):
        with mock.patch.dict(os.environ, {"GIT_COMMITTER_DATE": "2020-01-01T00:00:00", "GIT_AUTHOR_DATE": "2020-01-01T00:00:00"}):
            self.fixes(3)
        self.assertEqual(0, self.stage_fix().returncode)

    def test_commits_that_are_not_fixes_do_not_count_and_are_not_stopped(self):
        for n in range(4):
            self.commit(f"feat(card): step {n}", BAR, BAZ)
        self.assertEqual(0, self.stage_fix().returncode)
        self.fixes(3)
        done = self.hook("feat(card): another step", BAR, BAZ)
        self.assertEqual((0, ""), (done.returncode, done.stderr))

    def test_a_valid_page_answer_releases_the_stop(self):
        self.fixes(3)
        self.answer("20261218T101010-1")
        done = self.stage_fix("Approach-Ok: pick:20261218T101010-1")
        self.assertEqual((0, ""), (done.returncode, done.stderr))

    def test_an_answer_kept_in_the_tree_after_pick_pruned_its_state_releases_too(self):
        self.fixes(3)
        self.answer("20261218T101010-2", saved_only=True)
        self.assertEqual(0, self.stage_fix("Approach-Ok: pick:20261218T101010-2").returncode)

    def test_a_missing_pick_id_is_refused(self):
        self.fixes(3)
        done = self.stage_fix("Approach-Ok: pick:20261218T101010-3")
        self.assertEqual(1, done.returncode)
        self.assertIn("not a page answer with outcome chosen", done.stderr)

    def test_a_pick_answer_that_is_not_chosen_is_refused(self):
        self.fixes(3)
        for n, outcome in enumerate(("notes", "none", "skip")):
            self.answer(f"20261218T101010-{4 + n}", outcome)
            self.assertEqual(1, self.stage_fix(f"Approach-Ok: pick:20261218T101010-{4 + n}").returncode, outcome)

    def test_a_pick_answer_older_than_14_days_is_refused(self):
        self.fixes(3)
        self.answer("20261218T101010-7", age_days=15)
        done = self.stage_fix("Approach-Ok: pick:20261218T101010-7")
        self.assertEqual(1, done.returncode)
        self.assertIn("more than 14 days", done.stderr)

    def test_a_malformed_pick_id_is_refused(self):
        self.fixes(3)
        self.assertEqual(1, self.stage_fix("Approach-Ok: pick:../../etc/passwd").returncode)

    def review(self, name, text, age_days=0):
        path = self.root / "unsynced/docs/approach" / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)
        when = time.time() - age_days * 86400
        os.utime(path, (when, when))
        return f"Approach-Ok: review:unsynced/docs/approach/{name}"

    def test_a_review_with_paths_precedent_and_ok_verdict_releases_the_stop(self):
        self.fixes(3)
        trailer = self.review("queue.md", "Paths: client/ui/card/\nPrecedent: transactional outbox, as Signal does\nVerdict: ok\n")
        done = self.stage_fix(trailer)
        self.assertEqual((0, ""), (done.returncode, done.stderr))

    def test_a_review_without_a_precedent_is_refused(self):
        self.fixes(3)
        done = self.stage_fix(self.review("own.md", "Paths: client/ui/card/\nVerdict: ok\n"))
        self.assertEqual(1, done.returncode)
        self.assertIn("Precedent", done.stderr)

    def test_a_review_that_rejects_the_approach_is_refused(self):
        self.fixes(3)
        done = self.stage_fix(self.review("no.md", "Paths: client/ui/card/\nPrecedent: RFC 9420 12.4\nVerdict: rework\n"))
        self.assertEqual(1, done.returncode)
        self.assertIn("Verdict: ok", done.stderr)

    def test_a_review_whose_paths_miss_a_staged_file_is_refused(self):
        self.fixes(3)
        done = self.stage_fix(self.review("ui.md", "Paths: client/ui/screens/\nPrecedent: RFC 9420\nVerdict: ok\n"))
        self.assertEqual(1, done.returncode)
        self.assertIn("client/ui/card/src/commonMain/kotlin/Bar.kt", done.stderr)

    def test_a_review_older_than_14_days_or_outside_the_approach_folder_is_refused(self):
        self.fixes(3)
        old = self.review("old.md", "Paths: client/ui/card/\nPrecedent: RFC 9420\nVerdict: ok\n", age_days=15)
        self.assertEqual(1, self.stage_fix(old).returncode)
        self.assertEqual(1, self.stage_fix("Approach-Ok: review:../../etc/passwd").returncode)

    def test_approach_checked_text_does_not_release(self):
        self.fixes(3)
        self.assertEqual(1, self.stage_fix("Approach-Checked: source of truth is the stage state").returncode)

    def test_an_answer_whose_spec_has_no_paths_is_refused_with_the_way_to_add_them(self):
        self.fixes(3)
        self.answer("20261218T101010-9", paths=None)
        done = self.stage_fix("Approach-Ok: pick:20261218T101010-9")
        self.assertEqual(1, done.returncode)
        self.assertIn('"paths"', done.stderr)
        self.assertIn("20261218T101010-9.json", done.stderr)

    def test_an_answer_whose_spec_names_no_evidence_is_refused_with_the_way_to_add_it(self):
        self.fixes(3)
        self.answer("20261218T101010-14", evidence=None)
        done = self.stage_fix("Approach-Ok: pick:20261218T101010-14")
        self.assertEqual(1, done.returncode)
        self.assertIn('"evidence"', done.stderr)

    def test_an_answer_whose_evidence_file_does_not_exist_is_refused(self):
        self.fixes(3)
        self.answer("20261218T101010-15", evidence=("unsynced/real.log", "unsynced/missing.log"))
        (self.root / "unsynced/missing.log").unlink()
        done = self.stage_fix("Approach-Ok: pick:20261218T101010-15")
        self.assertEqual(1, done.returncode)
        self.assertIn("unsynced/missing.log", done.stderr)

    def test_an_answer_whose_paths_miss_a_staged_file_is_refused(self):
        self.fixes(3)
        self.answer("20261218T101010-10", paths=["client/ui/screens/"])
        done = self.stage_fix("Approach-Ok: pick:20261218T101010-10")
        self.assertEqual(1, done.returncode)
        self.assertIn("client/ui/card/src/commonMain/kotlin/Bar.kt", done.stderr)

    def test_one_path_prefix_per_staged_file_is_enough(self):
        self.fixes(3)
        self.answer("20261218T101010-11", paths=["client/ui/screens/", "client/ui/card/src/commonMain/kotlin/Ba"])
        self.assertEqual(0, self.stage_fix("Approach-Ok: pick:20261218T101010-11").returncode)

    def test_a_fix_split_into_a_new_file_and_hidden_by_a_format_commit_still_counts(self):
        code = BAR.replace("Bar", "Split")
        moved = BAR.replace("Bar", "Moved")
        lines = [f"val line{n} = computeTheValueOfTheLine({n})" for n in range(1, 9)]
        self.commit_files("feat(card): split source", {code: "\n".join(lines) + "\n"})
        patched = lines[:5] + ["val line6 = computeTheFixedValue(6)"] + lines[6:]
        self.commit_files("fix(card): the sixth line", {code: "\n".join(patched) + "\n"})
        self.commit_files("refactor(card): split out", {code: "\n".join(patched[:4]) + "\n", moved: "\n".join(patched[4:]) + "\n"})
        fillers = {f"client/ui/card/src/commonMain/kotlin/Filler{n}.kt": f"val f{n} = 1\n" for n in range(11)}
        formatted = [line + ";" for line in patched[4:]]
        self.commit_files("style: format", {**fillers, moved: "\n".join(formatted) + "\n"})
        self.commit_files("fix(card): the eighth line", {moved: "\n".join(formatted[:3] + ["val line8 = computeTheFixedValue(8);"]) + "\n"})
        done = self.hook(FIX.format(""), moved, TEST)
        self.assertEqual(1, done.returncode)
        self.assertIn("2 earlier fixes", done.stderr)
        self.assertIn("fix(card): the sixth line", done.stderr)

    def test_a_split_without_earlier_fixes_on_the_lines_passes(self):
        moved = BAR.replace("Bar", "Moved")
        self.commit_files("refactor(card): split out", {moved: "a\nb\nc\n"})
        self.commit_files("fix(card): the first line", {moved: "A\nb\nc\n"})
        self.assertEqual(0, self.hook(FIX.format(""), moved, TEST).returncode)

    def test_after_a_release_the_fixes_that_follow_are_counted_again(self):
        self.fixes(3)
        self.answer("20261218T101010-8")
        time.sleep(1.1)
        self.commit("fix(card): after the review 0", BAR, BAZ)
        self.assertEqual(0, self.stage_fix("Approach-Ok: pick:20261218T101010-8").returncode)
        self.commit("fix(card): after the review 1", BAR, BAZ)
        self.commit("fix(card): after the review 2", BAR, BAZ)
        self.assertEqual(1, self.stage_fix("Approach-Ok: pick:20261218T101010-8").returncode)

    def test_fixes_that_carry_the_same_approach_ok_do_not_count_against_it(self):
        self.fixes(3)
        self.answer("20261218T101010-12")
        self.answer("20261218T101010-13")
        time.sleep(1.1)
        for n in range(3):
            self.commit(f"fix(card): the approach, step {n}\n\nApproach-Ok: pick:20261218T101010-12", BAR, BAZ)
        self.assertEqual(0, self.stage_fix("Approach-Ok: pick:20261218T101010-12").returncode)
        self.assertEqual(1, self.stage_fix("Approach-Ok: pick:20261218T101010-13").returncode)


class HotCodeWarn(Repo):
    def setUp(self):
        super().setUp()
        runtime = tempfile.TemporaryDirectory()
        self.addCleanup(runtime.cleanup)
        env = mock.patch.dict(os.environ, {"XDG_RUNTIME_DIR": runtime.name})
        env.start()
        self.addCleanup(env.stop)
        self.commit("feat(card): the bar", BAR, BAZ)

    def edit(self, path, session="s1"):
        event = json.dumps({"session_id": session, "cwd": str(self.root), "tool_name": "Edit", "tool_input": {"file_path": str(self.root / path)}})
        done = subprocess.run([str(HOT_HOOK)], input=event, cwd=self.root, capture_output=True, text=True)
        self.assertEqual(0, done.returncode, done.stderr)
        return json.loads(done.stdout)["hookSpecificOutput"]["additionalContext"] if done.stdout else ""

    def test_a_file_with_two_earlier_fixes_warns_once_per_session(self):
        first = self.commit("fix(card): patch 0", BAR)
        second = self.commit("fix(card): patch 1", BAR)
        warning = self.edit(BAR)
        self.assertIn("2 fix commits", warning)
        self.assertIn(f"{first[:9]} fix(card): patch 0", warning)
        self.assertIn(f"{second[:9]} fix(card): patch 1", warning)
        self.assertIn("approach review", warning)
        self.assertEqual("", self.edit(BAR))
        self.assertNotEqual("", self.edit(BAR, session="s2"))

    def test_a_file_with_one_earlier_fix_is_silent(self):
        self.commit("fix(card): patch 0", BAR)
        self.assertEqual("", self.edit(BAR))

    def test_a_file_with_one_fix_warns_after_the_second_lands_in_the_session(self):
        self.commit("fix(card): patch 0", BAR)
        self.assertEqual("", self.edit(BAR))
        self.commit("fix(card): patch 1", BAR)
        self.assertIn("2 fix commits", self.edit(BAR))

    def test_fixes_that_are_not_on_the_file_do_not_count(self):
        self.commit("fix(card): patch 0", BAZ)
        self.commit("fix(card): patch 1", BAZ)
        self.assertEqual("", self.edit(BAR))

    def test_a_path_outside_the_code_roots_is_silent(self):
        self.commit_files("feat: notes", {"docs/a.md": "x"})
        self.commit("fix: patch 0", "docs/a.md")
        self.commit("fix: patch 1", "docs/a.md")
        self.assertEqual("", self.edit("docs/a.md"))

    def test_a_root_the_gate_does_not_stop_stays_silent(self):
        self.commit("feat: loop", "cli/loop.go")
        self.commit("fix(cli): patch 0", "cli/loop.go")
        self.commit("fix(cli): patch 1", "cli/loop.go")
        self.assertEqual("", self.edit("cli/loop.go"))

    def test_fixes_on_the_lines_count_after_the_file_was_renamed(self):
        old = "client/ui/card/src/commonMain/kotlin/Old.kt"
        new = "client/ui/card/src/commonMain/kotlin/New.kt"
        self.commit_files("feat(card): old", {old: "a\nb\nc\nd\n"})
        self.commit_files("fix(card): patch 0", {old: "a\nB\nc\nd\n"})
        self.commit_files("fix(card): patch 1", {old: "a\nB\nc\nD\n"})
        self.git("mv", old, new)
        self.git("commit", "-q", "-m", "refactor(card): rename")
        self.assertIn("2 fix commits", self.edit(new))

    def test_a_new_file_is_silent(self):
        self.assertEqual("", self.edit("client/ui/card/src/commonMain/kotlin/New.kt"))


class LeakScan(Repo):
    def staged(self, path, text):
        target = self.root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text)
        self.git("add", path)
        env = {k: v for k, v in os.environ.items() if k != "CLAUDECODE"}
        return subprocess.run([str(PRE_COMMIT)], cwd=self.root, env=env, capture_output=True, text=True)

    def test_a_staged_token_blocks_and_stays_out_of_the_output(self):
        token = "ghp_" + "aB3dE5gH7jK9mN1pQ3sT5vX7zA9cE1gI3kL5"
        result = self.staged("dev/tool.py", f'TOKEN = "{token}"\n')
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertIn("dev/tool.py", result.stderr)
        self.assertNotIn(token, result.stderr)

    def test_a_home_path_blocks_only_in_published_paths(self):
        line = "see /home/" + "carol/notes\n"
        self.assertEqual(0, self.staged("notes/a.md", line).returncode)
        self.assertEqual(1, self.staged("docs/a.md", line).returncode)


if __name__ == "__main__":
    unittest.main()
