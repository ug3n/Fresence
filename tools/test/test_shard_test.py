# /// script
# requires-python = ">=3.11"
# ///
import json
import re
import subprocess
import sys
import tempfile
import time
import unittest
from fnmatch import fnmatchcase
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import test_shard  # noqa: E402

SCRIPT = Path(__file__).parent / "test_shard.py"
REAL_WEIGHTS = Path(__file__).resolve().parents[2] / "client/ui/screens/test-weights.tsv"

SUITE = """<testsuite name="{name}" tests="2" time="99.0">
  <testcase name="a[jvm]" classname="{cls}" time="{a}"/>
  <testcase name="b[jvm]" classname="{cls}$Nested" time="{b}"/>
</testsuite>
"""


def write_xml(directory, name, cls, a, b):
    Path(directory, f"TEST-{cls}.xml").write_text(SUITE.format(name=name, cls=cls, a=a, b=b))


class WeightsTest(unittest.TestCase):
    def test_a_class_sums_its_testcases_and_nested_classes_and_ignores_the_suite_time(self):
        with tempfile.TemporaryDirectory() as tmp:
            write_xml(tmp, "FooTest[jvm]", "app.FooTest", "1.5", "2.0")
            self.assertEqual(test_shard.class_seconds(tmp), {"app.FooTest": 3.5})

    def test_a_class_seen_in_several_directories_takes_the_median(self):
        with tempfile.TemporaryDirectory() as tmp:
            dirs = []
            for i, seconds in enumerate(["10", "30", "20"]):
                d = Path(tmp, str(i))
                d.mkdir()
                write_xml(d, "FooTest", "app.FooTest", seconds, "0")
                dirs.append(d)
            only_here = Path(tmp, "x")
            only_here.mkdir()
            write_xml(only_here, "BarTest", "app.BarTest", "7", "0")
            merged = test_shard.merge_dirs(dirs + [only_here])
            self.assertEqual(merged["app.FooTest"], 20.0)
            self.assertEqual(merged["app.BarTest"], 7.0)

    def test_the_file_round_trips_longest_first(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp, "w.tsv")
            test_shard.write_weights(out, {"a.Short": 1.0, "a.Long": 9.0})
            self.assertEqual(out.read_text(), "a.Long\t9.0\na.Short\t1.0\n")
            self.assertEqual(test_shard.read_weights(out), {"a.Long": 9.0, "a.Short": 1.0})


class PartitionTest(unittest.TestCase):
    def test_every_class_lands_in_exactly_one_shard_known_or_not(self):
        weights = {f"k.K{i}": float(i) for i in range(40)}
        classes = list(weights) + [f"u.Unknown{i}" for i in range(30)] + ["k.K3$Inner"]
        for n in (1, 2, 3, 5):
            shards = test_shard.partition(classes, weights, n)
            self.assertEqual(len(shards), n)
            self.assertEqual(sum(len(s) for s in shards), len(set(shards[0].union(*shards))))
            self.assertEqual(set().union(*shards), {test_shard.top_level(c) for c in classes})

    def test_the_split_does_not_depend_on_the_order_of_the_classes(self):
        weights = {f"k.K{i}": float(i % 7) for i in range(30)}
        classes = list(weights) + ["u.A", "u.B"]
        self.assertEqual(test_shard.partition(classes, weights, 3), test_shard.partition(classes[::-1], weights, 3))

    def test_an_unknown_class_goes_where_its_name_hashes_whatever_else_is_in_the_list(self):
        small = test_shard.partition(["u.A"], {}, 4)
        big = test_shard.partition(["u.A", "k.B", "k.C"], {"k.B": 5.0, "k.C": 3.0}, 4)
        self.assertEqual([i for i, s in enumerate(small) if "u.A" in s], [i for i, s in enumerate(big) if "u.A" in s])

    def test_a_class_dropped_from_the_weights_file_still_runs(self):
        shards = test_shard.partition(["k.A", "k.B"], {"k.A": 5.0}, 2)
        self.assertEqual(set().union(*shards), {"k.A", "k.B"})

    def test_the_real_weights_split_evenly(self):
        weights = test_shard.read_weights(REAL_WEIGHTS)
        self.assertGreater(len(weights), 100)
        heaviest = max(weights.values())
        for n in (2, 3, 4):
            shards = test_shard.partition(weights, weights, n)
            self.assertEqual(sum(len(s) for s in shards), len(weights))
            sums = [sum(weights[c] for c in s) for s in shards]
            self.assertLessEqual(max(sums) - min(sums), heaviest, f"n={n} sums={sums}")
            self.assertLessEqual(max(sums), sum(weights.values()) / n + heaviest)

    def test_a_shard_outside_one_to_n_is_refused(self):
        for text in ("0/3", "4/3", "x/3", "1", "1/"):
            with self.assertRaises(ValueError, msg=text):
                test_shard.parse_shard(text)
        self.assertEqual(test_shard.parse_shard("2/3"), (2, 3, None))

    def test_shares_need_one_positive_integer_per_shard(self):
        for text in ("1/2:3", "1/2:3,0", "1/2:3,x", "1/2:3,2,1", "1/2:", "1/2:3,,2"):
            with self.assertRaises(ValueError, msg=text):
                test_shard.parse_shard(text)
        self.assertEqual(test_shard.parse_shard("1/2:6,5"), (1, 2, [6, 5]))

    def test_equal_shares_give_the_even_split(self):
        weights = test_shard.read_weights(REAL_WEIGHTS)
        for n in (2, 3):
            self.assertEqual(test_shard.partition(weights, weights, n, [1] * n), test_shard.partition(weights, weights, n))

    def test_the_real_weights_split_by_the_shares(self):
        weights = test_shard.read_weights(REAL_WEIGHTS)
        heaviest = max(weights.values())
        for shares in ([6, 5], [3, 2, 2], [1, 2]):
            shards = test_shard.partition(weights, weights, len(shares), shares)
            self.assertEqual(sum(len(s) for s in shards), len(weights))
            finish = [sum(weights[c] + test_shard.CLASS_OVERHEAD for c in s) / share for s, share in zip(shards, shares)]
            self.assertLessEqual(max(finish) - min(finish), heaviest, f"shares={shares} finish={finish}")


SLOW = "app.SlowTest"
SLOW_METHODS = {"a": 10.0, "b": 8.0, "c": 5.0, "d": 3.0}
SLOW_FIXTURE = {"weights": {SLOW: 26.0, "app.A": 9.0, "app.B": 5.0, "app.C": 2.0}, "methods": {SLOW: SLOW_METHODS}}


def matches(pattern, name, method):
    return any(fnmatchcase(text, p) for p in (pattern, pattern + "$*") for text in (name, f"{name}.{method}"))


def runs(patterns, name, method):
    """What Gradle's filter does with the lines assign printed: a test runs when an include matches and no exclude does.
    TestPlugin adds "<line>$*" to every include line, so a whole class covers its nested classes."""
    included = any(matches(p, name, method) for p in patterns if not p.startswith("!"))
    excluded = any(fnmatchcase(f"{name}.{method}", p[1:]) for p in patterns if p.startswith("!"))
    return included and not excluded


class MethodUnitsTest(unittest.TestCase):
    def shards(self, n, classes=None, **extra):
        weights = {**SLOW_FIXTURE["weights"], **extra.get("weights", {})}
        return test_shard.partition(classes or list(weights), weights, n, methods=SLOW_FIXTURE["methods"])

    def test_a_26_second_class_splits_over_two_shards_within_20_percent(self):
        shards = test_shard.partition([SLOW], {SLOW: 26.0}, 2, methods=SLOW_FIXTURE["methods"])
        sums = [sum(SLOW_METHODS[u.partition("#")[2]] for u in s) for s in shards]
        self.assertTrue(all(sums), sums)
        self.assertLess(abs(sums[0] - sums[1]) / max(sums), 0.2, sums)

    def test_every_method_lands_in_exactly_one_shard(self):
        for n in (1, 2, 3, 5):
            shards = self.shards(n)
            units = [u for s in shards for u in s]
            self.assertEqual(len(units), len(set(units)))
            self.assertEqual({u for u in units if u.startswith(SLOW)}, {f"{SLOW}#{m}" for m in SLOW_METHODS})
            self.assertEqual({u for u in units if "#" not in u}, {"app.A", "app.B", "app.C"})

    def test_the_filter_runs_exactly_the_assigned_methods_and_a_method_the_file_does_not_know(self):
        universe = [*SLOW_METHODS, "brandNewMethod"]
        for n in (2, 3):
            shards = self.shards(n)
            lines = [test_shard.patterns(shards, i, SLOW_FIXTURE["methods"]) for i in range(n)]
            for method in universe:
                for name in (SLOW, f"{SLOW}$Inner"):
                    self.assertEqual(sum(runs(p, name, method) for p in lines), 1, f"n={n} {name} {method} {lines}")
            for i in range(n):
                assigned = {u.partition("#")[2] for u in shards[i] if u.startswith(SLOW)}
                ran = {m for m in SLOW_METHODS if runs(lines[i], SLOW, m)}
                self.assertEqual(ran, assigned, f"n={n} shard={i + 1}")

    def test_whole_classes_print_their_name_alone(self):
        shards = test_shard.partition(["app.A", "app.B"], {"app.A": 9.0, "app.B": 5.0}, 2)
        printed = sorted(l for i in range(2) for l in test_shard.patterns(shards, i, {}))
        self.assertEqual(printed, ["app.A", "app.B"])

    def test_without_a_methods_file_the_class_stays_whole(self):
        with tempfile.TemporaryDirectory() as tmp:
            weights = Path(tmp, "w.tsv")
            weights.write_text(f"{SLOW}\t26.0\napp.A\t9.0\n")
            self.assertEqual(test_shard.read_methods(weights), {})
            out = [subprocess.run([sys.executable, "-I", SCRIPT, "assign", weights, f"{i}/2"], input=f"{SLOW}\napp.A\n",
                                  capture_output=True, text=True, check=True).stdout.split() for i in (1, 2)]
            self.assertEqual(sorted(sum(out, [])), ["app.A", SLOW])

    def test_the_weights_file_keeps_methods_of_classes_over_20_seconds_in_a_file_beside_it(self):
        with tempfile.TemporaryDirectory() as tmp:
            xml = Path(tmp, "xml")
            xml.mkdir()
            cases = "".join(f'<testcase name="{m}[jvm]" classname="{SLOW}" time="{s}"/>' for m, s in SLOW_METHODS.items())
            Path(xml, "TEST-slow.xml").write_text(f"<testsuite>{cases}</testsuite>")
            write_xml(xml, "FastTest", "app.FastTest", "1", "2")
            out = Path(tmp, "w.tsv")
            self.assertEqual(test_shard.main(["x", "weights", str(out), str(xml)]), 0)
            self.assertEqual(test_shard.read_weights(out)[SLOW], 26.0)
            self.assertEqual(test_shard.read_methods(out), {SLOW: SLOW_METHODS})
            self.assertEqual(sorted(test_shard.read_weights(out)), ["app.FastTest", SLOW])


class MethodFileTest(unittest.TestCase):
    def method_rows(self, cases):
        with tempfile.TemporaryDirectory() as tmp:
            body = "".join(f'<testcase name="{n}" classname="{c}" time="{t}"/>' for c, n, t in cases)
            Path(tmp, "TEST-x.xml").write_text(f"<testsuite>{body}</testsuite>")
            return test_shard.method_seconds(tmp)

    def test_a_class_with_a_parameterized_test_keeps_no_method_rows_and_stays_whole(self):
        rows = self.method_rows([
            ("app.PTest", "plain[jvm]", 5), ("app.PTest", "cases[0][jvm]", 5), ("app.PTest", "cases[1][jvm]", 5),
            ("app.QTest", "typed(int)[jvm]", 5), ("app.QTest", "plain[jvm]", 5),
            ("app.RTest", "a[jvm]", 5), ("app.RTest", "b[jvm]", 5),
        ])
        self.assertEqual(rows, {"app.RTest#a": 5.0, "app.RTest#b": 5.0})

    def test_a_parameterized_class_is_not_split_by_the_weights_command(self):
        with tempfile.TemporaryDirectory() as tmp:
            xml = Path(tmp, "xml")
            xml.mkdir()
            cases = "".join(f'<testcase name="{m}[jvm]" classname="{SLOW}" time="{s}"/>' for m, s in SLOW_METHODS.items())
            Path(xml, "TEST-slow.xml").write_text(f'<testsuite>{cases}<testcase name="p[3][jvm]" classname="{SLOW}" time="1"/></testsuite>')
            out = Path(tmp, "w.tsv")
            self.assertEqual(test_shard.main(["x", "weights", str(out), str(xml)]), 0)
            self.assertEqual(test_shard.read_weights(out)[SLOW], 27.0)
            self.assertFalse(test_shard.methods_path(out).exists())
            shards = test_shard.partition([SLOW], {SLOW: 27.0}, 2, methods=test_shard.read_methods(out))
            self.assertEqual(sorted(u for s in shards for u in s), [SLOW])

    def test_the_committed_methods_file_names_only_classes_over_20_seconds_with_two_methods_or_more(self):
        weights = test_shard.read_weights(REAL_WEIGHTS)
        methods = test_shard.read_methods(REAL_WEIGHTS)
        self.assertGreater(len(methods), 10)
        for name, rows in methods.items():
            self.assertGreater(weights.get(name, 0.0), test_shard.SPLIT_SECONDS, name)
            self.assertGreater(len(rows), 1, name)

    def test_a_class_of_one_slow_method_has_nothing_to_split(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp, "w.tsv")
            test_shard.write_weights(out, {"a.One": 30.0, "a.Two": 30.0}, {"a.One#x": 30.0, "a.Two#x": 20.0, "a.Two#y": 10.0})
            self.assertEqual(test_shard.read_methods(out), {"a.Two": {"x": 20.0, "y": 10.0}})

    def test_methods_are_scaled_to_the_class_weight_in_the_weights_file(self):
        weights = {SLOW: 52.0, "app.A": 9.0}
        shards = test_shard.partition([SLOW, "app.A"], weights, 2, methods={SLOW: SLOW_METHODS})
        self.assertEqual(test_shard.method_costs(SLOW, weights, {SLOW: SLOW_METHODS})["a"], 20.0)
        self.assertEqual(sorted(u for s in shards for u in s if u.startswith(SLOW)), [f"{SLOW}#{m}" for m in SLOW_METHODS])


def lower_bound(costs, speeds):
    return max(max(costs) / max(speeds), sum(costs) / sum(speeds))


class PlaceTest(unittest.TestCase):
    def flat(self, n, seconds=3.0):
        return {f"k.K{i}": seconds + (i % 5) for i in range(n)}

    def test_every_filter_lands_on_exactly_one_slot_and_the_placement_is_stable(self):
        weights = self.flat(40)
        filters = list(weights) + ["u.Unknown", "*K3Test", "k.K1.someMethod"]
        for slots in (1, 2, 4):
            shards, _ = test_shard.place(filters, weights, [1.0] * slots)
            units = [u for s in shards for u in s]
            self.assertEqual(len(units), len(set(units)))
            self.assertEqual(set(units), set(filters))
            self.assertEqual(test_shard.place(filters[::-1], weights, [1.0] * slots), (shards, test_shard.place(filters, weights, [1.0] * slots)[1]))

    def test_the_makespan_is_within_10_percent_of_the_lower_bound_on_balanced_and_skewed_fixtures(self):
        skewed = {f"k.K{i}": 60.0 / (i + 1) for i in range(60)}
        for weights in (self.flat(50), self.flat(200, 1.0), skewed):
            costs = [w + test_shard.CLASS_OVERHEAD for w in weights.values()]
            for slots in ([1.0] * 3, [1.0] * 4, [6.0, 5.0, 5.0], [2.0, 1.0]):
                _, finish = test_shard.place(list(weights), weights, slots)
                self.assertLessEqual(max(finish), 1.1 * lower_bound(costs, slots), f"slots={slots}")

    def test_one_huge_class_gets_a_slot_of_its_own_and_the_rest_share_the_others(self):
        weights = {"k.Huge": 300.0, **{f"k.K{i}": 10.0 for i in range(30)}}
        shards, finish = test_shard.place(list(weights), weights, [1.0] * 4)
        huge = next(s for s in shards if "k.Huge" in s)
        self.assertEqual(huge, {"k.Huge"})
        self.assertAlmostEqual(max(finish), 301.0)
        rest = sorted(f for s, f in zip(shards, finish) if "k.Huge" not in s)
        self.assertLessEqual(rest[-1] - rest[0], 11.0)

    def test_a_huge_class_with_methods_spreads_over_the_slots(self):
        weights = {"k.Huge": 300.0, "k.A": 20.0}
        methods = {"k.Huge": {f"m{i}": 1.0 for i in range(30)}}
        shards, finish = test_shard.place(list(weights), weights, [1.0] * 4, methods)
        self.assertLessEqual(max(finish), 1.1 * (320.0 + 1.0) / 4)
        self.assertEqual(sum(u.startswith("k.Huge#") for s in shards for u in s), 30)

    def test_a_class_stays_whole_when_the_call_already_packs_evenly_and_splits_when_it_does_not(self):
        methods = {"k.Slow": {f"m{i}": 1.0 for i in range(20)}}
        even = {"k.Slow": 20.0, **{f"k.K{i}": 20.0 for i in range(7)}}
        shards, _ = test_shard.place(list(even), even, [1.0] * 4, methods)
        self.assertIn("k.Slow", set().union(*shards))
        lone = {"k.Slow": 20.0, "k.A": 2.0}
        shards, finish = test_shard.place(list(lone), lone, [1.0] * 4, methods)
        self.assertTrue(all(u.startswith("k.Slow#") or u == "k.A" for u in set().union(*shards)))
        self.assertLess(max(finish), 8.0)

    def test_an_unknown_class_weighs_the_median_class(self):
        weights = {"k.A": 2.0, "k.B": 10.0, "k.C": 100.0}
        costs = test_shard.filter_costs(["k.A", "u.New", "*.NoMatch", "k.Z.method"], weights)
        self.assertEqual(costs["u.New"], 10.0 + test_shard.CLASS_OVERHEAD)
        self.assertEqual(costs["*.NoMatch"], costs["u.New"])
        self.assertEqual(costs["k.Z.method"], costs["u.New"])

    def test_a_pattern_weighs_the_classes_it_matches_and_a_method_filter_its_method(self):
        weights = {"k.AChaosTest": 20.0, "k.BChaosTest": 30.0, "k.Other": 5.0}
        methods = {"k.AChaosTest": {"x": 5.0, "y": 15.0}}
        costs = test_shard.filter_costs(["*ChaosTest", "k.AChaosTest.y"], weights, methods)
        self.assertEqual(costs["*ChaosTest"], 52.0)
        self.assertEqual(costs["k.AChaosTest.y"], 15.0 + test_shard.CLASS_OVERHEAD)

    def test_a_faster_slot_takes_proportionally_more(self):
        weights = self.flat(120, 5.0)
        shards, finish = test_shard.place(list(weights), weights, [2.0, 1.0])
        self.assertAlmostEqual(len(shards[0]) / len(shards[1]), 2.0, delta=0.2)
        self.assertLess(abs(finish[0] - finish[1]) / max(finish), 0.05)

    def test_the_lines_of_the_slots_run_every_method_once_even_one_the_file_does_not_know(self):
        weights = {SLOW: 26.0, "app.A": 9.0, "app.B": 5.0}
        methods = {SLOW: SLOW_METHODS}
        for slots in (2, 3):
            shards, _ = test_shard.place(list(weights), weights, [1.0] * slots, methods)
            lines = [test_shard.patterns(shards, i, methods) for i in range(slots)]
            for method in [*SLOW_METHODS, "brandNewMethod"]:
                self.assertEqual(sum(runs(p, SLOW, method) for p in lines), 1, f"slots={slots} {method} {lines}")
            for name in ("app.A", "app.B"):
                self.assertEqual(sum(runs(p, name, "any") for p in lines), 1)

    def test_bad_slots_are_refused(self):
        for text in ("0", "", "1,0", "x", "1,-2"):
            with self.assertRaises(ValueError, msg=text):
                test_shard.parse_speeds(text)
        self.assertEqual(test_shard.parse_speeds("3"), [1.0] * 3)
        self.assertEqual(test_shard.parse_speeds("6,5"), [6.0, 5.0])

    def test_the_place_command_prints_every_filter_once_under_its_slot(self):
        with tempfile.TemporaryDirectory() as tmp:
            weights = Path(tmp, "w.tsv")
            weights.write_text("a.A\t9.0\na.B\t5.0\na.C\t4.0\n")
            out = subprocess.run([sys.executable, "-I", SCRIPT, "place", weights, "2"], input="a.A\na.B\na.C\na.D\n",
                                 capture_output=True, text=True, check=True).stdout.splitlines()
            self.assertEqual(sorted(line.split("\t")[1] for line in out), ["a.A", "a.B", "a.C", "a.D"])
            self.assertEqual({line.split("\t")[0] for line in out}, {"1", "2"})


class SpreadTest(unittest.TestCase):
    WEIGHTS = {"c.MediaScenarioTest": 110.0, "c.FeedScenarioTest": 100.0, "c.FeedKeyScenarioTest": 45.0,
               "c.SharedFeedScenarioTest": 12.0, "c.OfflineModelScenarioTest": 70.0, "c.TinyTest": 1.0}

    def spread(self, filters, slots=3, **kwargs):
        return test_shard.spread(filters, self.WEIGHTS, [1.0] * slots, **kwargs)

    def runs(self, lines, cls, method="m"):
        """Slots whose lines run the method of the class; a pattern that matches everything but an exclude counts."""
        out = []
        for i, slot in enumerate(lines):
            includes = [p for p in slot if not p.startswith("!")]
            excludes = [p[1:] for p in slot if p.startswith("!")]
            names = [cls, f"{cls}.{method}", f"{cls}$Inner", f"{cls}$Inner.{method}"]

            def matches(name, pattern):
                return fnmatchcase(name, pattern) or name.startswith(pattern + ".")

            for name in names:
                if any(matches(name, p) for p in includes) and not any(matches(name, p) for p in excludes):
                    out.append(i)
                    break
        return out

    def test_a_call_under_the_floor_or_with_one_slot_stays_whole(self):
        self.assertIsNone(self.spread(["c.TinyTest"], min_seconds=60.0))
        self.assertIsNone(self.spread(["*Feed*", "*Media*"], slots=1))

    def test_a_split_that_saves_less_than_the_gain_stays_whole(self):
        self.assertIsNone(self.spread(["c.MediaScenarioTest", "c.TinyTest"], min_gain=30.0))

    def test_patterns_spread_over_the_classes_they_match_and_the_makespan_drops_below_the_serial_sum(self):
        lines, total, makespan = self.spread(["*Media*", "*Feed*", "*OfflineModel*"], min_seconds=60.0, min_gain=30.0)
        self.assertGreater(total, 300.0)
        self.assertLess(makespan, 0.5 * total)
        self.assertGreaterEqual(sum(bool(s) for s in lines), 2)

    def test_every_class_a_pattern_matches_runs_in_exactly_one_slot_nested_classes_and_unknown_methods_included(self):
        filters = ["*Media*", "*Feed*", "*OfflineModel*"]
        lines, _, _ = self.spread(filters)
        for cls in self.WEIGHTS:
            wanted = any(fnmatchcase(cls, f) for f in filters)
            self.assertEqual(len(self.runs(lines, cls)), 1 if wanted else 0, cls)
        self.assertEqual(len(self.runs(lines, "c.OtherClass", "feedAnythingTest")), 0)
        self.assertEqual(len(self.runs(lines, "c.OtherClass", "m")), 0)

    def test_a_method_matched_by_pattern_in_a_class_the_weights_do_not_know_runs_once(self):
        lines, _, _ = self.spread(["*Media*", "*Feed*"])
        keeper = [i for i, slot in enumerate(lines) if "*Media*" in slot]
        self.assertEqual(len(keeper), 1)
        self.assertEqual(self.runs(lines, "c.Unknown", "MediaMethod"), keeper)

    def test_an_exact_filter_and_a_method_filter_go_whole_to_one_slot(self):
        filters = ["c.MediaScenarioTest", "c.FeedScenarioTest.someMethod", "c.OfflineModelScenarioTest"]
        lines, _, _ = self.spread(filters)
        flat = [p for slot in lines for p in slot]
        self.assertEqual(sorted(flat), sorted(filters))

    def test_the_same_input_gives_the_same_lines(self):
        filters = ["*Feed*", "*Media*", "c.OfflineModelScenarioTest"]
        self.assertEqual(self.spread(filters), self.spread(filters[::-1]))

    def test_a_slot_is_added_only_when_it_saves_the_setup_time(self):
        lines, _, _ = self.spread(["c.MediaScenarioTest", "c.TinyTest"], slots=3)
        self.assertEqual(sum(bool(s) for s in lines), 2)

    def test_the_command_reads_class_seconds_from_costs_and_prints_slots(self):
        with tempfile.TemporaryDirectory() as tmp:
            costs = Path(tmp, "costs.tsv")
            costs.write_text(COSTS_HEADER + "".join(costs_row(1, ":core:test", name, seconds, "pass") for name, seconds in self.WEIGHTS.items())
                             + costs_row(1, ":core:test", "c.TinyTest", 500, "fail") + costs_row(900, ":core:test", "c.OldTest", 500, "pass"))
            command = [sys.executable, "-I", SCRIPT, "spread", "3", "--costs", costs, "--task", ":core:test", "--min-seconds", "60", "--min-gain", "30",
                       "--now", str(NOW)]
            out = subprocess.run(command, input="*Media*\n*Feed*\n", capture_output=True, text=True, check=True)
            self.assertEqual({line.split("\t")[0] for line in out.stdout.splitlines()}, {"1", "2", "3"})
            self.assertIn("spread slots=3", out.stderr)
            none = subprocess.run(command, input="c.TinyTest\n", capture_output=True, text=True, check=True)
            self.assertEqual((none.stdout, "spread_skipped" in none.stderr), ("", True))

    def test_nested_classes_add_up_to_their_outer_class_in_the_weights_read_from_costs(self):
        with tempfile.TemporaryDirectory() as tmp:
            costs = Path(tmp, "costs.tsv")
            costs.write_text(COSTS_HEADER + costs_row(1, ":core:test", "c.A", 10, "pass") + costs_row(1, ":core:test", "c.A$Inner", 5, "pass")
                             + costs_row(2, ":core:test", "c.A", 12, "pass"))
            self.assertEqual(test_shard.cost_weights(costs, ":core:test", NOW), {"c.A": 13.5})
            self.assertEqual(test_shard.cost_weights(Path(tmp, "none.tsv"), ":core:test", NOW), {})


NOW = 1_797_000_000
COSTS_HEADER = "time\tstamp\tkind\ttask\tname\tseconds\toutcome\n"


def costs_time(age_hours):
    return time.strftime("%Y-%m-%dT%H:%M:%S+00:00", time.gmtime(NOW - age_hours * 3600))


def costs_row(age_hours, task, name, seconds, outcome):
    return f"{costs_time(age_hours)}\tS-{age_hours}\tclass\t{task}\t{name}\t{seconds}\t{outcome}\n"


class FailedFirstTest(unittest.TestCase):
    CLASSES = ["a.Slow", "a.Quick", "a.FailedBig", "a.FailedSmall", "a.Other"]
    WEIGHTS = {"a.Slow": 90.0, "a.Quick": 1.0, "a.FailedBig": 40.0, "a.FailedSmall": 3.0, "a.Other": 5.0}

    def test_a_class_that_failed_in_the_last_runs_is_scheduled_before_the_classes_that_always_passed(self):
        failures = {"FailedBig": 40.0, "FailedSmall": 3.0}
        order = test_shard.failed_first(self.CLASSES, self.WEIGHTS, failures)
        self.assertEqual(order, ["a.FailedSmall", "a.FailedBig"])

    def test_the_cheapest_failed_class_comes_first_and_one_the_weights_do_not_know_is_priced_by_its_failed_run(self):
        failures = {"Fresh": 7.0, "FailedBig": 40.0}
        order = test_shard.failed_first([*self.CLASSES, "a.Fresh"], self.WEIGHTS, failures)
        self.assertEqual(order, ["a.Fresh", "a.FailedBig"])

    def test_failed_classes_that_would_take_over_the_first_two_minutes_stay_in_their_place(self):
        weights = {"a.A": 60.0, "a.B": 50.0, "a.C": 40.0}
        order = test_shard.failed_first(["a.A", "a.B", "a.C"], weights, {"A": 1.0, "B": 1.0, "C": 1.0})
        self.assertEqual(order, ["a.C", "a.B"])

    def test_a_failure_of_another_class_with_the_same_simple_name_prefix_does_not_move_a_class(self):
        self.assertEqual(test_shard.failed_first(["a.FooTest", "a.FooTestHelperTest"], {}, {"FooTestHelper": 1.0}), [])

    def test_recent_failures_read_the_failed_class_rows_of_the_task_inside_the_window(self):
        with tempfile.TemporaryDirectory() as tmp:
            costs = Path(tmp, "costs.tsv")
            costs.write_text(COSTS_HEADER
                             + costs_row(1, ":screens:jvmTest", "InWindowTest[jvm]", 12.5, "fail")
                             + costs_row(30, ":screens:jvmTest", "TooOldTest[jvm]", 5, "fail")
                             + costs_row(1, ":screens:jvmTest", "PassedTest[jvm]", 5, "pass")
                             + costs_row(1, ":core:test", "app.fresence.client.OtherTaskTest", 5, "fail"))
            self.assertEqual(test_shard.recent_failures(":screens:jvmTest", costs, None, NOW), {"InWindowTest": 12.5})

    def test_a_part_of_the_ui_task_reads_the_failures_and_costs_of_the_whole_task_and_the_rows_of_a_part_count_for_it(self):
        with tempfile.TemporaryDirectory() as tmp:
            costs = Path(tmp, "costs.tsv")
            costs.write_text(COSTS_HEADER + costs_row(1, ":screens:jvmTest", "WholeTest[jvm]", 4, "fail")
                             + costs_row(1, ":screens:jvmTestRoom", "PartTest[jvm]", 6, "fail")
                             + costs_row(2, ":screens:jvmTestRoom", "PartTest[jvm]", 8, "pass"))
            for task in (":screens:jvmTest", ":screens:jvmTestCard", ":screens:jvmTestParts"):
                self.assertEqual(test_shard.recent_failures(task, costs, None, NOW), {"WholeTest": 4.0, "PartTest": 6.0}, task)
            self.assertEqual(test_shard.cost_weights(costs, ":screens:jvmTestEditor", NOW), {"PartTest": 8.0})
            self.assertEqual(test_shard.recent_failures(":core:test", costs, None, NOW), {})

    def test_the_weights_command_drops_the_rows_of_a_class_that_moved_and_keeps_the_ones_it_cannot_judge(self):
        with tempfile.TemporaryDirectory() as tmp:
            sources = Path(tmp, "client/ui/screens/src/jvmTest/kotlin")
            sources.mkdir(parents=True)
            sources.joinpath("A.kt").write_text("package new.place\n\nclass MovedTest\ninternal class OtherTest\n")
            xml = Path(tmp, "xml")
            xml.mkdir()
            cases = "".join(f'<testcase name="t" classname="{c}" time="2"/>'
                            for c in ("old.place.MovedTest", "new.place.MovedTest", "new.place.OtherTest", "gen.Part1Test"))
            xml.joinpath("TEST-x.xml").write_text(f"<testsuite>{cases}</testsuite>")
            out = Path(tmp, "client/ui/screens/test-weights.tsv")
            self.assertEqual(test_shard.main(["x", "weights", str(out), str(xml)]), 0)
            self.assertEqual(sorted(test_shard.read_weights(out)), ["gen.Part1Test", "new.place.MovedTest", "new.place.OtherTest"])

    def test_recent_failures_read_the_failure_class_cache_of_the_stamp_logs_inside_the_window(self):
        with tempfile.TemporaryDirectory() as tmp:
            stamps = Path(tmp)
            young = time.strftime("%Y%m%dT%H%M%SZ", time.gmtime(NOW - 3600))
            old = time.strftime("%Y%m%dT%H%M%SZ", time.gmtime(NOW - 48 * 3600))
            (stamps / "failure-classes.cache").write_text(json.dumps({
                f"{young}-1.log": {"size": 1, "failed": ["CutShortTest"]},
                f"{old}-2.log": {"size": 1, "failed": ["StaleTest"]},
            }))
            self.assertEqual(test_shard.recent_failures(":screens:jvmTest", None, stamps, NOW), {"CutShortTest": 0.0})

    def test_the_order_command_prints_the_failed_classes_cheapest_first(self):
        with tempfile.TemporaryDirectory() as tmp:
            weights = Path(tmp, "w.tsv")
            weights.write_text("a.Slow\t90.0\na.FailedBig\t40.0\na.FailedSmall\t3.0\n")
            check = Path(tmp, "check")
            check.mkdir()
            (check / "costs.tsv").write_text(COSTS_HEADER
                                             + costs_row(1, ":screens:jvmTest", "FailedBig[jvm]", 40, "fail")
                                             + costs_row(2, ":screens:jvmTest", "FailedSmall[jvm]", 3, "fail"))
            out = subprocess.run([sys.executable, "-I", SCRIPT, "order", weights, ":screens:jvmTest", "--check-dir", check, "--now", str(NOW)],
                                 input="a.Slow\na.FailedBig\na.FailedSmall\n", capture_output=True, text=True, check=True).stdout
            self.assertEqual(out.split(), ["a.FailedSmall", "a.FailedBig"])

    def test_the_order_command_prints_nothing_without_a_check_dir(self):
        with tempfile.TemporaryDirectory() as tmp:
            weights = Path(tmp, "w.tsv")
            weights.write_text("a.A\t9.0\n")
            out = subprocess.run([sys.executable, "-I", SCRIPT, "order", weights, ":screens:jvmTest", "--check-dir", Path(tmp, "none")],
                                 input="a.A\n", capture_output=True, text=True, check=True).stdout
            self.assertEqual(out, "")


REPO = Path(__file__).resolve().parents[2]
UI_BUILD = REPO / "client/ui/screens/build.gradle.kts"
TEST_CLASS = re.compile(r"^(?:(?:internal|private|open|abstract|public)\s+)*class (\w+)", re.M)


def ui_part_patterns():
    text = UI_BUILD.read_text()
    guards = re.findall(r'"([^"]+)"', re.search(r"val sourceScanningGuards = listOf\((.*?)\n\)", text, re.S).group(1))
    block = re.search(r"val jvmTestPartPatterns = linkedMapOf\((.*?)\n\)", text, re.S).group(1)
    parts = {}
    for name, body in re.findall(r'"(\w+)" to (.*?)(?=\n    "\w+" to |\Z)', block, re.S):
        parts[name] = guards + [g + "$*" for g in guards] if "sourceScanningGuards" in body else re.findall(r'"([^"]+)"', body)
    return guards, parts


def ui_test_classes():
    dirs = [UI_BUILD.parent / "src/jvmTest/kotlin", UI_BUILD.parent / "src/commonTest/kotlin"]
    dirs += [(UI_BUILD.parent / d).resolve() for d in re.findall(r'kotlin\.srcDir\("([^"]+)"\)', UI_BUILD.read_text())]
    classes = set()
    for directory in dirs:
        for file in directory.rglob("*.kt"):
            text = file.read_text()
            if "@Test" in text:
                package = re.search(r"^package ([\w.]+)", text, re.M).group(1)
                classes |= {f"{package}.{name}" for name in TEST_CLASS.findall(text)}
    return classes


def parts_of(name, parts):
    own = [part for part, patterns in parts.items()
           if any(fnmatchcase(name, p) or fnmatchcase(name + "$Nested", p) for p in patterns)]
    return own or ["Rest"]


class UiTestPartsTest(unittest.TestCase):
    def test_every_ui_test_class_belongs_to_exactly_one_part(self):
        _, parts = ui_part_patterns()
        self.assertEqual(list(parts), ["Card", "Editor", "Room", "Guards"])
        crossing = {name: parts_of(name, parts) for name in ui_test_classes() if len(parts_of(name, parts)) != 1}
        self.assertEqual(crossing, {})

    def test_no_part_is_empty(self):
        _, parts = ui_part_patterns()
        placed = {part: 0 for part in [*parts, "Rest"]}
        for name in ui_test_classes():
            placed[parts_of(name, parts)[0]] += 1
        self.assertEqual([part for part, count in placed.items() if count == 0], [])

    def test_every_source_scanning_guard_names_a_class_that_exists(self):
        guards, _ = ui_part_patterns()
        self.assertEqual(sorted(set(guards) - ui_test_classes()), [])

    def test_a_class_two_parts_include_belongs_to_both(self):
        parts = {"A": ["x.a.*"], "B": ["x.a.Guard", "x.a.Guard$*"]}
        self.assertEqual(parts_of("x.a.Guard", parts), ["A", "B"])
        self.assertEqual(parts_of("x.b.Other", parts), ["Rest"])

    def test_the_weights_name_only_classes_that_exist(self):
        weights = test_shard.read_weights(REAL_WEIGHTS)
        self.assertEqual(sorted(set(weights) - ui_test_classes()), [])


class CliTest(unittest.TestCase):
    def test_assign_prints_the_classes_of_the_shard_and_the_shards_cover_the_input(self):
        with tempfile.TemporaryDirectory() as tmp:
            weights = Path(tmp, "w.tsv")
            weights.write_text("a.A\t9.0\na.B\t5.0\na.C\t4.0\n")
            classes = "a.A\na.B\na.C\na.D\n"
            picked = []
            for i in (1, 2):
                out = subprocess.run([sys.executable, "-I", SCRIPT, "assign", weights, f"{i}/2"], input=classes,
                                     capture_output=True, text=True, check=True).stdout.split()
                picked += out
            self.assertEqual(sorted(picked), ["a.A", "a.B", "a.C", "a.D"])

    def test_a_module_without_a_weights_file_is_sharded_by_the_class_names(self):
        classes = [f"a.K{i}" for i in range(20)]
        shards = [subprocess.run([sys.executable, "-I", SCRIPT, "assign", "/nonexistent/test-weights.tsv", f"{i}/4"], input="\n".join(classes),
                                 capture_output=True, text=True, check=True).stdout.split() for i in range(1, 5)]
        self.assertEqual(sorted(sum(shards, [])), sorted(classes))
        self.assertTrue(all(shards))

    def test_a_bad_shard_exits_with_an_error(self):
        result = subprocess.run([sys.executable, "-I", SCRIPT, "assign", "/nonexistent", "5/3"], input="", capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)


if __name__ == "__main__":
    unittest.main()
