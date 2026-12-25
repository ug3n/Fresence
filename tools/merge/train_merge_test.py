# /// script
# requires-python = ">=3.11"
# ///
import json
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import train_merge as merge  # noqa: E402

TASKS = "client/ui/screens/nightly-tests.txt"
WEIGHTS = "client/ui/screens/test-weights.tsv"
BASELINE = "tools/test/slow-test-baseline.json"


class LineMergeTest(unittest.TestCase):
    def test_edits_of_neighbouring_lines_both_apply(self):
        base = "- [ ] 1.1\n- [ ] 1.2\n- [ ] 1.3\n- [ ] 1.4\n"
        ours = "- [x] 1.1\n- [x] 1.2\n- [ ] 1.3\n- [ ] 1.4\n"
        theirs = "- [ ] 1.1\n- [ ] 1.2\n- [x] 1.3\n- [ ] 1.4\n"
        self.assertEqual(merge.merge_text(TASKS, base, ours, theirs), "- [x] 1.1\n- [x] 1.2\n- [x] 1.3\n- [ ] 1.4\n")

    def test_one_line_changed_by_both_sides_differently_is_a_conflict(self):
        base = "a\nb\nc\n"
        self.assertIsNone(merge.merge_text(TASKS, base, "a\nB\nc\n", "a\nb2\nc\n"))

    def test_one_line_changed_by_both_sides_alike_applies_once(self):
        base = "a\nb\nc\nd\n"
        self.assertEqual(merge.merge_text(TASKS, base, "a\nB\nc\nd\n", "a\nB\nc\nD\n"), "a\nB\nc\nD\n")

    def test_both_sides_appending_keep_both_lines(self):
        self.assertEqual(merge.merge_text(TASKS, "a\n", "a\nb\n", "a\nc\n"), "a\nb\nc\n")

    def test_an_insert_inside_a_range_the_other_side_rewrote_is_a_conflict(self):
        base = "a\nb\nc\nd\n"
        self.assertIsNone(merge.merge_text(TASKS, base, "a\nX\nd\n", "a\nb\nY\nc\nd\n"))

    def test_deleting_neighbouring_lines_on_both_sides_deletes_both(self):
        base = "a\nb\nc\nd\n"
        self.assertEqual(merge.merge_text(TASKS, base, "a\nc\nd\n", "a\nb\nd\n"), "a\nd\n")

    def test_a_file_without_a_merge_here_is_not_merged(self):
        self.assertFalse(merge.merges("client/engine/core/Feed.kt"))
        self.assertTrue(merge.merges("client/ui/screens/nightly-tests.txt"))

class RowMergeTest(unittest.TestCase):
    def test_a_new_row_added_by_both_sides_under_one_key_is_a_conflict(self):
        base = "A\t1.0\n"
        self.assertIsNone(merge.merge_text(WEIGHTS, base, base + "B\t2.0\n", base + "B\t3.0\n"))

    def test_different_new_rows_land_together(self):
        base = "A\t1.0\n"
        self.assertEqual(merge.merge_text(WEIGHTS, base, base + "B\t2.0\n", base + "C\t3.0\n"), "A\t1.0\nB\t2.0\nC\t3.0\n")


class JsonMergeTest(unittest.TestCase):
    def dump(self, value):
        return merge.dump_json(value)

    def test_different_keys_of_one_map_merge(self):
        base = {"seconds": {"A": 1.0, "B": 2.0}, "compose": {"client/ui/screens": 3}}
        ours = {"seconds": {"A": 1.5, "B": 2.0}, "compose": {"client/ui/screens": 3}}
        theirs = {"seconds": {"A": 1.0, "B": 2.0, "C": 0.1}, "compose": {"client/ui/screens": 3}}
        merged = merge.merge_text(BASELINE, self.dump(base), self.dump(ours), self.dump(theirs))
        self.assertEqual(json.loads(merged), {"seconds": {"A": 1.5, "B": 2.0, "C": 0.1}, "compose": {"client/ui/screens": 3}})
        self.assertEqual(merged, self.dump(json.loads(merged)))

    def test_a_counter_both_sides_raised_is_a_conflict(self):
        base = {"compose": {"client/ui/screens": 3}}
        self.assertIsNone(merge.merge_text(BASELINE, self.dump(base), self.dump({"compose": {"client/ui/screens": 4}}), self.dump({"compose": {"client/ui/screens": 4}})))

    def test_a_key_deleted_by_one_side_and_changed_by_the_other_is_a_conflict(self):
        base = {"seconds": {"A": 1.0}}
        self.assertIsNone(merge.merge_text(BASELINE, self.dump(base), self.dump({"seconds": {}}), self.dump({"seconds": {"A": 2.0}})))

    def test_a_base_in_another_layout_is_not_merged(self):
        self.assertIsNone(merge.merge_text(BASELINE, '{"seconds": {}}\n', '{"seconds": {"A": 1}}\n', '{"seconds": {"B": 1}}\n'))


if __name__ == "__main__":
    unittest.main()
