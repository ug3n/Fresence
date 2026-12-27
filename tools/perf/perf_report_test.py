# /// script
# requires-python = ">=3.11"
# dependencies = ["perfetto"]
# ///
import argparse
import contextlib
import importlib.util
import io
import tempfile
import unittest
from collections import namedtuple
from pathlib import Path

from perfetto.protos.perfetto.trace import perfetto_trace_pb2 as protos

spec = importlib.util.spec_from_file_location("perf_report", Path(__file__).with_name("perf-report.py"))
perf_report = importlib.util.module_from_spec(spec)
spec.loader.exec_module(perf_report)

Frame = namedtuple("Frame", "ts")
SECOND = 1_000_000_000
MS = 1_000_000
BASE = SECOND
DEV, RELEASE = "app.fresence.dev", "app.fresence"
FRAME_TIMELINE_FIELD = 76


def varint(value):
    out = bytearray()
    while True:
        low, value = value & 0x7F, value >> 7
        out.append(low | (0x80 if value else 0))
        if not value:
            return bytes(out)


def number(field, value):
    return varint(field << 3) + varint(value)


def blob(field, payload):
    return varint(field << 3 | 2) + varint(len(payload)) + payload


def write_trace(path):
    trace = protos.Trace()

    def packet(timestamp=None):
        item = trace.packet.add()
        item.trusted_packet_sequence_id = 1
        if timestamp is not None:
            item.timestamp = timestamp
        return item

    for pid, name in ((100, RELEASE), (200, DEV)):
        descriptor = packet().track_descriptor
        descriptor.uuid, descriptor.process.pid, descriptor.process.process_name = pid, pid, name
        for tid, thread in ((pid, "main"), (pid + 1, "RenderThread")):
            descriptor = packet().track_descriptor
            descriptor.uuid, descriptor.thread.pid, descriptor.thread.tid, descriptor.thread.thread_name = tid * 10, pid, tid, thread
    marks = packet().track_descriptor
    marks.uuid, marks.parent_uuid, marks.name = 5000, 200, "marks"

    def section(track, name, at_ms, length_ms):
        for kind, at in ((protos.TrackEvent.TYPE_SLICE_BEGIN, at_ms), (protos.TrackEvent.TYPE_SLICE_END, at_ms + length_ms)):
            event = packet(BASE + at * MS).track_event
            event.type, event.track_uuid = kind, track
            if kind == protos.TrackEvent.TYPE_SLICE_BEGIN:
                event.name = name

    section(5000, "motion:route_push", 0, 200)
    section(2000, "Choreographer#doFrame 1001", 10, 32)
    section(2000, "Recomposer:recompose", 12, 12)
    section(2010, "DrawFrames 1001", 20, 9)
    section(2000, "Choreographer#doFrame 1002", 50, 5)
    for pid, token, cookie, start, end in ((200, 1001, 1, 10, 62), (200, 1002, 2, 50, 66), (100, 2001, 3, 10, 90), (100, 2002, 4, 100, 190)):
        surface = number(1, cookie) + number(2, token) + number(3, token) + number(4, pid) + blob(5, b"TX - app") + number(6, 1) + number(7, 1) + number(9, 1) + number(10, 1)
        for at, event in ((start, blob(4, surface)), (end, blob(5, number(1, cookie)))):
            packet(BASE + at * MS).MergeFromString(blob(FRAME_TIMELINE_FIELD, event))
    path.write_bytes(trace.SerializeToString())


def frames_at(*seconds: float) -> list:
    return [Frame(int(SECOND * s)) for s in seconds]


class WindowTest(unittest.TestCase):
    def tearDown(self):
        perf_report.CUT[:] = [None, None]

    def test_offsets_count_from_the_first_frame(self):
        frames = frames_at(100.0, 100.5, 101.0, 102.0, 103.0)
        origin, kept = perf_report.cut_frames(frames, 900, 2500)
        self.assertEqual(origin, frames[0].ts)
        self.assertEqual([f.ts for f in kept], [f.ts for f in frames[2:4]])

    def test_an_open_side_keeps_everything_on_that_side(self):
        frames = frames_at(10.0, 11.0, 12.0)
        self.assertEqual(len(perf_report.cut_frames(frames, 1000, None)[1]), 2)
        self.assertEqual(len(perf_report.cut_frames(frames, None, 1000)[1]), 1)
        self.assertEqual(len(perf_report.cut_frames(frames, None, None)[1]), 3)

    def test_no_window_is_not_windowed(self):
        perf_report.cut_frames(frames_at(1.0, 2.0), None, None)
        self.assertFalse(perf_report.windowed())
        self.assertEqual(perf_report.cut_sql("s.ts"), "")

    def test_the_sql_cut_covers_the_same_range(self):
        perf_report.cut_frames(frames_at(10.0, 11.0), 500, 1500)
        self.assertEqual(perf_report.cut_sql("s.ts"), f" and s.ts >= {int(10.5 * SECOND)} and s.ts < {int(11.5 * SECOND)}")

    def test_an_end_before_the_start_keeps_no_frames(self):
        self.assertEqual(perf_report.cut_frames(frames_at(10.0, 11.0), 1500, 500)[1], [])


class PerSecondTest(unittest.TestCase):
    def test_frames_count_in_whole_seconds_after_the_start_mark(self):
        stamps = [int(SECOND * s) for s in (9.9, 10.0, 10.2, 10.99, 11.5, 13.1)]
        self.assertEqual(perf_report.per_second(stamps, 10 * SECOND, int(14.5 * SECOND)), [3, 1, 0, 1, 0])

    def test_idle_starts_after_the_last_second_with_a_frame(self):
        self.assertEqual(perf_report.idle_from([12, 3, 0, 1, 0, 0]), "4 s")
        self.assertEqual(perf_report.idle_from([0, 0]), "0 s")

    def test_frames_in_the_last_second_are_not_idle(self):
        self.assertEqual(perf_report.idle_from([12, 0, 1]), "none")


class SlowFramesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.directory = tempfile.TemporaryDirectory()
        cls.trace = Path(cls.directory.name) / "two-installs.perfetto-trace"
        write_trace(cls.trace)

    @classmethod
    def tearDownClass(cls):
        cls.directory.cleanup()

    def setUp(self):
        perf_report.args = argparse.Namespace(start_ms=None, end_ms=None)

    def tearDown(self):
        perf_report.CUT[:] = [None, None]
        perf_report.APP = DEV

    def report(self, app, min_ms):
        perf_report.APP = app
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            perf_report.slow_frames_report(str(self.trace), min_ms)
        return out.getvalue()

    def test_a_slow_frame_has_its_mark_doframe_drawframe_and_largest_slice(self):
        row = next(line for line in self.report(DEV, 30).splitlines() if "route_push" in line)
        self.assertEqual(row.split()[:3], ["0.00", "route_push", "+10"])
        self.assertIn("52.0", row)
        self.assertIn("32.0", row)
        self.assertIn("Recomposer:recompose 12.0", row)
        self.assertIn("9.0", row)

    def test_frames_under_the_limit_are_left_out(self):
        text = self.report(DEV, 30)
        self.assertNotIn("16.0", text)
        self.assertIn("16.0", self.report(DEV, 10))

    def test_the_dev_report_reads_only_the_dev_package(self):
        text = self.report(DEV, 30)
        self.assertIn(f"frames of {DEV}", text)
        self.assertNotIn("80.0", text)
        self.assertNotIn("90.0", text)

    def test_the_other_install_is_reported_when_it_is_the_app_id(self):
        text = self.report(RELEASE, 30)
        self.assertIn("80.0", text)
        self.assertIn("90.0", text)
        self.assertNotIn("52.0", text)

    def test_nothing_slow_says_so(self):
        self.assertIn("none of 500 ms or more", self.report(DEV, 500))

    def test_sql_fills_in_the_main_thread_of_the_app_id_only(self):
        def names(app):
            perf_report.APP = app
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                perf_report.sql_report(str(self.trace), "select p.name from thread t join process p using (upid) where t.utid = {main}")
            return out.getvalue()
        self.assertIn(DEV, names(DEV))
        self.assertNotIn(f"{DEV}\n", names(RELEASE).replace(str(self.trace), ""))

    def test_a_frame_outside_every_mark_has_no_mark(self):
        marks = [namedtuple("Mark", "name ts dur")("motion:route_push", BASE, 200 * MS)]
        self.assertEqual(perf_report.mark_of(marks, BASE + 150 * MS), "route_push +150")
        self.assertEqual(perf_report.mark_of(marks, BASE + 400 * MS), "-")


def runs(step, metric, *values):
    return {step: [{"trace": f"new-{step}-r{i}", "p99": "20.0", metric: str(value)} for i, value in enumerate(values, 1)]}


class VerdictTest(unittest.TestCase):
    def test_a_step_slower_in_every_run_is_worse(self):
        worse, _ = perf_report.verdict(runs("scroll", "p90", 24.1, 25.0, 23.8), runs("scroll", "p90", 18.0, 19.2, 18.4))
        self.assertEqual(worse, [("scroll", "p90", 18.4, 24.1, "new-scroll-r1")])

    def test_one_fast_run_among_the_new_ones_is_noise(self):
        self.assertEqual(perf_report.verdict(runs("scroll", "p90", 24.1, 25.0, 18.9), runs("scroll", "p90", 18.0, 19.2, 18.4)), ([], []))

    def test_a_growth_under_a_tenth_is_noise(self):
        self.assertEqual(perf_report.verdict(runs("scroll", "p90", 19.4, 19.5, 19.6), runs("scroll", "p90", 18.0, 18.2, 18.4)), ([], []))

    def test_a_hitch_in_every_run_where_there_was_none_is_worse(self):
        worse, _ = perf_report.verdict(runs("drag", "hitches", 1, 2, 1), runs("drag", "hitches", 0, 0, 0))
        self.assertEqual([row[:4] for row in worse], [("drag", "hitches", 0.0, 1.0)])

    def test_two_runs_are_too_few_to_judge(self):
        self.assertEqual(perf_report.verdict(runs("idle", "p90", 40, 41), runs("idle", "p90", 10, 11, 12)), ([], ["idle"]))

    def test_a_run_without_the_metric_is_not_judged_by_it(self):
        self.assertEqual(perf_report.verdict(runs("idle", "UI", "-", 9.0, 9.1), runs("idle", "UI", 1.0, 1.1, 1.2)), ([], []))


if __name__ == "__main__":
    unittest.main()
