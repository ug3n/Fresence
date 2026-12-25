#!/usr/bin/env python3
"""Resume of a tools/run/paths row on fake instances: no stand, display or app is touched."""
import contextlib
import importlib.machinery
import importlib.util
import io
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.dont_write_bytecode = True
loader = importlib.machinery.SourceFileLoader("paths_tool", str(Path(__file__).with_name("paths")))
paths = importlib.util.module_from_spec(importlib.util.spec_from_loader(loader.name, loader))
loader.exec_module(paths)


class Fake:
    def __init__(self):
        self.calls = []
        self.broken = set()

    def __getattr__(self, verb):
        if verb not in ("start", "stop", "open", "tap", "net", "shot"):
            raise AttributeError(verb)

        def call(*args):
            if verb in self.broken:
                raise paths.Failed(f"{verb} is broken")
            self.calls.append((verb, *args))
        return call


class Phone(Fake):
    def release(self):
        self.calls.append(("release",))


class Resume(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        saved = paths.OUT, paths.ROWS, dict(paths.DEVICES), paths.server_log
        self.addCleanup(lambda: self.undo(*saved))
        paths.OUT, paths.ROWS = self.root / "out", self.root
        paths.server_log = lambda since: ""
        self.a, self.p = Fake(), Phone()
        self.a.log = self.p.log = self.root / "no.log"
        paths.DEVICES.update({"A": self.a, "P": self.p})

    def undo(self, out, rows, devices, server_log):
        paths.OUT, paths.ROWS, paths.server_log = out, rows, server_log
        paths.DEVICES.clear()
        paths.DEVICES.update(devices)

    def row(self, *steps):
        path = self.root / "r.row"
        path.write_text("\n".join(steps))
        return paths.Row(path)

    def quiet(self, call, *args):
        with contextlib.redirect_stdout(io.StringIO()) as out:
            result = call(*args)
        return result, out.getvalue()

    def resume(self, row, step=0):
        start, state = row.resume_point(step)
        return self.quiet(row.execute, start, state)

    def test_a_failed_step_resumes_with_the_variables_of_earlier_ones(self):
        steps = ("set link abc", "start A", "open A $link", "tap A 1 2", "stop A")
        self.a.broken = {"tap"}
        result, _ = self.quiet(self.row(*steps).execute)
        self.assertEqual("FAIL", result[0])
        self.a.broken, self.a.calls = set(), []
        row = self.row(*steps)
        self.assertEqual(4, row.resume_point()[0])
        result, _ = self.resume(row)
        self.assertEqual("pass", result[0])
        self.assertEqual([("tap", "1", "2"), ("stop",)], self.a.calls)
        self.assertEqual({"link": "abc"}, row.vars)
        self.assertEqual(5, len((row.dir / "steps.tsv").read_text().split("\n")) - 1)

    def test_a_variable_set_after_the_resumed_step_is_not_restored(self):
        steps = ("set a 1", "set b 2", "start A", "set a 3")
        self.quiet(self.row(*steps).execute)
        row = self.row(*steps)
        row.restore(row.resume_point(2)[1]["marks"][0], {})
        self.assertEqual({"a": "1"}, row.vars)

    def test_a_cut_network_is_put_back_for_the_step_resumed_from(self):
        steps = ("start A", "net A off", "tap A 1 2", "net A on", "tap A 3 4")
        self.quiet(self.row(*steps).execute)
        self.a.calls = []
        self.resume(self.row(*steps), 3)
        self.assertEqual([("net", "off"), ("tap", "1", "2"), ("net", "on"), ("tap", "3", "4")], self.a.calls)

    def test_a_phone_released_by_the_row_end_is_cut_again(self):
        steps = ("start P", "net P off", "tap P 1 2")
        self.p.broken = {"tap"}
        self.quiet(self.row(*steps).execute)
        self.p.broken, self.p.calls = set(), []
        self.resume(self.row(*steps))
        self.assertEqual([("net", "off"), ("tap", "1", "2"), ("release",)], self.p.calls)

    def test_a_step_past_the_one_reached_is_refused(self):
        steps = ("start A", "tap A 1 2", "stop A")
        self.a.broken = {"tap"}
        self.quiet(self.row(*steps).execute)
        with self.assertRaisesRegex(paths.Failed, "got through 1 of 3"):
            self.row(*steps).resume_point(3)

    def test_a_state_of_another_stand_is_refused(self):
        self.quiet(self.row("start A").execute)
        port = paths.PORT
        self.addCleanup(setattr, paths, "PORT", port)
        paths.PORT = "1"
        with self.assertRaisesRegex(paths.Failed, "this environment is"):
            self.row("start A").resume_point(1)

    def test_an_edited_earlier_step_is_named(self):
        self.a.broken = {"tap"}
        self.quiet(self.row("start A", "tap A 1 2").execute)
        self.a.broken = set()
        _, out = self.resume(self.row("start A x", "tap A 1 2"))
        self.assertIn("steps before 2 changed", out)


class Displays(unittest.TestCase):
    def test_the_environment_moves_the_named_instances_only(self):
        self.assertEqual({"A": 81, "B": 42, "C": 84}, paths.displays("A=81,C=84"))

    def test_two_instances_on_one_display_are_refused(self):
        with self.assertRaises(SystemExit):
            paths.displays("A=42")


@unittest.skipUnless(shutil.which("tesseract") and shutil.which("magick"), "needs tesseract and magick")
class Ocr(unittest.TestCase):
    def test_a_small_label_misread_at_the_first_size_is_found(self):
        with tempfile.TemporaryDirectory() as temp:
            card = Path(temp) / "card.png"
            shutil.copy(Path(__file__).with_name("testdata") / "paths-small-label.png", card)
            self.assertEqual(1, len(paths.find(card, "Computer is on")))
            self.assertEqual([], paths.find(card, "Computer is off"))


if __name__ == "__main__":
    unittest.main()
