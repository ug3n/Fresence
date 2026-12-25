# /// script
# requires-python = ">=3.11"
# dependencies = ["pillow", "numpy"]
# ///
import importlib.util
import tempfile
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("audit_diff", Path(__file__).with_name("audit-diff.py"))
audit_diff = importlib.util.module_from_spec(spec)
spec.loader.exec_module(audit_diff)


def unnamed(layout: str) -> int:
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "audit.layout.txt"
        path.write_text(layout)
        return audit_diff.unnamed_controls(path)


class UnnamedControlsTest(unittest.TestCase):
    def test_a_click_node_with_a_description_inside_is_named(self):
        self.assertEqual(unnamed('20 52 40 40 click<48\n28 60 24 24 "Back"\n'), 0)

    def test_a_click_node_with_its_own_text_is_named(self):
        self.assertEqual(unnamed('110 264 164 20 click<48 14sp 1l "Version 0.9.2"\n'), 0)

    def test_a_click_node_with_text_inside_is_named(self):
        self.assertEqual(unnamed('28 368 328 134 click\n100 380 204 48 16sp 2l "Security"\n'), 0)

    def test_an_icon_button_without_a_description_is_unnamed(self):
        self.assertEqual(unnamed('20 52 40 40 click<48\n68 58 113.5 28 22sp 1l "About"\n'), 1)

    def test_text_outside_the_bounds_does_not_name_a_control(self):
        self.assertEqual(unnamed('20 52 40 40 click<48\n20 100 40 20 14sp 1l "Below"\n20 52 40 40 click<48\n'), 2)

    def test_non_control_lines_are_ignored(self):
        self.assertEqual(unnamed('# audit sheet\n16 12 80.5 20 14sp 1l "about"\n'), 0)


if __name__ == "__main__":
    unittest.main()
