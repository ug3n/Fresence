import importlib.util
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("report_replay", Path(__file__).with_name("report-replay.py"))
report_replay = importlib.util.module_from_spec(spec)
spec.loader.exec_module(report_replay)

REPORT = {"device": {"screen_px": [1440, 3120]}}


def touch(at_ms, phase, x, y, pointer=0):
    return {"t_ns": 5_000_000_000 + at_ms * 1_000_000, "type": "touch", "phase": phase, "pointer": pointer, "x": x, "y": y}


class PlanTest(unittest.TestCase):
    def test_the_first_down_is_at_zero_and_gaps_are_kept(self):
        events = [touch(100, "down", 720, 1560), touch(150, "move", 720, 1400), touch(310, "up", 720, 1200)]
        self.assertEqual(report_replay.lines(report_replay.plan(REPORT, events, 1440, 3120)), ["0 down 720 1560", "50 move 720 1400", "210 up 720 1200"])

    def test_positions_scale_to_the_phone_replayed_on(self):
        steps = report_replay.plan(REPORT, [touch(0, "down", 720, 1560), touch(10, "up", 720, 1560)], 1080, 2400)
        self.assertEqual(report_replay.lines(steps), ["0 down 540 1200", "10 up 540 1200"])

    def test_moves_of_a_gesture_cut_by_the_window_are_dropped(self):
        events = [touch(0, "move", 1, 1), touch(10, "up", 1, 1), touch(500, "down", 10, 10), touch(520, "up", 10, 10)]
        self.assertEqual(report_replay.lines(report_replay.plan(REPORT, events, 1440, 3120)), ["0 down 10 10", "20 up 10 10"])

    def test_a_cancel_ends_the_gesture_like_an_up(self):
        steps = report_replay.plan(REPORT, [touch(0, "down", 5, 5), touch(30, "cancel", 5, 5)], 1440, 3120)
        self.assertEqual(steps[-1][1], "up")

    def test_a_second_finger_is_left_out(self):
        steps = report_replay.plan(REPORT, [touch(0, "down", 5, 5), touch(5, "down", 9, 9, pointer=1), touch(30, "up", 5, 5)], 1440, 3120)
        self.assertEqual([s[1] for s in steps], ["down", "up"])

    def test_no_touch_gives_no_plan(self):
        self.assertEqual(report_replay.plan(REPORT, [{"t_ns": 1, "type": "route", "route": "room"}], 1440, 3120), [])


class StartRouteTest(unittest.TestCase):
    def frame(self, at_ms, screen):
        return {"t_ns": 5_000_000_000 + at_ms * 1_000_000, "type": "frame", "dur_ms": 8.0, "marks": {"screen": screen}}

    def test_the_screen_of_the_first_down_wins_over_the_route_at_send(self):
        events = [self.frame(0, "home"), touch(100, "down", 1, 1), self.frame(100, "home"), touch(120, "up", 1, 1),
                  {"t_ns": 5_200_000_000, "type": "route", "route": "about"}]
        self.assertEqual(report_replay.start_route({"route": "about"}, events), "home")

    def test_without_a_screen_before_the_touch_the_next_one_is_taken(self):
        events = [touch(0, "down", 1, 1), touch(10, "up", 1, 1), self.frame(30, "room")]
        self.assertEqual(report_replay.start_route({"route": "about"}, events), "room")

    def test_without_any_screen_the_route_at_send_is_taken(self):
        self.assertEqual(report_replay.start_route({"route": "about"}, [touch(0, "down", 1, 1)]), "about")


class KeyframeTest(unittest.TestCase):
    def keyframe(self, at_ms, **state):
        return {"t_ns": 5_000_000_000 + at_ms * 1_000_000, "type": "keyframe", "state": state}

    def test_the_latest_keyframe_before_the_first_down_is_the_start_state(self):
        events = [self.keyframe(-9000, room="old"), self.keyframe(-100, room="nora", scroll="1450"), touch(0, "down", 1, 1),
                  self.keyframe(500, room="weekend")]
        self.assertEqual(report_replay.start_keyframe(events)["room"], "nora")

    def test_a_report_without_a_keyframe_has_no_start_state(self):
        self.assertIsNone(report_replay.start_keyframe([touch(0, "down", 1, 1)]))

    def test_a_keyframe_after_the_first_down_is_not_a_start_state(self):
        self.assertIsNone(report_replay.start_keyframe([touch(0, "down", 1, 1), self.keyframe(500, room="weekend")]))

    def test_restore_args_carry_the_demo_and_the_restored_parts_only(self):
        state = {"demo": "regular", "route": "home", "room": "ab", "scroll": "1450", "viewer": "own/post"}
        self.assertEqual(report_replay.restore_args(state), ("regular", "room=ab;scroll=1450;viewer=own/post"))


class CompareTest(unittest.TestCase):
    def test_equal_buffers_do_not_differ(self):
        self.assertEqual(report_replay.difference(bytes([10, 200]), bytes([10, 200])), 0)

    def test_a_black_and_a_white_screen_differ_fully(self):
        self.assertEqual(report_replay.difference(bytes(4), bytes([255] * 4)), 1.0)

    def test_buffers_of_another_size_differ_fully(self):
        self.assertEqual(report_replay.difference(bytes(4), bytes(5)), 1.0)

    def test_a_viewer_over_a_feed_is_far_from_the_feed(self):
        feed, viewer = bytes([200] * 100), bytes([10] * 100)
        self.assertGreater(report_replay.difference(feed, viewer), report_replay.MISMATCH_LIMIT)

    def test_small_noise_stays_under_the_limit(self):
        self.assertLess(report_replay.difference(bytes([100] * 100), bytes([110] * 100)), report_replay.MISMATCH_LIMIT)


if __name__ == "__main__":
    unittest.main()
