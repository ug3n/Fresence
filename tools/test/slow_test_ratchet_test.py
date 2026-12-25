# /// script
# requires-python = ">=3.11"
# ///
import calendar
import contextlib
import io
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
import slow_test_ratchet as ratchet  # noqa: E402
import verify_stamps  # noqa: E402


def state(seconds=None, compose=None):
    return {"seconds": seconds or {}, "compose": compose or {}}


def rules(old, new):
    return [(subject, rule) for subject, _, _, rule in ratchet.violations(old, new)]


class RulesTest(unittest.TestCase):
    def test_a_new_class_of_11_s_is_red_and_of_9_s_is_green(self):
        self.assertEqual([("FooTest", "new_class_over_10_s")], rules(state(), state({"FooTest": 11.0})))
        self.assertEqual([], rules(state(), state({"FooTest": 9.0})))

    def test_an_existing_class_growing_100_to_121_s_is_red_and_to_119_s_is_green(self):
        old = state({"FooTest": 100.0})
        self.assertEqual([("FooTest", "class_grew_over_20_percent")], rules(old, state({"FooTest": 121.0})))
        self.assertEqual([], rules(old, state({"FooTest": 119.0})))

    def test_a_class_going_from_59_to_61_s_is_red_though_it_grew_by_3_percent(self):
        self.assertEqual([("FooTest", "class_past_60_s")], rules(state({"FooTest": 59.0}), state({"FooTest": 61.0})))

    def test_a_class_already_over_a_minute_may_stay_there(self):
        self.assertEqual([], rules(state({"FooTest": 100.0}), state({"FooTest": 100.0})))

    def test_a_tiny_class_jittering_by_a_fraction_of_a_second_is_green(self):
        self.assertEqual([], rules(state({"FooTest": 0.4}), state({"FooTest": 0.7})))

    def test_the_compose_class_count_of_a_module_growing_5_to_6_is_red(self):
        old = state(compose={"client/ui/screens": 5})
        self.assertEqual([("client/ui/screens", "compose_class_count_grew")], rules(old, state(compose={"client/ui/screens": 6})))
        self.assertEqual([], rules(old, state(compose={"client/ui/screens": 5})))
        self.assertEqual([], rules(old, state(compose={"client/ui/screens": 4})))

    def test_the_first_compose_class_of_a_new_module_is_red(self):
        self.assertEqual([("app/new", "compose_class_count_grew")], rules(state(), state(compose={"app/new": 1})))

    def test_the_red_line_carries_the_old_and_new_seconds(self):
        self.assertEqual([("FooTest", 100.0, 121.0, "class_grew_over_20_percent")],
                         ratchet.violations(state({"FooTest": 100.0}), state({"FooTest": 121.0})))


class BaselineTest(unittest.TestCase):
    def test_a_baseline_of_the_app_layout_reads_under_the_client_names(self):
        committed = state({"ui-kit:FrameChecksTest": 4.9, "arch-test:ArchRulesTest": 12.3, "protocol:WireTest": 3.0, "OldTest": 30.0},
                          {"app/ui": 5, "app/ui-kit": 2, "app/desktopApp": 1})
        self.assertEqual(state({"design:FrameChecksTest": 4.9, "architecture:ArchRulesTest": 12.3, "model:WireTest": 3.0, "OldTest": 30.0},
                               {"client/ui/screens": 5, "client/ui/design": 2, "client/apps/desktop": 1}),
                         ratchet.read_baseline(json.dumps(committed)))

    def test_a_path_of_either_layout_outside_every_module_reaches_all_of_them(self):
        for top in ("client", "app"):
            self.assertEqual(set(ratchet.verify_scope.DIRECT_DEPS), ratchet.reached_modules(f"{top}/settings.gradle.kts"))

    def test_update_lowers_a_faster_class_and_drops_a_deleted_one(self):
        old = state({"FastTest": 50.0, "GoneTest": 30.0, "SameTest": 20.0}, {"client/ui/screens": 5, "app/gone": 2})
        new = state({"FastTest": 40.0, "SameTest": 20.0}, {"client/ui/screens": 4})
        self.assertEqual(state({"FastTest": 40.0, "SameTest": 20.0}, {"client/ui/screens": 4}), ratchet.lowered(old, new, raised=False))

    def test_update_does_not_raise_a_slower_or_a_new_class_without_the_flag(self):
        old = state({"SlowTest": 50.0}, {"client/ui/screens": 5})
        new = state({"SlowTest": 70.0, "NewTest": 12.0}, {"client/ui/screens": 6, "app/new": 1})
        self.assertEqual(old, ratchet.lowered(old, new, raised=False))

    def test_update_with_raise_takes_over_the_measurement(self):
        old = state({"SlowTest": 50.0}, {"client/ui/screens": 5})
        new = state({"SlowTest": 70.0, "NewTest": 12.0}, {"client/ui/screens": 6})
        self.assertEqual(new, ratchet.lowered(old, new, raised=True))

    def test_update_lowers_only_a_clearly_quicker_class(self):
        old = state({"A": 30.0, "B": 30.0, "C": 5.0})
        new = state({"A": 25.0, "B": 26.0, "C": 4.0})
        self.assertEqual(state({"A": 25.0, "B": 30.0, "C": 5.0}), ratchet.lowered(old, new, raised=False))

    def test_update_does_not_track_a_class_under_a_second_and_drops_old_entries_of_such(self):
        old = state({"Tiny": 0.2, "Small": 0.9, "Fast": 3.0})
        new = state({"Tiny": 0.1, "Small": 0.9, "Fast": 0.6, "Fresh": 0.5})
        self.assertEqual(state(), ratchet.lowered(old, new, raised=False))
        self.assertEqual(state(), ratchet.lowered(old, new, raised=True))

    def test_a_lowered_baseline_is_accepted_without_the_trailer(self):
        old = state({"FooTest": 100.0}, {"client/ui/screens": 5})
        self.assertEqual([], ratchet.violations(old, ratchet.lowered(old, state({"FooTest": 80.0}, {"client/ui/screens": 4}), raised=False)))


class TrailerTest(unittest.TestCase):
    def test_a_slow_test_trailer_with_a_reason_is_found(self):
        self.assertTrue(ratchet.has_trailer("feat: x\n\nbody\n\nSlow-Test: a real device journey\n"))

    def test_an_empty_trailer_or_the_word_in_prose_is_not(self):
        self.assertFalse(ratchet.has_trailer("feat: x\n\nSlow-Test:\n"))
        self.assertFalse(ratchet.has_trailer("feat: x\n\nthis is a Slow-Test: no\n"))


class EveryKey:
    def __contains__(self, key):
        return True


EVERY_KEY = EveryKey()


class RepoTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        impact = tempfile.TemporaryDirectory()
        self.addCleanup(impact.cleanup)
        self.impact = Path(impact.name)
        self.costs = self.impact / "check" / "costs.tsv"
        self.costs.parent.mkdir()
        self.base = None
        self.run_git("init", "-q", "-b", "master")
        self.run_git("config", "user.email", "t@example.com")
        self.run_git("config", "user.name", "t")
        self.run_git("config", "commit.gpgsign", "false")
        self.write("client/ui/screens/test-weights.tsv", "app.fresence.ui.OldTest\t30.0\napp.fresence.ui.BystanderTest\t30.0\n")
        self.add_class("client/ui/screens", "jvmTest", "OldTest", compose=True)
        self.add_class("client/ui/screens", "jvmTest", "BystanderTest")
        self.commit("chore: base")
        ratchet.update(self.root, str(self.costs), raised=False)
        self.commit("chore: baseline")
        self.run_git("switch", "-q", "-c", "work")

    def run_git(self, *args):
        subprocess.run(["git", "-C", str(self.root), *args], check=True, capture_output=True)

    def write(self, path, text):
        target = self.root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text)

    def add_class(self, module, source_set, name, compose=False):
        body = "runComposeUiTest { }" if compose else ""
        self.write(f"{module}/src/{source_set}/kotlin/{name}.kt", f"class {name} {{\n @Test fun a() {{ {body} }}\n}}\n")

    def cost(self, name, seconds, task=":screens:jvmTest", load=None, age=0):
        stamp = time.strftime("%Y-%m-%dT%H:%M:%S+00:00", time.gmtime(time.time() - age))
        id = "s" if load is None else f"s{len(self.costs.read_text().splitlines()) if self.costs.exists() else 0}"
        with self.costs.open("a") as handle:
            handle.write(f"{stamp}\t{id}\tclass\t{task}\t{name}[jvm]\t{seconds}\n")
            if load is not None:
                load1, cores, mem = load
                handle.write(f"{stamp}\t{id}\tload\t-\tcores={cores} mem_available_mb={mem}\t{load1}\t-\n")

    def commit(self, message):
        self.run_git("add", "-A")
        self.run_git("commit", "-q", "-m", message)

    def recorded_rows(self):
        lines = self.costs.read_text().splitlines() if self.costs.exists() else []
        return [tuple(line.split("\t")) for line in lines if line.count("\t") >= 5 and not line.startswith("time\t")]

    def check(self, run="recorded"):
        with mock.patch.object(ratchet, "keys_of_changed_tests", lambda root, base: EVERY_KEY):
            return self.check_owned(run)

    def check_owned(self, run="recorded"):
        run = self.recorded_rows() if run == "recorded" else run
        return ratchet.check(self.root, str(self.costs), self.base, impact_dir=str(self.impact), run=run)

    def check_untimed(self):
        return ratchet.check(self.root, str(self.costs), self.base, impact_dir=str(self.impact))

    def rev(self, name):
        return subprocess.run(["git", "-C", str(self.root), "rev-parse", name], check=True, capture_output=True, text=True).stdout.strip()

    def write_map(self, loaded, prefix="ui-jvmTest-"):
        head = self.rev("HEAD")
        classes = {f"app.fresence.{name}": {"seconds": 1.0, "files": files} for name, files in loaded.items()}
        (self.impact / f"{prefix}{head}.json").write_text(json.dumps({"commit": head, "recorded": int(time.time()), "classes": classes}))

    def map_and_change(self, changed):
        self.write("client/ui/screens/src/commonMain/kotlin/Used.kt", "class Used\n")
        self.write("client/ui/screens/src/commonMain/kotlin/Free.kt", "class Free\n")
        self.commit("feat: sources")
        self.base = self.rev("HEAD")
        self.write_map({"ui.OldTest": ["client/ui/screens/src/commonMain/kotlin/Used.kt"], "ui.BystanderTest": ["client/ui/screens/src/commonMain/kotlin/Free.kt"]})
        self.write(changed, "class Changed\n")
        self.commit("feat: a change")

    def test_the_committed_baseline_of_the_tree_is_green(self):
        self.assertEqual(0, self.check())

    def test_a_class_without_a_measurement_is_not_red_on_time(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.commit("feat: a class nobody measured")
        self.assertEqual(0, self.check())

    def test_a_new_class_measured_at_11_s_is_red(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.cost("NewTest", 11.0)
        self.commit("feat: a slow class")
        self.assertEqual(1, self.check())

    def test_a_slow_test_trailer_without_the_baseline_raised_is_still_red_on_a_new_class(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.cost("NewTest", 11.0)
        self.commit("feat: a slow class\n\nSlow-Test: needs the real clock")
        self.assertEqual(1, self.check())

    def test_a_slow_test_trailer_with_the_baseline_raised_passes_a_new_class(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.cost("NewTest", 11.0)
        ratchet.update(self.root, str(self.costs), raised=True, run=self.recorded_rows())
        self.commit("feat: a slow class\n\nSlow-Test: needs the real clock")
        self.assertEqual(0, self.check())
        self.assertEqual(11.0, json.loads((self.root / ratchet.BASELINE).read_text())["seconds"]["NewTest"])

    def test_a_later_change_to_a_class_accepted_under_a_trailer_is_green(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.cost("NewTest", 11.0)
        ratchet.update(self.root, str(self.costs), raised=True, run=self.recorded_rows())
        self.commit("feat: a slow class\n\nSlow-Test: needs the real clock")
        self.base = self.rev("HEAD")
        self.write("client/ui/screens/src/jvmTest/kotlin/NewTest.kt", "class NewTest {\n @Test fun b() {}\n}\n")
        self.commit("fix: touch the slow class")
        self.assertEqual(0, self.check())

    def test_the_red_of_a_trailer_without_the_raised_baseline_names_the_update_command(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.cost("NewTest", 11.0)
        self.commit("feat: a slow class\n\nSlow-Test: needs the real clock")
        errors = io.StringIO()
        with contextlib.redirect_stderr(errors):
            self.check()
        self.assertIn("slow_test_ratchet_red subject=NewTest old=none new=11.0 rule=new_class_over_10_s", errors.getvalue())
        self.assertIn("--update --raise", errors.getvalue())

    def test_a_slow_test_trailer_without_the_baseline_raised_is_still_red_on_a_compose_class(self):
        self.add_class("client/ui/screens", "jvmTest", "OtherTest", compose=True)
        self.commit("feat: one more compose class\n\nSlow-Test: needs the real clock")
        self.assertEqual(1, self.check_untimed())
        ratchet.update(self.root, str(self.costs), raised=True, run=self.recorded_rows())
        self.commit("chore: baseline\n\nSlow-Test: needs the real clock")
        self.assertEqual(0, self.check_untimed())

    def test_the_second_compose_class_of_a_module_is_red(self):
        self.add_class("client/ui/screens", "jvmTest", "OtherTest", compose=True)
        self.commit("feat: one more compose class")
        self.assertEqual(1, self.check_untimed())

    def test_an_old_class_growing_by_a_fifth_is_red(self):
        self.write("client/ui/screens/src/jvmTest/kotlin/OldTest.kt", "class OldTest {\n @Test fun a() { runComposeUiTest { }; }\n}\n")
        self.cost("OldTest", 37.0)
        self.assertEqual(1, self.check())

    def slower_production_code(self):
        self.write("client/ui/screens/src/commonMain/kotlin/Slow.kt", "class Slow\n")
        self.commit("feat: slower production code")

    def checked(self):
        errors = io.StringIO()
        with contextlib.redirect_stderr(errors):
            status = self.check_owned()
        return status, errors.getvalue()

    def master_red(self):
        found, _ = ratchet.master_violations(self.root, str(self.costs), stamp_id="s")
        return [subject for subject, *_ in found]

    def test_a_rise_of_a_class_whose_test_file_the_range_left_alone_is_one_warning_and_master_still_fails_on_it(self):
        self.slower_production_code()
        self.cost("OldTest", 45.0)
        status, errors = self.checked()
        self.assertEqual(0, status)
        self.assertEqual("slow_test_ratchet_warning subject=OldTest old=30.0 new=45.0 rule=class_grew_over_20_percent\n", errors)
        self.assertEqual(["OldTest"], self.master_red())

    def test_a_rise_of_a_class_whose_test_file_an_earlier_commit_of_the_range_edited_is_red_and_master_fails_on_both(self):
        self.write("client/ui/screens/src/jvmTest/kotlin/OldTest.kt", "class OldTest {\n @Test fun a() { runComposeUiTest { }; }\n}\n")
        self.commit("test: more cases")
        self.slower_production_code()
        self.cost("OldTest", 45.0)
        self.cost("BystanderTest", 45.0)
        status, errors = self.checked()
        self.assertEqual(1, status)
        self.assertIn("slow_test_ratchet_red subject=OldTest ", errors)
        self.assertIn("slow_test_ratchet_warning subject=BystanderTest ", errors)
        self.assertNotIn("slow_test_ratchet_red subject=BystanderTest ", errors)
        self.assertEqual(["BystanderTest", "OldTest"], self.master_red())

    def test_an_edited_file_owns_each_class_it_declares_and_each_class_extending_one_from_another_file(self):
        rig = "client/ui/screens/src/jvmTest/kotlin/Rig.kt"
        self.write(rig, "abstract class Rig {\n @Test fun a() {}\n}\nclass BesideTest {\n @Test fun b() {}\n}\n")
        self.write("client/ui/screens/src/jvmTest/kotlin/ChildTest.kt", "class ChildTest : Rig() {\n @Test fun c() {}\n}\n")
        self.commit("test: a rig")
        self.base = self.rev("HEAD")
        self.write(rig, "abstract class Rig {\n @Test fun a() { }\n}\nclass BesideTest {\n @Test fun b() {}\n}\n")
        self.commit("test: the rig does more")
        self.cost("BesideTest", 11.0)
        self.cost("ChildTest", 11.0)
        status, errors = self.checked()
        self.assertEqual(1, status)
        self.assertIn("slow_test_ratchet_red subject=BesideTest ", errors)
        self.assertIn("slow_test_ratchet_red subject=ChildTest ", errors)

    def test_a_class_the_change_does_not_reach_at_50_percent_over_its_baseline_is_not_red(self):
        self.map_and_change("client/ui/screens/src/commonMain/kotlin/Used.kt")
        self.cost("BystanderTest", 45.0)
        self.assertEqual(0, self.check())

    def test_a_class_that_loaded_a_changed_file_growing_by_a_quarter_is_red(self):
        self.map_and_change("client/ui/screens/src/commonMain/kotlin/Used.kt")
        self.cost("OldTest", 37.5)
        self.assertEqual(1, self.check())

    def test_a_build_file_change_reaches_every_class(self):
        self.map_and_change("build.gradle.kts")
        self.cost("BystanderTest", 45.0)
        self.assertEqual(1, self.check())

    def test_a_change_outside_app_does_not_reach_a_class(self):
        self.map_and_change("tools/build/gradle")
        self.cost("OldTest", 45.0)
        self.assertEqual(0, self.check())

    def test_a_new_class_over_10_s_the_change_adds_is_red_and_one_it_does_not_touch_is_not(self):
        self.map_and_change("client/ui/screens/src/commonMain/kotlin/Free.kt")
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.cost("NewTest", 11.0)
        self.commit("feat: a slow class")
        self.assertEqual(1, self.check())
        self.base = self.rev("HEAD")
        self.run_git("commit", "-q", "--allow-empty", "-m", "chore: later")
        self.write("client/ui/screens/src/commonMain/kotlin/Free.kt", "class Free2\n")
        self.commit("feat: another change")
        self.assertEqual(0, self.check())

    def seed_module_class(self, module, name, task, seconds=30.0):
        self.write(f"{ratchet.verify_scope.MODULE_DIRS[module]}/src/jvmTest/kotlin/{name}.kt",f"class {name} {{\n @Test fun a() {{}}\n}}\n")
        self.cost(name, seconds, task)
        ratchet.update(self.root, str(self.costs), raised=True, run=self.recorded_rows())
        self.commit(f"chore: {name} seeded")
        self.base = self.rev("HEAD")
        for _ in range(ratchet.RECENT_ROWS):
            self.cost(name, seconds * 1.5, task)

    def test_a_change_in_the_card_module_reaches_a_card_class_and_a_dev_change_does_not(self):
        self.seed_module_class("card", "CardTest", ":card:jvmTest")
        self.write("dev/tools/x.py", "x\n")
        self.commit("chore: dev only")
        self.assertEqual(0, self.check())
        self.write("client/ui/card/src/commonMain/kotlin/Any.kt", "class Any\n")
        self.commit("feat: card change")
        self.assertEqual(1, self.check())

    def test_a_ui_test_only_change_does_not_reach_a_media_class_that_media_does_not_depend_on(self):
        self.seed_module_class("media", "MediaSandboxChaosTest", ":media:jvmTest")
        self.write("client/ui/screens/src/jvmTest/kotlin/TileGolden.kt", "class TileGolden\n")
        self.commit("test: a ui golden")
        self.assertEqual(0, self.check())

    def test_a_change_in_media_sources_reaches_a_media_class_and_a_desktop_app_class(self):
        self.seed_module_class("media", "MediaSandboxChaosTest", ":media:jvmTest")
        self.seed_module_class("desktopApp", "DesktopTest", ":desktopApp:test")
        self.write("client/ui/media/src/commonMain/kotlin/Player.kt", "class Player\n")
        self.commit("feat: media change")
        self.assertEqual(1, self.check())
        reached = ratchet.reach(self.root, self.base, str(self.impact))
        self.assertTrue(reached("media:MediaSandboxChaosTest"))
        self.assertTrue(reached("desktopApp:DesktopTest"))

    def test_a_change_in_desktop_app_does_not_reach_a_media_class(self):
        self.seed_module_class("media", "MediaSandboxChaosTest", ":media:jvmTest")
        self.write("client/apps/desktop/src/main/kotlin/Main.kt", "class Main\n")
        self.commit("feat: desktop change")
        self.assertFalse(ratchet.reach(self.root, self.base, str(self.impact))("media:MediaSandboxChaosTest"))

    def test_a_core_class_is_reached_by_a_change_under_protocol(self):
        self.core_class(30.0)
        self.commit("feat: core class")
        self.write_map({"client.CoreScenarioTest": ["client/engine/core/src/main/kotlin/Core.kt"]}, prefix="core-test-")
        ratchet.update(self.root, str(self.costs), raised=True, run=self.recorded_rows())
        self.commit("chore: core baseline")
        self.base = self.rev("HEAD")
        for _ in range(ratchet.RECENT_ROWS):
            self.cost("CoreScenarioTest", 40.0, ":core:test")
        self.write("server/x.go", "package x\n")
        self.commit("feat: server")
        self.assertEqual(1, self.check())
        self.base = self.rev("HEAD")
        self.write("dev/tools/y.py", "y\n")
        self.commit("chore: dev")
        self.assertEqual(0, self.check())

    def test_a_raised_baseline_is_red_without_the_trailer_though_the_measurement_agrees(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.cost("NewTest", 11.0)
        ratchet.update(self.root, str(self.costs), raised=True, run=self.recorded_rows())
        self.commit("feat: a slow class with its baseline raised")
        self.assertEqual(1, self.check_untimed())

    def test_a_lowered_baseline_commit_is_green(self):
        for _ in range(ratchet.UPDATE_MIN_RUNS):
            self.cost("OldTest", 20.0)
        ratchet.update(self.root, str(self.costs), raised=False)
        self.commit("chore: baseline lowered")
        self.assertEqual(0, self.check())
        self.assertEqual(20.0, json.loads((self.root / ratchet.BASELINE).read_text())["seconds"]["OldTest"])

    def test_a_baseline_lowered_to_fresh_runs_does_not_turn_the_ratchet_red_while_the_store_is_stale(self):
        for _ in range(10):
            self.cost("OldTest", 30.0)
        for _ in range(5):
            self.cost("OldTest", 10.0)
        ratchet.update(self.root, str(self.costs), raised=False)
        self.commit("chore: baseline lowered to the fresh runs")
        self.assertEqual(10.0, json.loads((self.root / ratchet.BASELINE).read_text())["seconds"]["OldTest"])
        self.assertEqual(0, self.check())

    def update_baseline(self, raised=False):
        ratchet.update(self.root, str(self.costs), raised=raised)
        return json.loads((self.root / ratchet.BASELINE).read_text())["seconds"]

    def test_update_does_not_lower_a_30_s_class_to_the_artifact_lows_among_its_runs(self):
        for seconds in (30.0, 0.8, 30.0, 2.5, 30.0, 0.8, 30.0):
            self.cost("OldTest", seconds)
        self.assertEqual(30.0, self.update_baseline()["OldTest"])

    def test_update_lowers_a_class_that_really_got_quicker_to_the_median_of_its_last_runs(self):
        for _ in range(10):
            self.cost("OldTest", 30.0)
        for seconds in (10.0, 11.0, 9.0, 10.0, 12.0, 0.8, 10.0):
            self.cost("OldTest", seconds)
        self.assertEqual(10.0, self.update_baseline()["OldTest"])

    def test_update_keeps_the_old_value_of_a_class_with_under_5_runs(self):
        for _ in range(ratchet.UPDATE_MIN_RUNS - 1):
            self.cost("OldTest", 5.0)
        self.assertEqual(30.0, self.update_baseline()["OldTest"])

    def test_update_takes_the_median_of_the_quiet_runs_when_there_are_enough_of_them(self):
        for _ in range(4):
            self.cost("OldTest", 30.0, load=self.BUSY)
        for _ in range(ratchet.UPDATE_MIN_QUIET_RUNS):
            self.cost("OldTest", 20.0, load=self.QUIET)
        self.assertEqual(20.0, self.update_baseline()["OldTest"])

    def test_update_prunes_a_class_that_runs_under_a_second(self):
        for _ in range(7):
            self.cost("OldTest", 0.4)
        self.assertNotIn("OldTest", self.update_baseline())

    def test_a_fresh_slow_run_among_old_fast_ones_does_not_turn_a_class_red(self):
        for _ in range(10):
            self.cost("OldTest", 30.0)
        self.cost("OldTest", 90.0)
        self.assertEqual(0, self.check())

    def replay_of_a_reverted_fix(self):
        self.run_git("switch", "-q", "master")
        self.write("client/ui/screens/src/commonMain/kotlin/Used.kt", "class Used\n")
        self.write("client/ui/screens/src/commonMain/kotlin/Free.kt", "class Free\n")
        self.commit("feat: sources")
        self.write_map({"ui.OldTest": ["client/ui/screens/src/commonMain/kotlin/Used.kt"], "ui.BystanderTest": ["client/ui/screens/src/commonMain/kotlin/Free.kt"]})
        self.write("client/ui/screens/src/commonMain/kotlin/Used.kt", "class Used { val fixed = true }\n")
        self.commit("fix: the fix")
        self.run_git("switch", "-q", "-c", "replay")
        self.write("client/ui/screens/src/commonMain/kotlin/Used.kt", "class Used\n")
        self.commit("revert: the fix")
        self.write("client/ui/screens/src/commonMain/kotlin/Used.kt", "class Used { val fixed = true }\n")

    def test_an_edit_that_puts_back_a_reverted_fix_reaches_only_the_classes_that_loaded_it(self):
        self.replay_of_a_reverted_fix()
        self.cost("BystanderTest", 45.0)
        self.assertEqual(0, self.check())

    def test_an_edit_that_puts_back_a_reverted_fix_still_reds_a_class_that_loaded_it(self):
        self.replay_of_a_reverted_fix()
        self.cost("OldTest", 45.0)
        self.assertEqual(1, self.check())

    def touch_old_test(self):
        self.write("client/ui/screens/src/jvmTest/kotlin/OldTest.kt", "class OldTest {\n @Test fun a() { runComposeUiTest { }; }\n}\n")

    def test_loaded_runs_around_one_quiet_run_do_not_turn_a_reached_class_red(self):
        self.touch_old_test()
        for _ in range(10):
            self.cost("OldTest", 45.0)
        self.cost("OldTest", 30.0)
        for _ in range(ratchet.RECENT_ROWS - 1):
            self.cost("OldTest", 45.0)
        self.assertEqual(30.0, ratchet.measure(self.root, str(self.costs))["seconds"]["OldTest"])
        self.assertEqual(0, self.check())

    def test_a_reached_class_slower_in_every_recent_run_and_in_the_window_is_red(self):
        self.touch_old_test()
        for _ in range(10):
            self.cost("OldTest", 45.0)
        self.assertEqual(1, self.check())

    def test_a_class_made_faster_counts_at_once_though_the_slow_runs_of_the_old_tree_fill_the_window(self):
        for _ in range(20):
            self.cost("OldTest", 25.0)
        self.cost("OldTest", 3.0)
        self.assertEqual(3.0, ratchet.measure(self.root, str(self.costs))["seconds"]["OldTest"])

    QUIET = (1.0, 12, 16000)
    BUSY = (14.0, 12, 16000)
    SWAPPING = (1.0, 12, 900)

    def seed_30_s_history(self):
        self.touch_old_test()
        for _ in range(10):
            self.cost("OldTest", 30.0)

    def test_the_rows_of_a_ui_part_run_are_the_rows_of_the_whole_task(self):
        self.seed_30_s_history()
        self.cost("OldTest", 45.0, task=":screens:jvmTestCard", load=self.QUIET)
        self.assertEqual(45.0, ratchet.measure(self.root, str(self.costs))["seconds"]["OldTest"])
        self.assertEqual({"OldTest": 17.2}, ratchet.run_seconds(self.verified_run("OldTest", 17.2, task=":screens:jvmTestRoom")))
        self.assertEqual(1, self.check(run=self.verified_run("OldTest", 41.4, task=":screens:jvmTestRoom")))

    def test_a_real_growth_in_the_latest_row_on_a_quiet_box_is_red_at_once(self):
        self.seed_30_s_history()
        self.cost("OldTest", 45.0, load=self.QUIET)
        self.assertEqual(45.0, ratchet.measure(self.root, str(self.costs))["seconds"]["OldTest"])
        self.assertEqual(1, self.check())

    def verified_run(self, name, seconds, load=QUIET, task=":screens:jvmTest"):
        stamp = time.strftime("%Y-%m-%dT%H:%M:%S+00:00", time.gmtime())
        rows = [(stamp, "verified", "class", task, f"{name}[jvm]", str(seconds), "pass")]
        if load is not None:
            rows.append((stamp, "verified", "load", "-", f"cores={load[1]} mem_available_mb={load[2]}", str(load[0]), "-"))
        return rows

    EDITOR_ROUND_TRIP_ROWS = (35.1, 18.2, 23.7, 6.4, 11.7, 16.0, 7.3, 14.0, 16.4, 17.6, 16.1)

    def baseline_old_test_at(self, seconds):
        ratchet.write_baseline(self.root, state({"OldTest": seconds, "BystanderTest": 30.0}, {"client/ui/screens": 1}))
        self.commit("test: baseline")
        self.base = self.rev("HEAD")

    def seed_history(self, rows, age=3600):
        for seconds in rows:
            self.cost("OldTest", seconds, age=age)

    def record_hosts(self, **hosts):
        board = self.impact / "board"
        board.mkdir()
        (board / "build-runs.tsv").write_text("".join(f"1\tgradle\t{stamp}-run\t{stamp}\t0\t0\t0\t9\t{host}\t1\t0\n" for stamp, host in hosts.items()))

    STEADY_ROWS = (13.5, 14.0, 13.8, 13.6, 14.2, 13.9, 13.7, 14.1, 13.8, 14.0)

    def steady_class_run_on(self, hosts, seconds):
        self.baseline_old_test_at(13.8)
        self.seed_history(self.STEADY_ROWS)
        self.record_hosts(**hosts)
        self.touch_old_test()
        return self.check(run=self.verified_run("OldTest", seconds))

    def test_seconds_of_another_host_do_not_refuse_a_landing(self):
        self.assertEqual(0, self.steady_class_run_on({"s": "local", "verified": "compucter"}, 27.6))

    def test_a_slowdown_against_the_rows_of_the_same_host_is_red(self):
        self.assertEqual(1, self.steady_class_run_on({"s": "compucter", "verified": "compucter"}, 27.6))

    def test_a_run_spread_over_several_hosts_leaves_growth_to_the_master_loop(self):
        self.assertEqual(0, self.steady_class_run_on({"s": "local"}, 27.6))

    def test_a_new_class_over_10_s_is_red_on_a_host_without_rows(self):
        self.record_hosts(verified="compucter")
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.assertEqual(1, self.check(run=self.verified_run("NewTest", 11.0)))

    def test_a_class_reading_17_s_after_rows_of_6_to_35_s_on_unchanged_code_is_not_red_against_a_13_8_s_baseline(self):
        self.baseline_old_test_at(13.8)
        self.seed_history(self.EDITOR_ROUND_TRIP_ROWS)
        self.touch_old_test()
        self.assertEqual(0, self.check(run=self.verified_run("OldTest", 17.2)))

    def test_a_class_doubling_from_a_steady_13_8_s_is_red(self):
        self.baseline_old_test_at(13.8)
        self.seed_history([13.5, 14.0, 13.8, 13.6, 14.2, 13.9, 13.7, 14.1, 13.8, 14.0])
        self.touch_old_test()
        self.assertEqual(1, self.check(run=self.verified_run("OldTest", 27.6)))

    def test_a_class_at_triple_its_baseline_is_red_though_its_history_is_noisy(self):
        self.baseline_old_test_at(13.8)
        self.seed_history(self.EDITOR_ROUND_TRIP_ROWS)
        self.touch_old_test()
        self.assertEqual(1, self.check(run=self.verified_run("OldTest", 41.4)))

    def test_a_retry_of_a_slowed_class_does_not_raise_its_ceiling(self):
        self.baseline_old_test_at(13.8)
        self.seed_history([13.5, 14.0, 13.8, 13.6, 14.2, 13.9, 13.7, 14.1, 13.8, 14.0])
        self.seed_history([27.0, 27.5], age=0)
        self.touch_old_test()
        self.assertEqual(1, self.check(run=self.verified_run("OldTest", 27.6)))

    def test_a_class_that_grows_from_1_2_to_9_s_under_a_wide_load_spread_is_red(self):
        self.baseline_old_test_at(1.2)
        self.seed_history([0.7, 0.8, 0.8, 0.9, 1.0, 1.5, 5.0, 8.6, 9.4, 10.4])
        self.touch_old_test()
        self.assertEqual(1, self.check(run=self.verified_run("OldTest", 9.0)))

    def baseline_near_a_minute(self):
        self.baseline_old_test_at(55.0)
        self.seed_history([48.0, 55.0, 57.0, 60.0, 62.0, 64.0, 66.0, 68.0, 70.0, 72.0])
        self.touch_old_test()

    def test_a_class_past_a_minute_on_a_loaded_box_within_its_spread_is_not_red(self):
        self.baseline_near_a_minute()
        self.assertEqual(0, self.check(run=self.verified_run("OldTest", 63.0, load=self.BUSY)))

    def test_a_class_past_a_minute_on_a_quiet_box_is_red(self):
        self.baseline_near_a_minute()
        self.assertEqual(1, self.check(run=self.verified_run("OldTest", 63.0)))

    def test_the_ceiling_is_capped_at_a_multiple_of_the_fast_quartile_of_the_rows(self):
        history = {ratchet.UI_TASK: {"OldTest": [(f"2026-12-01T00:00:{i:02d}+00:00", s, False)
                                                 for i, s in enumerate([0.7, 0.8, 0.8, 0.9, 1.0, 1.5, 5.0, 8.6, 9.4, 10.4])]}}
        late = calendar.timegm(time.strptime("2026-12-02", "%Y-%m-%d"))
        self.assertEqual({"OldTest": 0.8 * ratchet.NOISE_CAP_MULTIPLE}, ratchet.noise_ceilings(history, late))

    def test_the_ceiling_does_not_learn_slow_rows_newer_than_the_base(self):
        with mock.patch.dict(os.environ, {"GIT_COMMITTER_DATE": time.strftime("%Y-%m-%dT%H:%M:%S+00:00", time.gmtime(time.time() - 7200))}):
            ratchet.write_baseline(self.root, state({"OldTest": 1.2, "BystanderTest": 30.0}, {"client/ui/screens": 1}))
            self.commit("test: baseline")
        self.seed_history([1.0, 1.1, 1.2, 1.3, 1.1, 1.2, 1.0, 1.3, 1.4, 1.2], age=10800)
        self.seed_history([8.0, 8.6, 9.4, 9.8, 8.2, 9.5, 9.6, 8.8, 9.9, 9.7], age=3600)
        self.touch_old_test()
        self.cost("OldTest", 9.0, load=self.QUIET)
        rows = [line.split("\t") for line in self.costs.read_text().splitlines()]
        found, _ = ratchet.master_violations(self.root, str(self.costs), stamp_id=rows[-2][1])
        self.assertEqual([("OldTest", 1.2, 9.0, "class_grew_over_20_percent")], found)

    def test_a_class_with_under_10_rows_before_the_base_keeps_the_20_percent_rule(self):
        self.baseline_old_test_at(13.8)
        self.seed_history(self.EDITOR_ROUND_TRIP_ROWS[:9])
        self.touch_old_test()
        self.assertEqual(1, self.check(run=self.verified_run("OldTest", 17.2)))

    def test_the_ceiling_is_the_nearest_rank_90th_percentile_of_the_rows_before_the_base(self):
        history = {ratchet.UI_TASK: {"OldTest": [(f"2026-12-01T00:00:{i:02d}+00:00", float(i + 1), False) for i in range(10)]}}
        late = calendar.timegm(time.strptime("2026-12-02", "%Y-%m-%d"))
        self.assertEqual({"OldTest": 9.0}, ratchet.noise_ceilings(history, late))
        self.assertEqual({}, ratchet.noise_ceilings(history, late - 86400 - 5))

    def test_a_class_with_no_row_in_the_verified_run_is_not_judged(self):
        self.seed_30_s_history()
        self.cost("OldTest", 45.0, load=self.QUIET)
        self.assertEqual(0, self.check(run=self.verified_run("BystanderTest", 2.0)))
        self.assertEqual(0, self.check(run=[]))

    def test_a_class_with_a_quiet_row_in_the_verified_run_is_judged_on_that_row(self):
        self.seed_30_s_history()
        self.assertEqual(1, self.check(run=self.verified_run("OldTest", 45.0)))
        self.assertEqual(0, self.check(run=self.verified_run("OldTest", 45.0, load=self.BUSY)))
        self.assertEqual(0, self.check(run=self.verified_run("OldTest", 31.0)))

    def test_a_core_run_does_not_judge_an_android_class_another_run_timed(self):
        task = ":androidApp:testDebugUnitTest"
        self.seed_module_class("androidApp", "SheetTest", task, seconds=10.0)
        self.write("client/engine/core/src/main/kotlin/Core.kt", "class Core\n")
        self.commit("feat: core change")
        self.cost("SheetTest", 15.0, task, load=self.QUIET)
        self.assertEqual(0, self.check(run=self.verified_run("CoreScenarioTest", 10.0, task=":core:test")))
        self.assertEqual(1, self.check(run=self.verified_run("SheetTest", 15.0, task=task)))

    def offloaded_run(self, name, seconds, host_load, local_load=QUIET):
        out = self.impact / "offload-out" / "1-2"
        xml = out / "ui" / "test-results" / "jvmTest" / f"TEST-app.fresence.ui.{name}.xml"
        xml.parent.mkdir(parents=True)
        xml.write_text(f'<?xml version="1.0"?><testsuite name="app.fresence.ui.{name}" tests="1" time="{seconds}"><testcase name="a" classname="x" time="1"/></testsuite>')
        if host_load:
            (out / "box.load").write_text(f"{host_load[0]} {host_load[1]} {host_load[2]}\n")
        since = self.impact / "gradle.start"
        since.write_text("")
        os.utime(since, (time.time() - 60, time.time() - 60))
        with mock.patch.object(verify_stamps, "box_load", return_value=local_load):
            return ratchet.run_rows(f"{self.impact / 'build'}:{self.impact / 'offload-out'}", str(since), "run", "95")

    def test_a_class_timed_on_a_loaded_offload_host_is_not_red_though_the_sender_box_is_quiet(self):
        self.seed_30_s_history()
        self.assertEqual(0, self.check(run=self.offloaded_run("OldTest", 45.0, self.BUSY)))

    def test_a_class_timed_on_an_offload_host_that_left_no_load_reading_is_not_red(self):
        self.seed_30_s_history()
        self.assertEqual(0, self.check(run=self.offloaded_run("OldTest", 45.0, None)))

    def test_a_real_growth_measured_on_a_quiet_offload_host_is_red(self):
        self.seed_30_s_history()
        self.assertEqual(1, self.check(run=self.offloaded_run("OldTest", 45.0, self.QUIET)))

    def advisory(self, run):
        errors = io.StringIO()
        with contextlib.redirect_stderr(errors), contextlib.redirect_stdout(io.StringIO()) as out:
            status = ratchet.check(self.root, str(self.costs), self.base, impact_dir=str(self.impact), run=run, advisory=True)
        return status, errors.getvalue() + out.getvalue()

    def test_a_lane_run_of_a_new_class_over_10_s_prints_the_advisory_and_one_under_it_prints_nothing(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        status, output = self.advisory(self.verified_run("NewTest", 11.0))
        self.assertEqual(0, status)
        self.assertEqual("slow_test_ratchet_advisory subject=NewTest old=none new=11.0 rule=new_class_over_10_s\n", output)
        self.assertEqual((0, ""), self.advisory(self.verified_run("NewTest", 9.0)))

    def test_a_lane_run_of_a_class_grown_by_a_fifth_prints_the_advisory_with_the_baseline_seconds(self):
        self.seed_30_s_history()
        status, output = self.advisory(self.verified_run("OldTest", 45.0))
        self.assertEqual(0, status)
        self.assertEqual("slow_test_ratchet_advisory subject=OldTest old=30.0 new=45.0 rule=class_grew_over_20_percent\n", output)

    def test_a_lane_run_on_a_loaded_box_prints_nothing_and_a_slow_test_trailer_does_not_silence_it(self):
        self.seed_30_s_history()
        self.assertEqual((0, ""), self.advisory(self.verified_run("OldTest", 45.0, load=self.BUSY)))
        self.assertEqual((0, ""), self.advisory(self.verified_run("OldTest", 31.0)))
        self.run_git("commit", "-q", "--allow-empty", "-m", "chore: why\n\nSlow-Test: needs the real clock")
        status, output = self.advisory(self.verified_run("OldTest", 45.0))
        self.assertEqual(0, status)
        self.assertIn("rule=class_grew_over_20_percent", output)

    def test_the_advisory_and_the_presubmit_judge_a_run_the_same_way(self):
        self.seed_30_s_history()
        for seconds, load in ((45.0, self.QUIET), (45.0, self.BUSY), (31.0, self.QUIET)):
            run = self.verified_run("OldTest", seconds, load=load)
            _, output = self.advisory(run)
            self.assertEqual(bool(self.check(run=run)), bool(output), (seconds, load))

    def test_the_advisory_cli_reads_the_xml_of_a_run_and_exits_0(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        xml = self.impact / "build" / "ui" / "test-results" / "jvmTest" / "TEST-app.fresence.ui.NewTest.xml"
        xml.parent.mkdir(parents=True)
        xml.write_text('<?xml version="1.0"?><testsuite name="app.fresence.ui.NewTest" tests="1" time="12.5"><testcase name="a" classname="x" time="12.5"/></testsuite>')
        since = self.impact / "since"
        since.write_text("")
        os.utime(since, (time.time() - 60, time.time() - 60))
        done = subprocess.run([sys.executable, "-I", str(Path(ratchet.__file__)), "--root", str(self.root), "--costs", str(self.costs),
                               "--advisory", "--run-build", str(self.impact / "build"), "--run-since", str(since), "--run-stamp", "lane"],
                              capture_output=True, text=True, env=dict(os.environ, FRESENCE_IMPACT_DIR=str(self.impact)))
        self.assertEqual(0, done.returncode, done.stderr)
        self.assertIn("slow_test_ratchet_advisory subject=NewTest old=none new=12.5 rule=new_class_over_10_s", done.stderr)

    def test_a_check_without_a_verified_run_does_not_judge_time(self):
        self.seed_30_s_history()
        self.cost("OldTest", 45.0, load=self.QUIET)
        self.assertEqual(0, self.check_untimed())

    def test_the_same_growth_on_a_loaded_box_or_a_box_short_of_memory_stays_green_via_the_fastest_of_5(self):
        self.seed_30_s_history()
        for load in (self.BUSY, self.SWAPPING):
            self.cost("OldTest", 45.0, load=load)
            self.assertEqual(30.0, ratchet.measure(self.root, str(self.costs))["seconds"]["OldTest"])
            self.assertEqual(0, self.check())

    def test_rows_without_a_load_row_behave_as_before(self):
        self.seed_30_s_history()
        self.cost("OldTest", 45.0)
        self.assertEqual(30.0, ratchet.measure(self.root, str(self.costs))["seconds"]["OldTest"])
        self.assertEqual(0, self.check())
        for _ in range(11):
            self.cost("OldTest", 45.0)
        self.assertEqual(1, self.check())

    def test_a_quiet_row_followed_by_a_loaded_one_falls_back_to_the_fastest_of_5(self):
        self.seed_30_s_history()
        self.cost("OldTest", 45.0, load=self.QUIET)
        self.cost("OldTest", 45.0, load=self.BUSY)
        self.assertEqual(30.0, ratchet.measure(self.root, str(self.costs))["seconds"]["OldTest"])

    def test_a_core_class_growing_in_a_quiet_row_is_red_at_once(self):
        self.core_class(30.0, runs=6)
        self.cost("CoreScenarioTest", 40.0, ":core:test", load=self.QUIET)
        self.assertEqual(40.0, ratchet.measure(self.root, str(self.costs))["seconds"]["core:CoreScenarioTest"])

    def core_class(self, seconds, runs=1):
        self.add_class("client/engine/core", "test", "CoreScenarioTest")
        for _ in range(runs):
            self.cost("CoreScenarioTest", seconds, ":core:test")

    def baseline_core(self):
        return json.loads((self.root / ratchet.BASELINE).read_text())["seconds"].get("core:CoreScenarioTest")

    def test_a_core_class_growing_past_the_baseline_turns_the_ratchet_red(self):
        self.run_git("switch", "-q", "master")
        self.core_class(30.0)
        ratchet.update(self.root, str(self.costs), raised=True, run=self.recorded_rows())
        self.commit("chore: core class seeded")
        self.run_git("switch", "-q", "-c", "core-work")
        self.run_git("commit", "-q", "--allow-empty", "-m", "chore: work")
        self.assertEqual(30.0, self.baseline_core())
        self.assertEqual(0, self.check())
        for _ in range(ratchet.RECENT_ROWS):
            self.cost("CoreScenarioTest", 40.0, ":core:test")
        self.assertEqual(1, self.check())

    def test_a_core_class_under_10_s_is_not_tracked_as_a_rise(self):
        self.core_class(9.0)
        self.commit("feat: a quick core class")
        self.assertEqual(0, self.check())

    def test_a_new_core_class_over_10_s_is_red(self):
        self.core_class(11.0)
        self.commit("feat: a slow core class")
        self.assertEqual(1, self.check())

    def test_core_rows_do_not_move_a_ui_class_of_the_same_name(self):
        self.add_class("client/engine/core", "test", "OldTest")
        self.cost("OldTest", 90.0, ":core:test")
        self.commit("feat: a core class named like a ui one")
        measured = ratchet.measure(self.root, str(self.costs))["seconds"]
        self.assertEqual((30.0, 90.0), (measured["OldTest"], measured["core:OldTest"]))

    def test_a_core_class_takes_the_lower_of_the_window_and_the_last_5_runs(self):
        for _ in range(10):
            self.cost("CoreScenarioTest", 60.0, ":core:test")
        self.core_class(30.0, runs=5)
        self.assertEqual(30.0, ratchet.measure(self.root, str(self.costs))["seconds"]["core:CoreScenarioTest"])

    def master_record(self, *entries):
        self.write("unsynced/check/master/red.json", json.dumps({"opened": 1, "first_red": "x", "entries": [
            {"check": f"slow_test_ratchet {s} {r}", "kind": "ratchet", "subject": s, "rule": r, "seconds": sec} for s, r, sec in entries]}))

    def grown_run(self, seconds=45.0):
        self.seed_30_s_history()
        self.write("client/ui/screens/build.gradle.kts", "plugins {}\n")
        self.commit("build: unrelated")
        return self.verified_run("OldTest", seconds)

    def test_a_submit_unrelated_to_a_class_master_holds_red_for_its_rise_is_left_out_and_exits_4(self):
        run = self.grown_run()
        self.master_record(("OldTest", "class_grew_over_20_percent", 45.0))
        self.assertEqual(1, ratchet.check(self.root, str(self.costs), self.base, impact_dir=str(self.impact), run=run, held={}))
        self.assertEqual(ratchet.RED_ON_MASTER_EXIT, self.check(run=run))

    def test_a_rise_worse_than_master_holds_by_over_a_fifth_stays_red(self):
        self.master_record(("OldTest", "class_grew_over_20_percent", 45.0 / 1.21))
        self.assertEqual(1, self.check(run=self.grown_run()))

    def test_a_rise_up_to_a_fifth_over_master_seconds_is_left_out(self):
        self.master_record(("OldTest", "class_grew_over_20_percent", 45.0 / 1.19))
        self.assertEqual(ratchet.RED_ON_MASTER_EXIT, self.check(run=self.grown_run()))

    def test_a_rise_master_holds_under_another_rule_stays_red(self):
        self.master_record(("OldTest", "new_class_over_10_s", 45.0))
        self.assertEqual(1, self.check(run=self.grown_run()))

    def test_a_held_rise_beside_a_rise_master_does_not_hold_is_red_for_the_second_only(self):
        self.master_record(("OldTest", "class_grew_over_20_percent", 45.0))
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        run = self.grown_run() + self.verified_run("NewTest", 11.0)
        errors = io.StringIO()
        with contextlib.redirect_stderr(errors):
            self.assertEqual(1, self.check(run=run))
        self.assertIn("slow_test_ratchet_red subject=NewTest", errors.getvalue())
        self.assertNotIn("slow_test_ratchet_red subject=OldTest", errors.getvalue())
        self.assertIn("slow_test_ratchet_left_out subject=OldTest rule=class_grew_over_20_percent master_seconds=45.0", errors.getvalue())

    def test_the_advisory_names_a_rise_master_holds_as_left_out_and_exits_0(self):
        run = self.grown_run()
        self.master_record(("OldTest", "class_grew_over_20_percent", 45.0))
        status, output = self.advisory(run)
        self.assertEqual(0, status)
        self.assertEqual("slow_test_ratchet_left_out subject=OldTest rule=class_grew_over_20_percent master_seconds=45.0\n", output)

    def test_a_slow_test_trailer_still_allows_nothing_but_a_baseline_rise_and_a_left_out_rise_needs_none(self):
        run = self.grown_run()
        self.master_record(("OldTest", "class_grew_over_20_percent", 45.0))
        self.run_git("commit", "-q", "--allow-empty", "-m", "chore: why\n\nSlow-Test: needs the real clock")
        self.assertEqual(ratchet.RED_ON_MASTER_EXIT, self.check(run=run))

    def test_the_record_holds_only_ratchet_entries_of_the_main_checkout(self):
        self.write("unsynced/check/master/red.json", json.dumps({"entries": [
            {"check": ":screens:jvmTest A.b", "kind": "test", "line": "A > b: boom"},
            {"kind": "ratchet", "subject": "OldTest", "rule": "new_class_over_10_s", "seconds": 12.0}]}))
        self.assertEqual({("OldTest", "new_class_over_10_s"): 12.0}, ratchet.held_in_record(self.root))
        self.assertEqual({}, ratchet.held_in_record(self.root / "elsewhere"))

    def test_a_master_judgement_is_not_narrowed_by_what_a_change_touched(self):
        self.seed_30_s_history()
        self.cost("OldTest", 45.0, load=self.QUIET)
        self.cost("BystanderTest", 2.0)
        rows = [line.split("\t") for line in self.costs.read_text().splitlines()]
        found, measured = ratchet.master_violations(self.root, str(self.costs), stamp_id=rows[-3][1])
        self.assertEqual([("OldTest", 30.0, 45.0, "class_grew_over_20_percent")], found)
        self.assertIn("OldTest", measured)

    BASELINE = {"seconds": {"TileTextFitTest": 1.9, "card:SlotFitTest": 14.7, "OldTest": 30.0}, "compose": {"client/ui/screens": 1}}
    SUBMIT_549BA6805 = (("TileTextFitRegistryEnglishOnANarrowCardTest", 21.8, ":screens:jvmTest"), ("TileTextFitTest", 15.5, ":screens:jvmTest"),
                        ("ViewerModelChaosTest", 34.5, ":screens:jvmTest"), ("SlotFitTest", 18.9, ":card:jvmTest"))

    def replay_549ba6805(self, held):
        for name in ("TileTextFitRegistryEnglishOnANarrowCardTest", "TileTextFitTest", "ViewerModelChaosTest"):
            self.add_class("client/ui/screens", "jvmTest", name)
        self.write("client/ui/card/src/jvmTest/kotlin/SlotFitTest.kt", "class SlotFitTest {\n @Test fun a() {}\n}\n")
        self.write(ratchet.BASELINE, json.dumps(self.BASELINE))
        self.commit("chore: baseline of the replay")
        self.base = self.rev("HEAD")
        self.write("client/ui/screens/build.gradle.kts", "plugins {}\n")
        self.commit("build: the submit")
        run = [row for name, seconds, task in self.SUBMIT_549BA6805 for row in self.verified_run(name, seconds, task=task)[:1]]
        run += self.verified_run("OldTest", 1.0, task=":screens:jvmTest")[1:]
        if held:
            self.master_record(*((subject, rule, seconds) for subject, rule, seconds in held))
        errors = io.StringIO()
        with contextlib.redirect_stderr(errors):
            status = self.check(run=run)
        return status, errors.getvalue().splitlines()

    def test_the_four_rises_of_submit_549ba6805_are_left_out_against_a_record_holding_them_and_red_against_an_empty_one(self):
        held = [("TileTextFitRegistryEnglishOnANarrowCardTest", "new_class_over_10_s", 21.8),
                ("TileTextFitTest", "class_grew_over_20_percent", 15.5), ("ViewerModelChaosTest", "new_class_over_10_s", 34.5),
                ("card:SlotFitTest", "class_grew_over_20_percent", 18.9)]
        status, lines = self.replay_549ba6805(held)
        self.assertEqual(ratchet.RED_ON_MASTER_EXIT, status)
        self.assertEqual(4, len([line for line in lines if line.startswith("slow_test_ratchet_left_out ")]))
        self.assertEqual([], [line for line in lines if line.startswith("slow_test_ratchet_red ")])

    def test_the_four_rises_of_submit_549ba6805_are_red_against_an_empty_record(self):
        status, lines = self.replay_549ba6805([])
        self.assertEqual(1, status)
        self.assertEqual(4, len([line for line in lines if line.startswith("slow_test_ratchet_red ")]))

    def baseline_bytes(self):
        return (self.root / ratchet.BASELINE).read_bytes()

    def foreign_rows(self, *classes):
        for name, seconds in classes:
            for _ in range(ratchet.UPDATE_RUNS):
                self.cost(name, seconds)

    def own_xml(self, name, seconds, age=0, build="unsynced/app/build"):
        xml = self.root / build / "ui" / "test-results" / "jvmTest" / f"TEST-app.fresence.ui.{name}.xml"
        xml.parent.mkdir(parents=True, exist_ok=True)
        xml.write_text(f'<?xml version="1.0"?><testsuite name="app.fresence.ui.{name}" tests="1" time="{seconds}"><testcase name="a" classname="x" time="1"/></testsuite>')
        os.utime(xml, (time.time() - age, time.time() - age))

    def raise_cli(self, *extra):
        return subprocess.run([sys.executable, "-I", str(Path(ratchet.__file__)), "--root", str(self.root), "--costs", str(self.costs),
                               "--base", self.rev("HEAD"), "--update", "--raise", *extra],
                              capture_output=True, text=True, env=dict(os.environ, FRESENCE_IMPACT_DIR=str(self.impact)))

    def test_a_raise_in_a_tree_with_no_run_of_its_own_changes_no_entry_though_costs_hold_rows_of_other_trees(self):
        self.foreign_rows(("OldTest", 90.0), ("BystanderTest", 80.0))
        before = self.baseline_bytes()
        done = self.raise_cli()
        self.assertEqual(1, done.returncode, done.stderr)
        self.assertEqual(before, self.baseline_bytes())
        self.assertIn("slow_test_ratchet_hint no_run_rows", done.stderr)

    def test_a_raise_changes_only_the_class_its_own_run_measured_and_takes_the_value_of_that_run(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.foreign_rows(("OldTest", 90.0), ("BystanderTest", 80.0), ("NewTest", 40.0))
        self.own_xml("NewTest", 15.5)
        before = json.loads(self.baseline_bytes())
        done = self.raise_cli()
        self.assertEqual(0, done.returncode, done.stderr)
        after = json.loads(self.baseline_bytes())
        self.assertEqual({"NewTest": 15.5}, {k: v for k, v in after["seconds"].items() if before["seconds"].get(k) != v})
        self.assertEqual(before["compose"], after["compose"])

    def test_a_raise_leaves_the_bytes_of_every_other_entry_alone(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.foreign_rows(("OldTest", 90.0))
        self.own_xml("NewTest", 15.5)
        before = self.baseline_bytes().decode().splitlines()
        self.assertEqual(0, self.raise_cli().returncode)
        after = self.baseline_bytes().decode().splitlines()
        self.assertEqual([line for line in before if "OldTest" in line or "BystanderTest" in line or "compose" in line],
                         [line for line in after if "OldTest" in line or "BystanderTest" in line or "compose" in line])
        self.assertEqual(len(before) + 1, len(after))

    def test_a_raise_skips_a_result_older_than_the_base_of_the_tree_and_says_so(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.own_xml("NewTest", 15.5, age=10 * 365 * 86400)
        before = self.baseline_bytes()
        done = self.raise_cli()
        self.assertEqual(1, done.returncode, done.stderr)
        self.assertEqual(before, self.baseline_bytes())
        self.assertIn("since=", done.stderr)

    def test_a_raise_reads_an_explicit_run_build_and_since(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.own_xml("NewTest", 12.5, build="elsewhere")
        since = self.impact / "since"
        since.write_text("")
        os.utime(since, (time.time() - 60, time.time() - 60))
        done = self.raise_cli("--run-build", str(self.root / "elsewhere"), "--run-since", str(since))
        self.assertEqual(0, done.returncode, done.stderr)
        self.assertEqual(12.5, json.loads(self.baseline_bytes())["seconds"]["NewTest"])

    def test_a_lowering_update_does_not_read_a_run_and_keeps_its_meaning(self):
        self.foreign_rows(("OldTest", 10.0))
        self.own_xml("OldTest", 99.0)
        done = subprocess.run([sys.executable, "-I", str(Path(ratchet.__file__)), "--root", str(self.root), "--costs", str(self.costs), "--update"],
                              capture_output=True, text=True)
        self.assertEqual(0, done.returncode, done.stderr)
        self.assertEqual(10.0, json.loads(self.baseline_bytes())["seconds"]["OldTest"])

    def test_only_test_source_sets_count_as_compose_classes(self):
        self.add_class("client/ui/screens", "commonMain", "NotATest", compose=True)
        self.assertEqual({"client/ui/screens": 1}, ratchet.measure(self.root, str(self.costs))["compose"])


class SubmitTest(unittest.TestCase):
    run_git, write, add_class, commit = RepoTest.run_git, RepoTest.write, RepoTest.add_class, RepoTest.commit

    def setUp(self):
        RepoTest.setUp(self)
        repo = Path(__file__).resolve().parents[2]
        self.run_git("switch", "-q", "master")
        for source in [repo / "tools/test/verify", *(repo / "tools").glob("*/*.py")]:
            target = self.root / source.relative_to(repo)
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(source, target)
        self.write("tools/build/gradle", "#!/bin/sh\n")
        (self.root / "tools/build/gradle").chmod(0o755)
        self.write(".gitignore", "unsynced/\n__pycache__/\n")
        self.commit("chore: dev")
        self.run_git("switch", "-q", "-C", "work")

    def submit(self, path):
        env = {k: v for k, v in os.environ.items() if not k.startswith(("GIT_", "VERIFY_", "FRESENCE_", "CLAUDE"))}
        env["FRESENCE_SUBMIT_RUN"] = "0"
        return subprocess.run(["bash", str(self.root / "tools/test/verify"), "--submit", path], cwd=self.root, env=env, capture_output=True, text=True)

    def test_a_second_compose_class_is_refused_at_submit(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest", compose=True)
        self.commit("test: new")
        done = self.submit("client/ui/screens/src/jvmTest/kotlin/NewTest.kt")
        self.assertEqual(1, done.returncode, done.stderr)
        self.assertIn("subject=client/ui/screens old=1 new=2 rule=compose_class_count_grew", done.stderr)

    def test_a_plain_test_class_is_submitted(self):
        self.add_class("client/ui/screens", "jvmTest", "NewTest")
        self.commit("test: new")
        done = self.submit("client/ui/screens/src/jvmTest/kotlin/NewTest.kt")
        self.assertEqual(0, done.returncode, done.stderr)
        self.assertIn("tools/test/verify: submitted", done.stderr)


if __name__ == "__main__":
    unittest.main()
