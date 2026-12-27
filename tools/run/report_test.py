import importlib.util
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("report", Path(__file__).with_name("report.py"))
report = importlib.util.module_from_spec(spec)
spec.loader.exec_module(report)

REPORT_ID = "20261114-101502-k7qx"
VIDEO_START_NS = 81_000_000_000_000
SCREEN_PX, VIDEO_PX = [1440, 3120], [720, 1560]


def at(seconds):
    return VIDEO_START_NS + int(seconds * 1e9)


def sample_report(video):
    return {"id": REPORT_ID, "created_at": "2026-11-14T10:15:02+03:00", "kind": "bug", "text": "clip button jumps",
            "build_id": "20261114-0930-AAAAAAA", "app_version": "0.1.0-dev",
            "device": {"model": "Pixel 6 Pro", "sdk": 35, "refresh_hz": 120, "nav_mode": "gesture", "screen_px": SCREEN_PX},
            "route": "room", "data": "demo", "dev_server": "up", "clock": {"wall_ms": 1763104502000, "mono_ns": at(20)}, "video": video}


EVENTS = [{"t_ns": at(-0.5), "type": "touch", "phase": "down", "pointer": 0, "x": 1.0, "y": 1.0},
          {"t_ns": at(1.0), "type": "route", "route": "room"},
          {"t_ns": at(4.0), "type": "touch", "phase": "down", "pointer": 0, "x": 512.0, "y": 1880.0},
          {"t_ns": at(4.1), "type": "touch", "phase": "move", "pointer": 0, "x": 515.0, "y": 1700.0},
          {"t_ns": at(4.2), "type": "touch", "phase": "up", "pointer": 0, "x": 520.0, "y": 1500.0},
          {"t_ns": at(4.2), "type": "action", "action": "room_switch+scroll"},
          {"t_ns": at(4.3), "type": "frame", "dur_ms": 8.3, "marks": {"screen": "room"}},
          {"t_ns": at(4.4), "type": "frame", "dur_ms": 31.2, "marks": {"screen": "room", "action": "scroll"}},
          {"t_ns": at(5.0), "type": "route", "route": "detail"},
          {"t_ns": at(6.0), "type": "focus", "app": False},
          {"t_ns": at(6.2), "type": "reading", "wall_ms": 1, "card": "card1", "element": "media", "told": {"device1": "", "device2": ""}},
          {"t_ns": at(6.5), "type": "log", "line": "I Fresence: opened"}]


class ReportTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.original_root = report.ROOT
        report.ROOT = self.root
        self.addCleanup(setattr, report, "ROOT", self.original_root)
        self.folder = self.root / "unsynced/reports" / REPORT_ID

    def store(self, video, with_video_file=True, with_screenshot=True):
        self.folder.mkdir(parents=True)
        (self.folder / "report.json").write_text(json.dumps(sample_report(video)))
        (self.folder / "events.jsonl").write_text("\n".join(json.dumps(e) for e in EVENTS) + "\n")
        (self.folder / "log.txt").write_text("I Fresence: opened\nE Fresence: boom\n")
        if with_video_file:
            (self.folder / "replay.mp4").write_bytes(b"stub")
        if with_screenshot:
            (self.folder / "screenshot.jpg").write_bytes(b"stub")

    def store_with_video(self, **kwargs):
        self.store({"start_ns": VIDEO_START_NS, "stopped_ns": None, "refused": False, "size_px": VIDEO_PX}, **kwargs)

    def track(self):
        return [json.loads(line) for line in (self.folder / "track.jsonl").read_text().splitlines()]

    def test_receive_writes_a_spec_with_the_replay_its_track_and_the_screenshot(self):
        self.store_with_video()
        report.annotation_spec(REPORT_ID)
        spec = json.loads((self.folder / "pick-spec.json").read_text())
        self.assertEqual(spec["question"], f"clip button jumps (report {REPORT_ID}, route room)")
        self.assertEqual(spec["images"], [{"label": "Replay", "after": f"unsynced/reports/{REPORT_ID}/replay.mp4",
                                           "track": f"unsynced/reports/{REPORT_ID}/track.jsonl"},
                                          f"unsynced/reports/{REPORT_ID}/screenshot.jpg"])
        self.assertNotIn("options", spec)

    def test_touches_go_to_video_time_and_video_pixels(self):
        self.store_with_video()
        report.annotation_spec(REPORT_ID)
        touches = [item for item in self.track() if item["type"] == "touch"]
        self.assertEqual(touches, [{"t_ms": 4000.0, "type": "touch", "phase": "down", "x": 256, "y": 940},
                                   {"t_ms": 4100.0, "type": "touch", "phase": "move", "x": 258, "y": 850},
                                   {"t_ms": 4200.0, "type": "touch", "phase": "up", "x": 260, "y": 750}])

    def test_route_and_action_changes_are_marks_and_slow_frames_are_bands(self):
        self.store_with_video()
        report.annotation_spec(REPORT_ID)
        track = self.track()
        for item in ({"t_ms": 1000.0, "type": "mark", "label": "route room"}, {"t_ms": 5000.0, "type": "mark", "label": "route detail"},
                     {"t_ms": 4200.0, "type": "mark", "label": "room_switch+scroll"},
                     {"t_ms": 4400.0, "end_ms": 4431.2, "type": "band", "label": "31 ms frame"}):
            self.assertIn(item, track)
        self.assertEqual(len([i for i in track if i["type"] == "band"]), 1, "a fast frame is not a band")

    def test_what_happened_before_the_video_started_is_not_in_the_track(self):
        self.store_with_video()
        report.annotation_spec(REPORT_ID)
        self.assertTrue(all(item["t_ms"] >= 0 for item in self.track()))

    def test_a_report_without_video_gets_a_spec_with_the_screenshot_only(self):
        self.store(None, with_video_file=False)
        report.annotation_spec(REPORT_ID)
        spec = json.loads((self.folder / "pick-spec.json").read_text())
        self.assertEqual(spec["images"], [f"unsynced/reports/{REPORT_ID}/screenshot.jpg"])
        self.assertFalse((self.folder / "track.jsonl").exists())

    def test_receive_of_an_unknown_or_unsafe_id_exits_with_report_missing(self):
        for report_id in ("20260101-000000-zzzz", "../" + REPORT_ID):
            done = subprocess.run([sys.executable, str(Path(report.__file__)), "receive", report_id], capture_output=True, text=True)
            self.assertNotEqual(done.returncode, 0)
            self.assertIn("report_missing", done.stderr)

    def test_show_prints_the_route_timeline_in_video_time(self):
        self.store_with_video()
        text = report.describe(REPORT_ID)
        for expected in ("route and focus:", "1.00s route room", "5.00s route detail", "6.00s focus app=false"):
            self.assertIn(expected, text)

    def test_show_prints_who_told_which_reading_and_how_to_play_them(self):
        self.store_with_video()
        text = report.describe(REPORT_ID)
        for expected in ("6.20s card1 media told by device1, device2", f"FRESENCE_READINGS={self.folder / 'events.jsonl'}"):
            self.assertIn(expected, text)

    def test_show_prints_touches_as_gestures(self):
        self.store_with_video()
        self.assertIn("4.00s-4.20s p0 (512,1880) -> (520,1500) moves 1 up", report.describe(REPORT_ID))

    def test_show_prints_only_the_frames_over_16_ms_with_their_marks(self):
        self.store_with_video()
        text = report.describe(REPORT_ID)
        self.assertIn("over 16 ms: 1", text)
        self.assertIn("4.40s 31.2 ms screen=room action=scroll", text)
        self.assertNotIn("8.3 ms", text)

    def test_show_prints_the_report_header_state_and_log(self):
        self.store_with_video()
        text = report.describe(REPORT_ID)
        for expected in (f"report {REPORT_ID}  bug", "clip button jumps", "Pixel 6 Pro sdk 35 120 Hz gesture", "route room  data demo  dev server up  video ok",
                         "build 20261114-0930-AAAAAAA", "build folder missing", "E Fresence: boom"):
            self.assertIn(expected, text)

    def test_show_prints_the_answer_marks_and_note(self):
        self.store_with_video(with_video_file=False)
        (self.folder / "notes.json").write_text(json.dumps({"note": "overall", "marks": [
            {"n": 1, "x": 10, "y": 20, "w": 30, "h": 40, "t_ms": 4200, "text": "jumps here"}]}))
        text = report.describe(REPORT_ID)
        self.assertIn("4.20s #1 (10,20) 30x40: jumps here", text)
        self.assertIn("note: overall", text)

    def test_show_says_when_video_capture_stopped_early_or_was_refused(self):
        self.store({"start_ns": VIDEO_START_NS, "stopped_ns": at(7.0), "refused": False, "size_px": VIDEO_PX}, with_video_file=False)
        self.assertIn("capture stopped at", report.describe(REPORT_ID))
        (self.folder / "report.json").write_text(json.dumps(sample_report({"start_ns": None, "stopped_ns": None, "refused": True, "size_px": None})))
        self.assertIn("video refused", report.describe(REPORT_ID))

    def test_show_of_an_unknown_report_says_the_folder_is_missing(self):
        self.assertIn("is missing", report.describe("20260101-000000-zzzz"))

    def test_show_prints_the_last_tile_studio_line(self):
        events = [{"t_ns": 1, "type": "keyframe", "state": {"studio": "kind=player,at=0.0"}},
                  {"t_ns": 2, "type": "keyframe", "state": {"route": "tile_studio"}},
                  {"t_ns": 3, "type": "keyframe", "state": {"studio": "kind=player,at=0.4"}}]
        self.assertEqual(["  kind=player,at=0.4"], report.studio_lines(events))
        self.assertEqual([], report.studio_lines(events[1:2]))


if __name__ == "__main__":
    unittest.main()
