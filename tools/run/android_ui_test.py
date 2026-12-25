import contextlib
import importlib.util
import io
import json
import re
import shlex
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path
from unittest import mock

spec = importlib.util.spec_from_file_location("android_ui", Path(__file__).with_name("android-ui.py"))
android_ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(android_ui)

CARD = (42, 0, 1038, 0)


def node(bounds, text="", desc="", clickable=False, enabled=True, children=()):
    element = ET.Element("node", {
        "text": text, "content-desc": desc, "clickable": str(clickable).lower(), "enabled": str(enabled).lower(),
        "bounds": "[{},{}][{},{}]".format(*bounds),
    })
    element.extend(children)
    return element


def card(top, children, enabled=True):
    return node((42, top, 1038, top + 400), clickable=True, enabled=enabled, children=[node((84, top + 30, 1000, top + 380), children=children)])


def header(top, initial, name, status):
    avatar = [node((84, top + 30, 204, top + 150), text=initial)] if initial else []
    return node((84, top + 30, 1000, top + 150), children=avatar + [node((230, top + 40, 600, top + 90), text=name), node((230, top + 95, 600, top + 140), text=status)])


def tile(left, top, right, text):
    return node((left, top, right, top + 150), clickable=True, children=[node((left + 20, top + 20, right - 20, top + 80), text=text)])


def chevron(top):
    return node((498, top + 310, 582, top + 394), desc="Details", clickable=True)


def fresh_pill(top):
    return node((330, top + 305, 750, top + 398), clickable=True, children=[node((420, top + 325, 700, top + 375), text="New photo and clip")])


def screen():
    poll = node((42, 0, 1038, 380), clickable=True, desc="Double-tap to follow", children=[
        node((84, 20, 204, 140), text="M"),
        node((230, 30, 600, 80), text="Maya asks"),
        node((900, 20, 1000, 120), desc="Collapse new item", clickable=True),
        node((230, 140, 900, 190), text="Where on Saturday?"),
        node((84, 250, 360, 350), clickable=True, children=[node((100, 270, 340, 330), text="Cinema")]),
        node((402, 250, 678, 350), clickable=True, children=[node((420, 270, 660, 330), text="Cafe")]),
        node((720, 250, 996, 350), clickable=True, children=[node((740, 270, 980, 330), text="At home")]),
    ])
    nika = card(400, [header(400, "N", "Nika", "Writing code"), tile(84, 550, 500, "19.5 GB"), chevron(400)])
    theo = card(800, [header(800, "", "Theo", "In a match"), tile(84, 950, 996, "Bottlefield 6"), chevron(800)])
    maya = card(1200, [header(1200, "M", "Maya", "Online"), tile(84, 1350, 500, "Thirteen Umbrellas"), tile(540, 1350, 996, "Figma"), fresh_pill(1200)])
    jonas = card(1600, [header(1600, "", "Jonas", "In class"), tile(84, 1750, 500, "Maps"), tile(540, 1750, 996, "5200")], enabled=False)
    nora = card(2000, [header(2000, "N", "Nora", "Online"), tile(84, 2150, 996, "8,400")])
    return node((0, 0, 1080, 2400), children=[node((0, 0, 1080, 2400), children=[poll, nika, theo, maya, jonas, nora])])


class TogglesTest(unittest.TestCase):
    def test_each_card_with_details_names_its_own_control(self):
        self.assertEqual(android_ui.toggles(screen()), [
            "Nika|[498,710][582,794]",
            "Theo|[498,1110][582,1194]",
            "Maya|[330,1505][750,1598]",
        ])

    def test_a_poll_item_with_the_card_name_in_its_text_is_not_that_card(self):
        names = [line.split("|")[0] for line in android_ui.toggles(screen())]
        self.assertNotIn("Maya asks", names)
        self.assertEqual(names.count("Maya"), 1)

    def test_a_card_without_details_has_no_control(self):
        names = [line.split("|")[0] for line in android_ui.toggles(screen())]
        self.assertNotIn("Jonas", names)
        self.assertNotIn("Nora", names)

    def test_a_chevron_under_a_stage_bar_whose_touch_targets_overlap_it_is_still_the_cards_control(self):
        bar = stage_bar(1603)
        chevron = node((463, 1719, 617, 1851), clickable=True, children=[node((463, 1746, 617, 1823), desc="Details")])
        maya = node((44, 231, 1036, 1856), clickable=True, children=[node((84, 260, 400, 330), text="Maya"), *bar, chevron])
        self.assertEqual(android_ui.toggles(node((0, 0, 1080, 2400), children=[maya])), ["Maya|[463,1719][617,1851]", "@open|[463,1719][617,1851]"])

    def test_the_plain_dump_keeps_its_rows(self):
        rows = android_ui.rows(screen())
        self.assertIn("Maya||[230,1240][600,1290]", rows)
        self.assertIn("|Details|[498,710][582,794]", rows)


def stage_screen(*bar):
    maya = node((42, 200, 1038, 1700), clickable=True, children=[node((84, 230, 1000, 330), text="Maya"), *bar])
    mini = node((24, 2000, 386, 2362), desc="Maya", children=[node((322, 2298, 380, 2356), desc="Close", clickable=True)])
    return node((0, 0, 1080, 2400), children=[maya, mini])


def stage_bar(top):
    return [node((84, top, 216, top + 132), desc="Clip sound", clickable=True), node((732, top, 864, top + 132), desc="Full screen", clickable=True),
            node((864, top, 996, top + 132), desc="Close", clickable=True)]


def open_card_screen(named):
    name = [node((84, 230, 1000, 330), text="Maya")] if named else []
    tile = node((84, 400, 996, 1312), desc="Clip", clickable=True)
    maya = node((42, 200 if named else -300, 1038, 1600), clickable=True, children=[node((84, 230, 1000, 1580), children=[
        *name, tile, *stage_bar(1320), node((498, 1480, 582, 1564), desc="Details", clickable=True)])])
    nika = card(1700, [header(1700, "N", "Nika", "Writing code"), chevron(1700)])
    return node((0, 0, 1080, 2400), children=[maya, nika])


PIXEL_FAB = (622, 2740, 818, 2936)
PIXEL_CLIP = (98, 1406, 705, 2013)


def pixel_maya(clip_box):
    return node((56, 313, 1383, 2300), clickable=True, children=[
        node((98, 313, 1342, 650), children=[node((139, 439, 562, 506), text="Thirteen Umbrellas"), node((915, 456, 1121, 550), text="Figma")]),
        node(clip_box, clickable=True, children=[
            node(clip_box, desc="Clip", children=[node((560, 1430, 690, 1520), desc="Sound", clickable=True)])]),
        node((735, 1406, 1342, 2013), clickable=True, children=[node((735, 1406, 1342, 2013), desc="Photo")]),
        node((678, 2150, 762, 2234), desc="Details", clickable=True),
    ])


JOB_23B_MAYA_TILES = """
<node class="android.view.View" clickable="true" bounds="[56,229][1384,908]">
  <node class="android.view.View" clickable="false" bounds="[98,229][1342,754]">
    <node class="android.view.View" clickable="false" bounds="[98,229][706,754]">
      <node class="android.view.View" clickable="false" bounds="[147,229][657,705]">
        <node class="android.view.View" clickable="true" bounds="[130,229][674,722]">
          <node class="android.view.View" content-desc="Clip" clickable="false" bounds="[130,313][674,722]"/>
          <node class="androidx.compose.ui.viewinterop.ViewFactoryHolder" clickable="false" bounds="[130,178][674,722]">
            <node class="android.view.TextureView" clickable="false" bounds="[130,178][674,722]"/>
          </node>
        </node>
      </node>
    </node>
    <node class="android.view.View" clickable="false" bounds="[734,229][1342,754]">
      <node class="android.view.View" clickable="false" bounds="[766,229][1310,722]">
        <node class="android.view.View" clickable="true" bounds="[766,229][1310,722]">
          <node class="android.view.View" content-desc="Photo" clickable="false" bounds="[766,313][1310,722]"/>
        </node>
      </node>
    </node>
  </node>
</node>
"""


BOUNDS_Y = re.compile(r"(\[-?\d+,)(-?\d+)\]")


def scrolled_down(xml, dy):
    return BOUNDS_Y.sub(lambda match: f"{match[1]}{int(match[2]) + dy}]", xml)


def job_23b_whole_clip():
    uncut = JOB_23B_MAYA_TILES.replace("[130,313]", "[130,178]").replace("[130,229]", "[130,178]")
    return ET.fromstring(scrolled_down(uncut, 953 - 178))


class TileTest(unittest.TestCase):
    def test_a_whole_square_tile_is_tapped_at_its_centre(self):
        self.assertEqual(android_ui.tile_center(pixel_maya(PIXEL_CLIP), "Clip"), "401 1709")

    def test_the_job_23b_clip_whole_on_screen_is_tapped_at_its_centre(self):
        self.assertEqual(android_ui.tile_center(job_23b_whole_clip(), "Clip"), "402 1225")

    def test_the_job_23b_clip_as_dumped_is_cut_by_the_list_top(self):
        self.assertEqual(android_ui.tile_center(ET.fromstring(JOB_23B_MAYA_TILES), "Clip"), "")

    def test_a_clickable_node_with_the_description_is_a_tile(self):
        screen = node((0, 0, 1440, 3120), children=[node(PIXEL_CLIP, desc="Clip", clickable=True)])
        self.assertEqual(android_ui.tile_center(screen, "Clip"), "401 1709")

    def test_a_tile_whose_only_clickable_ancestor_is_its_card_is_no_tile(self):
        maya = node((56, 313, 1383, 2300), clickable=True, children=[node(PIXEL_CLIP, children=[node(PIXEL_CLIP, desc="Clip")])])
        self.assertEqual(android_ui.tile_center(maya, "Clip"), "")

    def test_a_tile_cut_by_the_list_top_gives_no_point(self):
        self.assertEqual(android_ui.tile_center(pixel_maya((98, 313, 705, 520)), "Clip"), "")

    def test_a_tile_cut_by_the_photo_button_gives_no_point(self):
        cut = (98, 2400, 705, PIXEL_FAB[1])
        self.assertEqual(android_ui.tile_center(pixel_maya(cut), "Clip"), "")

    def test_a_text_that_reads_clip_is_no_tile(self):
        screen = node((0, 0, 1440, 3120), children=[node((98, 1406, 705, 2013), desc="Clip")])
        self.assertEqual(android_ui.tile_center(screen, "Clip"), "")

    def test_the_sound_badge_inside_the_tile_is_not_the_tile(self):
        self.assertEqual(android_ui.tile_center(pixel_maya(PIXEL_CLIP), "Sound"), "")


class OpenCardTest(unittest.TestCase):
    def test_the_card_with_the_open_tile_is_named_open_beside_its_own_name(self):
        self.assertEqual(android_ui.toggles(open_card_screen(named=True)), [
            "Maya|[498,1480][582,1564]",
            "@open|[498,1480][582,1564]",
            "Nika|[498,2010][582,2094]",
        ])

    def test_the_card_with_the_open_tile_needs_no_header_on_screen(self):
        self.assertEqual(android_ui.toggles(open_card_screen(named=False)), [
            "@open|[498,1480][582,1564]",
            "Nika|[498,2010][582,2094]",
        ])

    def test_no_open_tile_names_no_card_open(self):
        self.assertNotIn("@open", [line.split("|")[0] for line in android_ui.toggles(screen())])


class OpenTileTest(unittest.TestCase):
    def test_the_open_tile_is_the_grid_wide_square_above_its_stage_bar(self):
        self.assertEqual(android_ui.open_tile(stage_screen(*stage_bar(1400))), "84 488 996 1400")

    def test_a_close_on_another_row_is_not_the_bar_of_the_tile(self):
        self.assertEqual(android_ui.open_tile(stage_screen(node((732, 1400, 864, 1532), desc="Full screen", clickable=True))), "")

    def test_no_open_tile_gives_nothing(self):
        self.assertEqual(android_ui.open_tile(stage_screen()), "")


def clip_screen(clock):
    return node((0, 0, 1080, 2400), children=[node((400, 2000, 640, 2060), text=clock), node((420, 2100, 660, 2200), desc="View")])


class RecordingDotTest(unittest.TestCase):
    def test_a_running_clock_gives_the_box_left_of_it(self):
        self.assertEqual(android_ui.recording_dot(clip_screen("0:57")), "280,2000,400,2060")

    def test_the_box_stays_on_the_screen(self):
        screen = node((0, 0, 1080, 2400), children=[node((40, 2000, 200, 2060), text="1:00")])
        self.assertEqual(android_ui.recording_dot(screen), "0,2000,40,2060")

    def test_a_paused_clip_has_no_dot(self):
        self.assertEqual(android_ui.recording_dot(clip_screen("0:05 / 0:58")), "")

    def test_a_screen_with_no_clock_has_no_dot(self):
        self.assertEqual(android_ui.recording_dot(screen()), "")


class ClipTotalTest(unittest.TestCase):
    def test_a_paused_clip_gives_its_length_in_seconds(self):
        self.assertEqual(android_ui.clip_total(clip_screen("0:41 / 1:05")), "65")
        self.assertEqual(android_ui.clip_total(clip_screen("0:05 / 0:58")), "58")

    def test_a_recording_clip_has_no_length_yet(self):
        self.assertEqual(android_ui.clip_total(clip_screen("0:57")), "")


class Device:
    def __init__(self, *outcomes):
        self.outcomes = list(outcomes)

    def dump_hierarchy(self, root_in_active):
        outcome = self.outcomes.pop(0)
        if isinstance(outcome, Exception):
            raise outcome
        return outcome


class FakeClock:
    def __init__(self):
        self.now = 0.0

    def monotonic(self):
        return self.now

    def sleep(self, seconds):
        self.now += seconds


class PhoneDevice:
    def __init__(self, clock, dump_seconds, screens):
        self.clock, self.dump_seconds, self.screens, self.dumps = clock, dump_seconds, screens, 0

    def dump_hierarchy(self, root_in_active):
        self.clock.now += self.dump_seconds
        self.dumps += 1
        return ET.tostring(self.screens(self.dumps)).decode()


class SettledTest(unittest.TestCase):
    def settle(self, dump_seconds, screens):
        clock = FakeClock()
        device = PhoneDevice(clock, dump_seconds, screens)
        with mock.patch.object(android_ui.time, "sleep", clock.sleep), mock.patch.object(android_ui.time, "monotonic", clock.monotonic):
            root = android_ui.settled(device)
        return root, device.dumps, clock.now

    def test_a_running_clock_does_not_keep_the_screen_unsettled(self):
        root, dumps, _ = self.settle(0.07, lambda n: clip_screen(f"0:{n:02d}"))
        self.assertEqual(dumps, 2)
        self.assertEqual(android_ui.recording_dot(root), "280,2000,400,2060")

    def test_a_slow_dump_of_a_running_clock_settles_in_two_dumps(self):
        _, dumps, seconds = self.settle(3.0, lambda n: clip_screen(f"0:{n + 30:02d}"))
        self.assertEqual(dumps, 2)
        self.assertLess(seconds, 2 * 3.0 + 1)

    def test_a_paused_clip_with_a_moving_preview_clock_settles_in_two_dumps(self):
        root, dumps, _ = self.settle(0.07, lambda n: clip_screen(f"0:{n:02d} / 0:58"))
        self.assertEqual(dumps, 2)
        self.assertEqual(android_ui.clip_total(root), "58")

    def test_a_screen_that_keeps_changing_is_given_up_after_the_settle_time_on_a_slow_phone(self):
        _, dumps, seconds = self.settle(3.0, lambda n: node((0, 0, 1080, 2400), text=f"frame {n}"))
        self.assertLessEqual(seconds, android_ui.SETTLE_SECONDS + 3.0 + android_ui.SETTLE_PAUSE_SECONDS * dumps)
        self.assertLess(dumps, android_ui.SETTLE_ATTEMPTS)

    def test_a_moving_screen_on_a_fast_phone_keeps_trying_up_to_the_attempts(self):
        _, dumps, _ = self.settle(0.07, lambda n: node((0, 0, 1080, 2400), text=f"frame {n}"))
        self.assertEqual(dumps, android_ui.SETTLE_ATTEMPTS + 1)

    def test_a_changed_button_still_counts_as_a_change_next_to_the_clock(self):
        def screens(n):
            return node((0, 0, 1080, 2400), children=[node((400, 2000, 640, 2060), text=f"0:{n:02d}"), node((0, 0, 10, 10), desc="View" if n > 1 else "Skip")])
        _, dumps, _ = self.settle(0.07, screens)
        self.assertEqual(dumps, 3)


class DotOfRowsTest(unittest.TestCase):
    def test_the_rows_of_a_locked_recording_give_the_box(self):
        rows = android_ui.rows(clip_screen("0:03"))
        self.assertEqual(android_ui.dot_of_rows(rows), "280,2000,400,2060")

    def test_the_rows_of_a_paused_clip_give_nothing(self):
        self.assertEqual(android_ui.dot_of_rows(android_ui.rows(clip_screen("0:41 / 0:50"))), "")


class ClipStressCycleTest(unittest.TestCase):
    def cycle_lines(self):
        script = Path(__file__).resolve().parent.joinpath("android").read_text().splitlines()
        body = script[next(i for i, line in enumerate(script) if line.startswith("clip_stress() {")):]
        start = next(i for i, line in enumerate(body) if 'clip_stress_record "cycle-$cycle"' in line)
        end = next(i for i, line in enumerate(body) if i > start and "screen_record_end" in line)
        return body[start + 1:end]

    def test_a_cycle_asks_the_screen_nothing_while_the_recorder_runs(self):
        slow = re.compile(r"\b(lookup|ui|android_ui_mode|text_center|node_box|center_in|uv)\b")
        for line in self.cycle_lines():
            self.assertIsNone(slow.search(line), line)

    def test_a_cycle_holds_only_its_planned_steps(self):
        steps = [line.strip() for line in self.cycle_lines()]
        self.assertEqual(steps.count('sleep "$pause"'), 2)


class DumpRetryTest(unittest.TestCase):
    def dump(self, device):
        stderr = io.StringIO()
        with mock.patch.object(android_ui.time, "sleep"), contextlib.redirect_stderr(stderr):
            return android_ui.dump(device), stderr.getvalue()

    def test_a_truncated_reply_is_retried_with_one_line_and_no_traceback(self):
        cut = json.JSONDecodeError("Unterminated string starting at", '{"result": "<hier', 33)
        xml, log = self.dump(Device(cut, "<hierarchy/>"))
        self.assertEqual(xml, "<hierarchy/>")
        self.assertEqual(log, "ui_dump_retry attempt=1 error=JSONDecodeError\n")

    def test_a_dump_that_keeps_failing_ends_with_one_error_line(self):
        cut = json.JSONDecodeError("Unterminated string starting at", "{", 1)
        with self.assertRaises(SystemExit) as stopped:
            self.dump(Device(*[cut] * android_ui.DUMP_ATTEMPTS))
        self.assertIn("uiautomator2 dump failed", str(stopped.exception))


if __name__ == "__main__":
    unittest.main()
