# /// script
# requires-python = ">=3.11"
# dependencies = ["numpy"]
# ///
import contextlib
import inspect
import io
import math
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import numpy as np

sys.path.insert(0, str(Path(__file__).parent))
import motion  # noqa: E402

HEIGHT, WIDTH = 360, 180
TESTDATA = Path(__file__).parent / "testdata"
FRAME = 1 / 60


def picture(seed: int, block: int = 6) -> np.ndarray:
    coarse = np.random.default_rng(seed).uniform(0, 255, (HEIGHT // block, WIDTH // block))
    return np.kron(coarse, np.ones((block, block))).astype(np.float32)


def stripes(seed: int) -> np.ndarray:
    """Textured rows with no horizontal gradient: a list whose only straight vertical line is a page border."""
    rows = np.random.default_rng(seed).uniform(40, 220, (HEIGHT // 6, 1))
    return np.kron(rows, np.ones((6, WIDTH))).astype(np.float32)


def wavy(seed: int, vertical: bool = False) -> np.ndarray:
    """A textured room that is not the same at every horizontal (vertical) offset and has mild gradients, so a shifted
    copy does not match and a page border stands out."""
    size_along, size_across = (HEIGHT, WIDTH) if vertical else (WIDTH, HEIGHT)
    phase = np.random.default_rng(seed).uniform(0, 6.28, (size_across // 6, 1))
    bands = 120 + 60 * np.sin(np.arange(size_along) / 9 + phase)
    room = np.kron(bands, np.ones((6, 1)))
    return (room.T if vertical else room).astype(np.float32)


def eased_slide(count: int) -> np.ndarray:
    """A textured block slides 120 px down over a flat surface on a critically damped spring from rest."""
    block = picture(1)[:48, :48]
    frames = np.full((count, HEIGHT, WIDTH), 40, np.float32)
    for index in range(count):
        wt = 8 * index / (count - 1)
        top = int(40 + 120 * (1 - (1 + wt) * np.exp(-wt)))
        frames[index, top:top + 48, 60:108] = block
    return frames


PAGE_EDGE = [180, 170, 150, 126, 100, 76, 54, 36, 22, 12, 5, 1, 0, 0, 0, 0]


def page_cover(edges: list[int]) -> np.ndarray:
    """A flat page with a textured block in it slides over a textured room from the right; its left border is at x."""
    room = wavy(2)
    page = np.full((HEIGHT, WIDTH), 40, np.float32)
    page[100:220, 60:120] = stripes(5)[100:220, 60:120]
    frames = []
    for edge in edges:
        frame = room.copy()
        frame[:, edge:] = page[:, :WIDTH - edge]
        frames.append(frame)
    return np.stack(frames)


def sheet_under_bar(step: int, blank: range = range(0), fill: float | np.ndarray = 40) -> np.ndarray:
    """A sheet with a textured head and rows on a flat fill rises over a photo by step px a frame; its lower part comes
    out from under a textured bar fixed at the bottom. Row 1 of the sheet shows fill (the flat fill by default) in the
    frames of blank."""
    photo, bar_top = wavy(2), 300
    sheet = np.full((bar_top, WIDTH), 40, np.float32)
    sheet[:24] = picture(7)[:24]
    for at in range(40, bar_top - 30, 50):
        sheet[at:at + 30, 20:160] = picture(at)[:30, 20:160]
    frames = []
    tops = [290] * 3 + list(range(290, 80, -step)) + [80] * 4
    for index, top in enumerate(tops):
        frame = photo.copy()
        shown = sheet.copy()
        if index in blank:
            shown[90:120, 20:160] = fill
        frame[top:bar_top] = shown[:bar_top - top]
        frame[bar_top:] = picture(9)[bar_top:]
        frames.append(frame)
    return np.stack(frames)


def list_from_under_bar(step: int, blank: range = range(0), bar_bottom: int = 39) -> np.ndarray:
    """A list of glyph rows on a flat fill scrolls down by step px a frame from under a flat bar fixed at the top, the
    way a list clamps when a card at its end collapses. Rows 44-48 of the frames of blank go grey."""
    page = np.full((HEIGHT * 2, WIDTH), 220, np.float32)
    for at in range(10, len(page) - 20, 45):
        page[at:at + 14, 20:160] = picture(at)[:14, 20:160]
    offsets = [120] * 3 + list(range(120, 0, -step)) + [0] * 4
    frames = []
    for index, offset in enumerate(offsets):
        frame = np.full((HEIGHT, WIDTH), 15, np.float32)
        frame[bar_bottom:] = page[offset:offset + HEIGHT - bar_bottom]
        if index in blank:
            frame[44:48, 20:160] = 90
        frames.append(frame)
    return np.stack(frames)


LEAVING_EDGE = [0, 0, 0, 17, 53, 88, 115, 136, 151, 160, 166, 172, 176, 179, 180, 180, 180]
PARALLAX = 0.3


def page_leave(edges: list[int]) -> np.ndarray:
    """A flat page with textured blocks leaves to the right; the room under it follows at PARALLAX of the way, so two
    layers move at different speeds."""
    lead = int(WIDTH * PARALLAX)
    room = np.concatenate([wavy(3)[:, :lead], wavy(2)], axis=1)
    page = np.full((HEIGHT, WIDTH), 40, np.float32)
    page[40:120, 20:70] = picture(5)[40:120, 20:70]
    page[150:300, 90:150] = picture(7)[150:300, 90:150]
    frames = []
    for edge in edges:
        shift = round(PARALLAX * (WIDTH - edge))
        frame = room[:, shift:shift + WIDTH].copy()
        frame[:, edge:] = page[:, :WIDTH - edge]
        frames.append(frame)
    return np.stack(frames)


def flying_photo(glyph: int | None = None) -> np.ndarray:
    """A textured photo flies 12 px down and 8 px left a frame while it shrinks from 72 to 61 px over three frames above
    a textured card; the fourth and fifth frames show the first again, as a repeating texture does by coincidence. A
    flat glyph with a bright block hides the photo's inside in frame `glyph`."""
    card, photo = picture(11, 4), picture(12, 4)[:72, :72]
    frames = []
    for index in range(3):
        size = round(72 - 11 * index / 2)
        top, left = 60 + 12 * index, 100 - 8 * index
        shown = np.minimum((np.arange(size) * 72 / size).astype(int), 71)
        frame = card.copy()
        frame[top:top + size, left:left + size] = photo[np.ix_(shown, shown)]
        if index == glyph:
            frame[top + 4:top + size - 4, left + 4:left + size - 4] = 90
            frame[top + 12:top + 20, left + 12:left + 20] = 235
        frames.append(frame)
    return np.stack(frames + frames[:1] * 2)


def inside_photo(frames: np.ndarray) -> set[tuple[int, int]]:
    flying = motion.flickers(frames, np.arange(len(frames)) * FRAME)
    return {cell for f in flying if f.kind == "flicker" for cell in f.cells if 6 <= cell[0] <= 9 and 9 <= cell[1] <= 12}


def kinds(frames: np.ndarray, times: np.ndarray | None = None) -> list[str]:
    if times is None:
        times = np.arange(len(frames)) * FRAME
    return [f.kind for f in motion.analyse(frames, times) if f.kind != "transition"]


def slide_times(count: int, frame: float, late: dict[int, float]) -> np.ndarray:
    """Frame times of a page_slide of count steps recorded every frame seconds, step i taking late[i] instead."""
    spans = [frame] * 2 + [late.get(index, frame) for index in range(count)] + [frame] * 3
    return np.concatenate([[0.0], np.cumsum(spans)])


class MotionTest(unittest.TestCase):
    def test_eased_slide_is_clean(self):
        self.assertEqual(kinds(eased_slide(24)), [])

    def test_a_disc_that_goes_empty_between_two_pictures_is_a_placeholder(self):
        frames = np.stack([picture(2)] * 4 + [np.full((HEIGHT, WIDTH), 90, np.float32)] * 6 + [picture(3)] * 4)
        self.assertIn("placeholder", kinds(frames))

    def test_a_glyph_frame_between_two_equal_thumbnails_is_a_flicker(self):
        thumbnail = picture(4)
        glyph = thumbnail.copy()
        glyph[100:160, 60:120] = 90
        glyph[120:140, 80:100] = 230
        self.assertIn("flicker", kinds(np.stack([thumbnail] * 4 + [glyph] + [thumbnail] * 4)))

    def test_a_one_level_flip_of_a_flat_area_is_not_a_flicker(self):
        frames = eased_slide(24)
        for index in (3, 5, 6, 9, 10):
            frames[index, :80, :] += 1
        self.assertEqual(kinds(frames), [])

    def test_a_one_level_flip_of_a_textured_picture_is_not_a_flicker(self):
        thumbnail = picture(4)
        frames = np.stack([thumbnail, thumbnail, thumbnail + 1, thumbnail, thumbnail + 1, thumbnail, thumbnail, thumbnail])
        self.assertEqual(kinds(frames), [])

    def test_a_slide_that_skips_most_of_the_way_in_one_frame_is_a_jump(self):
        frames = eased_slide(24)
        frames = np.concatenate([frames[:2], frames[14:]])
        self.assertIn("jump", kinds(frames))

    def test_a_jump_inside_the_keyboard_is_placed_there_despite_a_clock_tick_above(self):
        slide = eased_slide(24)
        slide = np.concatenate([slide[:2], slide[14:]])
        top = HEIGHT * 4 // 10 // motion.CELL * motion.CELL
        frames = np.stack([np.concatenate([picture(1)[:top], frame[top:]]) for frame in slide])
        frames[2:, 4:12, 4:12] += 60
        jumps = [f for f in motion.analyse(frames, np.arange(len(frames)) * FRAME) if f.kind == "jump"]
        self.assertTrue(jumps)
        for jump in jumps:
            self.assertGreaterEqual(min(row for row, _ in jump.cells) * motion.CELL, top)

    def test_cards_scrolling_past_flat_gaps_are_clean(self):
        page = np.full((HEIGHT * 3, WIDTH), 40, np.float32)
        for top in range(0, HEIGHT * 3, 100):
            page[top:top + 64, 12:168] = picture(top)[:64, 12:168]
        frames = np.stack([page[offset:offset + HEIGHT] for offset in range(0, HEIGHT * 2, 9)])
        self.assertNotIn("placeholder", kinds(frames))

    def test_a_block_that_appears_in_one_frame_is_a_snap(self):
        frames = eased_slide(24)
        self.assertIn("snap", kinds(np.stack([frames[0]] * 4 + [frames[-1]] * 4)))

    def test_a_small_instant_change_is_not_a_snap(self):
        before = np.full((HEIGHT, WIDTH), 40, np.float32)
        after = before.copy()
        after[20:32, 20:44] = 230
        self.assertEqual(kinds(np.stack([before] * 4 + [after] * 4)), [])


class CoverTest(unittest.TestCase):
    def test_a_flat_page_covering_a_textured_room_is_not_a_placeholder(self):
        self.assertNotIn("placeholder", kinds(page_cover(PAGE_EDGE)))

    def test_a_sheet_covering_from_the_bottom_is_not_a_placeholder(self):
        room = wavy(2, vertical=True)
        sheet = np.full((HEIGHT, WIDTH), 40, np.float32)
        sheet[120:200, 30:150] = wavy(5, vertical=True)[120:200, 30:150]
        frames = []
        for edge in PAGE_EDGE:
            frame = room.copy()
            frame[edge * 2:] = sheet[:HEIGHT - edge * 2]
            frames.append(frame)
        self.assertNotIn("placeholder", kinds(np.stack(frames)))

    def test_a_blink_on_the_room_side_of_the_border_is_still_a_placeholder(self):
        frames = page_cover(PAGE_EDGE)
        frames[3:8, 100:160, 0:36] = 90
        self.assertIn("placeholder", kinds(frames))

    def test_blocks_of_a_page_leaving_over_a_room_that_follows_slower_are_not_placeholders(self):
        self.assertNotIn("placeholder", kinds(page_leave(LEAVING_EDGE)))

    def test_a_blink_on_the_leaving_page_is_still_a_placeholder(self):
        frames = page_leave(LEAVING_EDGE)
        for index in (5, 6):
            left = LEAVING_EDGE[index] + 20
            frames[index, 40:120, left:left + 50] = 40
        self.assertIn("placeholder", kinds(frames))

    def test_rows_of_a_sheet_sliding_out_from_under_a_fixed_bar_are_not_placeholders(self):
        for step in (3, 8, 24):
            with self.subTest(step=step):
                self.assertNotIn("placeholder", kinds(sheet_under_bar(step)))

    def test_a_row_that_goes_flat_inside_the_sliding_sheet_is_still_a_placeholder(self):
        self.assertIn("placeholder", kinds(sheet_under_bar(3, blank=range(50, 54))))

    def test_a_row_that_goes_flat_for_one_frame_inside_the_sliding_sheet_is_still_a_placeholder(self):
        for step, frame in ((3, 50), (8, 20)):
            with self.subTest(step=step):
                self.assertIn("placeholder", kinds(sheet_under_bar(step, blank=range(frame, frame + 1))))

    def test_a_row_that_flashes_another_picture_for_one_frame_inside_the_sliding_sheet_is_still_a_flicker(self):
        self.assertIn("flicker", kinds(sheet_under_bar(3, blank=range(50, 51), fill=picture(1)[:30, 20:160])))

    def test_a_panel_flicked_down_on_the_pixel_is_clean(self):
        for name in ("post-panel-flick-stack", "post-panel-flick-rows"):
            with self.subTest(clip=name):
                clip = np.load(TESTDATA / f"{name}.npz")
                frames, times = clip["frames"].astype(np.float32), clip["times"]
                self.assertEqual(kinds(frames, times), [])
                with mock.patch.object(motion, "slid", return_value=False), \
                        mock.patch.object(motion, "travelled", return_value=False):
                    self.assertNotEqual(kinds(frames, times), [])

    def test_glyph_rows_scrolling_down_from_under_a_fixed_bar_are_not_a_flicker(self):
        for step in (3, 9, 14, 20):
            with self.subTest(step=step):
                self.assertNotIn("flicker", kinds(list_from_under_bar(step)))

    def test_a_row_that_blinks_past_what_the_scroll_uncovered_under_the_bar_is_still_a_flicker(self):
        self.assertIn("flicker", kinds(list_from_under_bar(3, blank=range(14, 15))))

    def test_the_card_collapsing_at_the_list_end_on_the_pixel_is_clean(self):
        clip = np.load(TESTDATA / "card-pill-collapse-bar.npz")
        frames, times = clip["frames"].astype(np.float32), clip["times"]
        self.assertEqual(kinds(frames, times), [])

    def test_a_border_that_stands_still_covers_nothing(self):
        frames = page_cover([100] * 16)
        frames[3:8, 100:160, 120:170] = 90
        self.assertIn("placeholder", kinds(frames))

    def test_a_border_that_wanders_back_and_forth_covers_nothing(self):
        frames = page_cover([100, 110, 100, 110, 100, 110, 100, 110, 100, 110, 100, 110])
        frames[3:8, 100:160, 130:170] = 90
        self.assertIn("placeholder", kinds(frames))


def clip(name: str) -> tuple[np.ndarray, np.ndarray]:
    loaded = np.load(TESTDATA / f"{name}.npz")
    return loaded["frames"].astype(np.float32), loaded["times"]


class RegionCheckTest(unittest.TestCase):
    """Redmi recordings of the media viewer: the pill thumb across a close into it, the viewer across a swipe onto a clip page."""

    def test_pill_thumb_dropped_for_one_frame_after_the_close_is_a_blink(self):
        found = motion.region_blinks(*clip("pill-close-blink-redmi"))
        self.assertEqual([f.kind for f in found], ["blink"])

    def test_pill_thumb_resting_after_the_close_is_no_blink(self):
        self.assertEqual(motion.region_blinks(*clip("pill-close-rest-redmi")), [])

    def test_clip_page_black_before_its_first_frame_is_a_black_hole(self):
        found = motion.black_holes(*clip("clip-page-arrival-black-redmi"))
        self.assertEqual(len(found), 1)
        self.assertGreater(found[0].end - found[0].start, 0.1)

    def test_region_that_never_goes_black_has_no_black_hole(self):
        self.assertEqual(motion.black_holes(*clip("pill-close-rest-redmi")), [])


class StallCheckTest(unittest.TestCase):
    """A region that moves, stands for a while, then moves on: the held pose of a release and the missed presents of a close."""

    @staticmethod
    def moving(offsets: list[int]) -> np.ndarray:
        return np.stack([np.roll(wavy(3), offset, axis=0) for offset in offsets])

    def test_a_pose_held_for_four_tenths_of_a_second_between_two_moves_is_a_stall(self):
        frames = self.moving([0, 6, 12, 18] + [18] * 24 + [24, 30, 36])
        found = motion.stalls(frames, np.arange(len(frames)) * FRAME)
        self.assertEqual([f.kind for f in found], ["stall"])
        self.assertAlmostEqual(found[0].end - found[0].start, 25 * FRAME, places=3)

    def test_a_region_that_moves_every_frame_has_no_stall(self):
        frames = self.moving(list(range(0, 120, 6)))
        self.assertEqual(motion.stalls(frames, np.arange(len(frames)) * FRAME), [])

    def test_a_region_that_comes_to_rest_and_stays_has_no_stall(self):
        frames = self.moving([0, 6, 12, 18] + [18] * 40)
        self.assertEqual(motion.stalls(frames, np.arange(len(frames)) * FRAME), [])

    def test_a_missed_present_is_a_stall_by_the_clock_of_the_video(self):
        frames = self.moving([0, 6, 12, 18, 24, 30])
        times = np.array([0, 1, 2, 3, 15, 16]) * FRAME
        self.assertEqual(len(motion.stalls(frames, times)), 1)


class CounterCheckTest(unittest.TestCase):
    """Redmi recordings of the counter clip opened from a pill: it has to play, and never step back once it moved."""

    @classmethod
    def setUpClass(cls):
        cls.faces, cls.aspect = motion.counter_faces(motion.decode(str(motion.COUNTER_CLIP))[0])

    def verdict(self, name: str) -> tuple[bool, list[str]]:
        frames, times = clip(name)
        return motion.counter_verdict(motion.counter_reads(frames, times, self.faces, self.aspect), len(self.faces))

    def test_a_counter_clip_that_plays_after_the_pill_opens_passes(self):
        self.assertTrue(self.verdict("counter-pill-open-plays-redmi")[0])

    def test_a_counter_clip_stuck_on_its_first_frame_after_the_pill_opens_fails(self):
        self.assertFalse(self.verdict("counter-pill-open-stuck-redmi")[0])

    def test_a_step_back_after_the_counter_moved_fails(self):
        reads = [motion.CounterRead(i / 60, f) for i, f in enumerate([0, 3, 6, 9, 12, 15, 18, 21, 24, 27, 30, 33, 20, 23])]
        self.assertFalse(motion.counter_verdict(reads, 1800)[0])

    def test_a_loop_from_the_last_frames_to_the_first_is_no_step_back(self):
        reads = [motion.CounterRead(i / 60, f) for i, f in enumerate([1700, 1720, 1740, 1760, 1780, 1795, 2, 5, 8, 11, 14, 17])]
        self.assertTrue(motion.counter_verdict(reads, 1800)[0])

    def test_an_advancing_clip_with_a_stray_frame_is_named_stray_not_stalled(self):
        reads = [motion.CounterRead(i / 60, f) for i, f in enumerate([0, 3, 6, 9, 12, 15, 18, 21, 24, 27, 30, 33, 20, 23])]
        self.assertTrue(motion.counter_verdict(reads, 1800)[1][-1].endswith(", stray frames"))

    def test_a_counter_that_does_not_move_is_named_stalled(self):
        reads = [motion.CounterRead(i / 60, 0) for i in range(60)]
        self.assertTrue(motion.counter_verdict(reads, 1800)[1][-1].endswith(", stalled"))

    def test_old_frames_shown_after_a_replay_from_the_end_are_one_stray_step_back(self):
        reads = [motion.CounterRead(i / 30, f) for i, f in enumerate(list(range(0, 90, 3)) + [89, 89, 18, 21, 2, 3, 4, 6, 9, 12])]
        ok, lines = motion.counter_verdict(reads, 90)
        self.assertFalse(ok)
        self.assertEqual([line for line in lines if line.startswith("back ")], ["back 0021 -> 0002 at 1133 ms"])
        self.assertTrue(lines[-1].endswith(", stray frames"))


class PixelFlickerTest(unittest.TestCase):
    """Job 30 Pixel videos, frames of the flicker findings that are content moving through the cells."""

    def test_a_card_that_moves_by_a_phone_pixel_and_back_is_not_a_flicker(self):
        self.assertNotIn("flicker", kinds(*clip("flicker-card-toggle")))

    def test_cards_sliding_out_from_under_the_header_are_not_a_flicker(self):
        for name in ("flicker-room-switch-catch", "flicker-room-pick", "flicker-room-switch"):
            with self.subTest(clip=name):
                self.assertNotIn("flicker", kinds(*clip(name)))

    def test_a_sticker_carried_off_by_the_leaving_page_is_not_a_flicker(self):
        self.assertNotIn("flicker", kinds(*clip("flicker-route-settings")))

    def test_a_glyph_frame_over_the_card_that_moves_by_a_pixel_is_still_a_flicker(self):
        frames, times = clip("flicker-card-toggle")
        frames[1, 336:384, 24:96] = picture(4)[:48, :72]
        self.assertIn("flicker", kinds(frames, times))

    def test_a_fixed_button_that_blinks_over_the_cards_sliding_from_under_the_header_is_still_a_flicker(self):
        frames, times = clip("flicker-room-switch")
        frames[:, 144:192, 36:108] = picture(5)[:48, :72]
        frames[1, 144:192, 36:108] = picture(6)[:48, :72]
        self.assertIn("flicker", kinds(frames, times))


class FlightTest(unittest.TestCase):
    """An object that flies diagonally and shrinks over a textured background, in a synthetic scene and in the frames of
    a sent photo flying to the camera button (Pixel emulator, video 180 px wide)."""

    def test_a_photo_that_shrinks_while_it_flies_diagonally_is_not_a_flicker(self):
        self.assertEqual(inside_photo(flying_photo()), set())

    def test_the_photo_needs_the_scaled_match(self):
        with mock.patch.object(motion, "scaled", return_value=False):
            self.assertNotEqual(inside_photo(flying_photo()), set())

    def test_a_glyph_frame_inside_the_flying_photo_is_still_a_flicker(self):
        self.assertNotEqual(inside_photo(flying_photo(glyph=1)), set())

    def test_a_sent_photo_flying_to_the_button_is_not_a_flicker(self):
        self.assertNotIn("flicker", kinds(*clip("flicker-send-flight")))
        with mock.patch.object(motion, "scaled", return_value=False):
            self.assertIn("flicker", kinds(*clip("flicker-send-flight")))

    def test_a_glyph_frame_over_the_flying_sent_photo_is_still_a_flicker(self):
        frames, times = clip("flicker-send-flight")
        frames[6, 168:216, 36:96] = picture(5)[:48, :60]
        self.assertIn("flicker", [f.kind for f in motion.flickers(frames, times)])


class XiaomiFlickerTest(unittest.TestCase):
    """Job 30 Xiaomi videos at 60 Hz: rooms sliding past the header and the bottom edge with a frame the recording
    dropped, content passing through the cells on staggered frames."""

    def test_rooms_sliding_across_a_dropped_frame_are_not_a_flicker(self):
        for name in ("flicker-room-pick-xiaomi", "flicker-room-switch-catch-xiaomi"):
            with self.subTest(clip=name):
                self.assertNotIn("flicker", kinds(*clip(name)))

    def test_content_lands_twice_as_far_across_a_dropped_frame(self):
        reach = motion.pan_reach(np.array([0, 1, 2, 4, 5, 9]) / 60)
        self.assertEqual(reach.tolist(), [motion.MAX_PAN, motion.MAX_PAN, 2 * motion.MAX_PAN, motion.MAX_PAN,
                                          motion.FLICKER_FRAMES * motion.MAX_PAN])

    def test_cards_under_the_header_are_seen_passing_across_the_dropped_frame(self):
        frames, times = clip("flicker-room-pick-xiaomi")
        header_row = {(4, col) for col in (1, 2, 3, 4, 6, 8, 9)}

        def flickering() -> set:
            return {cell for f in motion.flickers(frames, times) if f.kind == "flicker" for cell in f.cells}

        self.assertFalse(header_row & flickering())
        with mock.patch.object(motion, "pan_reach", side_effect=lambda t: np.full(len(t) - 1, motion.MAX_PAN)):
            self.assertEqual(header_row & flickering(), header_row)

    def test_the_room_slide_needs_the_passing_cells_counted(self):
        frames, times = clip("flicker-room-pick-xiaomi")
        with mock.patch.object(motion, "PASSING_GROUPS", 99):
            self.assertIn("flicker", kinds(frames, times))


class PanTest(unittest.TestCase):
    def test_a_periodic_list_scrolling_through_a_cell_is_not_a_flicker(self):
        pattern = np.kron(np.array([[220.0], [30.0]]), np.ones((6, WIDTH)))
        page = np.tile(pattern, (HEIGHT // 12 + 8, 1)).astype(np.float32)
        frames = np.stack([page[offset:offset + HEIGHT] for offset in range(0, 6 * 12, 6)])
        self.assertNotIn("flicker", kinds(frames))

    def test_a_stale_glyph_in_a_scrolling_list_is_still_a_flicker(self):
        page = np.tile(stripes(7), (3, 1))
        frames = np.stack([page[offset:offset + HEIGHT] for offset in range(0, 6 * 12, 6)])
        frames[5, 100:140, 60:120] = 250
        self.assertIn("flicker", kinds(frames))

    def test_a_crop_shorter_than_the_pan_search_does_not_crash(self):
        short = np.stack([picture(index)[:motion.MAX_PAN // 2] for index in range(6)])
        kinds(short)

    def test_a_pan_inside_a_short_crop_is_still_found(self):
        page = np.tile(stripes(7), (3, 1))
        height = motion.MAX_PAN // 2
        previous, current = page[:height], page[6:6 + height]
        moved = motion.carried(previous, current)
        self.assertLess(np.nanmean(np.abs(moved - current)), 1.0)


BAR = 30
CARD = 60


def page_slide(steps: list[int], cut_at: int | None = None) -> np.ndarray:
    """A full page of cards larger than any step moves up under a fixed status bar by the given steps per frame; from
    frame cut_at on another page shows at the same place."""
    pages = [np.concatenate([picture(seed + index, CARD) for index in range(5)]) for seed in (10, 20)]
    bar = picture(9)[:BAR]
    frames = []
    for index, offset in enumerate(np.concatenate([[0, 0, 0], np.cumsum(steps), [sum(steps)] * 3])):
        page = pages[1 if cut_at is not None and index >= cut_at + 3 else 0]
        frame = page[int(offset):int(offset) + HEIGHT].copy()
        frame[:BAR] = bar
        frames.append(frame)
    return np.stack(frames)


def damped_steps(distance: int, count: int) -> list[int]:
    at = distance * (1 - (1 + (wt := 8 * np.arange(count + 1) / count)) * np.exp(-wt))
    return [int(b) - int(a) for a, b in zip(np.round(at[:-1]), np.round(at[1:]))]


class SlideTest(unittest.TestCase):
    def test_a_full_page_moving_on_a_critically_damped_spring_is_not_a_jump(self):
        self.assertNotIn("jump", kinds(page_slide(damped_steps(600, 30))))

    def test_a_steady_slide_is_not_a_jump(self):
        self.assertNotIn("jump", kinds(page_slide([8] * 16)))

    def test_a_slide_with_one_doubled_step_is_a_jump(self):
        self.assertIn("jump", kinds(page_slide([8] * 8 + [16] + [8] * 8)))

    def test_a_cut_inside_a_slide_is_a_jump(self):
        self.assertIn("jump", kinds(page_slide([8] * 16, cut_at=8)))

    def test_a_slide_with_a_repeated_recorder_frame_is_not_a_jump(self):
        self.assertNotIn("jump", kinds(page_slide([8] * 8 + [0, 16] + [8] * 8)))

    def test_steps_alternating_short_and_long_at_a_steady_pace_are_not_a_jump(self):
        steps = [6, 14, 7, 14, 10, 11, 11, 12, 9, 10, 11, 10]
        self.assertNotIn("jump", kinds(page_slide(steps)))

    def test_a_page_that_holds_two_frames_and_catches_up_in_time_is_not_a_jump(self):
        steps = [27, 67, 0, 0, 48, 20, 7, 6, 4, 3, 3, 2, 2]
        frames = page_slide(steps)
        self.assertNotIn("jump", kinds(frames, slide_times(len(steps), 0.0171, {0: 0.046})))

    def test_a_late_frame_and_its_catch_up_at_120_hz_are_not_a_jump(self):
        steps = [2, 5, 7, 10, 20, 10, 11, 10, 9, 10, 8, 9]
        frames = page_slide(steps)
        self.assertNotIn("jump", kinds(frames, slide_times(len(steps), 0.0083, {3: 0.0168})))

    def test_a_slide_speeding_up_out_of_a_turn_is_not_a_jump(self):
        self.assertNotIn("jump", kinds(page_slide([2, 9, 8, 9, 9, 8, 9, 9, 8, 9])))

    def test_a_drag_that_lags_one_frame_and_catches_up_is_not_a_jump(self):
        self.assertNotIn("jump", kinds(page_slide([2, 30, 19, 14, 15, 14, 16, 14, 14, 15])))

    def test_a_cut_after_a_held_frame_is_a_jump(self):
        steps = [35, 46, 30, 58, 11, 9, 9, 8, 7, 6]
        frames = page_slide(steps, cut_at=3)
        self.assertIn("jump", kinds(frames, slide_times(len(steps), 0.0171, {3: 0.0646})))


def explained_per_edge(moved, still, block, cell, uncovered):
    off = ((moved - block) ** 2).mean(axis=1)
    held = ((still - block) ** 2).mean(axis=1)
    limit = motion.EXPLAINED ** 2
    if off.mean() < limit and off[cell].mean() < limit:
        return True
    rows = np.arange(len(off))
    depth = abs(uncovered)
    lines = (np.abs(np.diff(still.mean(axis=1))) > motion.EXPLAINED) & (np.abs(np.diff(block.mean(axis=1))) > motion.EXPLAINED)
    for edge in range(cell.start + 1, cell.stop):
        for moved_head in (True, False):
            moving = rows < edge if moved_head else rows >= edge
            error = np.where(moving, off, held)
            judged = np.ones(len(off), bool)
            if moved_head and uncovered < 0 and lines[edge - 1]:
                judged[max(edge - depth, 0):edge] = False
            elif not moved_head and uncovered > 0 and lines[edge - 1]:
                judged[edge:edge + depth] = False
            in_cell = judged[cell]
            if (moving & judged).any() and error[judged].mean() < limit and (not in_cell.any() or error[cell][in_cell].mean() < limit):
                return True
    return False


class ExplainedUpToEdgeTest(unittest.TestCase):
    def test_a_block_cut_at_a_line_is_judged_like_the_row_by_row_reference(self):
        rng = np.random.default_rng(7)
        size, width, verdicts = 3 * motion.CELL, motion.CELL, set()
        for case in range(1500):
            block = rng.uniform(0, 255, (size, width)).astype(np.float32)
            block[rng.integers(0, size, 3)] = rng.uniform(0, 255, (3, 1))
            cut = int(rng.integers(0, size + 1))
            noise = rng.uniform(0, 30) * rng.standard_normal((size, width)).astype(np.float32)
            moved, still = block + noise, block + noise[::-1]
            moved[cut:] = rng.uniform(0, 255, (size - cut, width))
            still[:cut] = rng.uniform(0, 255, (cut, width))
            if case % 3 == 0:
                moved[:cut], still[cut:] = block[:cut], block[cut:]
            at = int(rng.integers(0, 3))
            cell = slice(at * motion.CELL, (at + 1) * motion.CELL)
            uncovered = int(rng.choice([-9, -3, 0, 0, 2, 7, 40]))
            verdict = motion.explained_up_to_edge(moved, still, block, cell, uncovered)
            self.assertEqual(verdict, explained_per_edge(moved, still, block, cell, uncovered), f"case {case}")
            verdicts.add(verdict)
        self.assertEqual(verdicts, {True, False})


def per_frame_changes(*changes: float) -> tuple[np.ndarray, np.ndarray]:
    return np.array(changes, np.float32), np.arange(len(changes) + 1) * FRAME


class DragTest(unittest.TestCase):
    def test_content_following_a_steady_pointer_is_not_a_jump(self):
        change, times = per_frame_changes(16, 39, 41, 37, 32, 31, 30, 29, 30, 29, 30, 28, 28, 26, 26, 26, 10, 5, 3)
        self.assertNotIn("jump", [f.kind for f in motion.judge(change, times)])

    def test_a_steady_drag_with_a_repeated_recorder_frame_is_not_a_jump(self):
        change, times = per_frame_changes(30, 31, 29, 0, 30, 28, 0, 29, 31, 30, 28, 27, 25, 8, 4, 3, 3, 3, 3, 3, 3)
        self.assertNotIn("jump", [f.kind for f in motion.judge(change, times)])

    def test_a_frame_that_skips_ahead_inside_a_drag_is_still_a_jump(self):
        change, times = per_frame_changes(30, 30, 29, 31, 30, 30, 95, 30, 30, 29, 31, 30, 30)
        self.assertIn("jump", [f.kind for f in motion.judge(change, times)])

    def test_the_catch_up_after_a_dropped_frame_is_not_a_jump(self):
        change = np.array([30] * 6 + [30, 70] + [30] * 6, np.float32)
        times = np.concatenate([[0], np.cumsum([FRAME] * 6 + [2 * FRAME, FRAME] + [FRAME] * 6)])
        self.assertNotIn("jump", [f.kind for f in motion.judge(change, times)])

    def test_the_same_frame_without_a_stall_before_it_is_a_jump(self):
        change = np.array([30] * 7 + [70] + [30] * 6, np.float32)
        times = np.arange(len(change) + 1) * FRAME
        self.assertIn("jump", [f.kind for f in motion.judge(change, times)])

    def test_the_redmi_sticker_pile_with_pacing_noise_in_its_peak_is_not_a_jump(self):
        change, times = per_frame_changes(3, 4, 5, 6, 7, 9, 21, 27, 17, 26, 36, 31, 29, 20, 24, 24, 14, 9, 7, 5, 4, 3, 3)
        self.assertNotIn("jump", [f.kind for f in motion.judge(change, times)])

    def test_the_redmi_hold_menu_bell_with_two_big_frames_is_not_a_jump(self):
        change, times = per_frame_changes(3, 3, 3, 3, 4, 5.8, 13.0, 12.8, 7.3, 5.8, 2.7, 2, 2, 2, 2, 2, 2)
        self.assertNotIn("jump", [f.kind for f in motion.judge(change, times)])

    def test_a_single_step_over_twice_both_neighbours_inside_smooth_motion_is_a_jump(self):
        change, times = per_frame_changes(3, 5, 8, 11, 14, 17, 19, 21, 50, 21, 19, 17, 14, 11, 8, 5, 3)
        self.assertIn("jump", [f.kind for f in motion.judge(change, times)])

    def test_a_jump_spread_over_two_big_frames_after_slow_ones_is_still_a_jump(self):
        change, times = per_frame_changes(3, 5, 6, 6, 5, 40, 45, 6, 5, 4, 3)
        self.assertIn("jump", [f.kind for f in motion.judge(change, times)])

    def zoom_with_a_duplicate_frame(self, catch_up: float, hz: int) -> list[str]:
        change = np.array([6, 10, 14, 18, 22, 24, 24, 0, catch_up, 22, 18, 14, 10, 6, 3], np.float32)
        return [f.kind for f in motion.judge(change, np.arange(len(change) + 1) / hz)]

    def test_a_duplicate_frame_and_a_doubled_step_after_it_is_the_stall_not_a_jump(self):
        for hz in (60, 120):
            self.assertNotIn("jump", self.zoom_with_a_duplicate_frame(48, hz), hz)
            self.assertNotIn("jump", self.zoom_with_a_duplicate_frame(31, hz), hz)

    def test_a_step_over_twice_the_one_before_a_held_frame_is_still_a_jump(self):
        for hz in (60, 120):
            self.assertIn("jump", self.zoom_with_a_duplicate_frame(60, hz), hz)
            self.assertIn("jump", self.zoom_with_a_duplicate_frame(96, hz), hz)

    def test_the_job_21x_time_form_fade_keeps_its_jump_with_duplicate_frames_later_in_the_run(self):
        times = np.array([2468, 2490, 2505, 2523, 2562, 2579, 2605, 2621, 2641, 2690, 2705, 2723, 2741, 2763, 2775, 2793, 2809,
                          2824, 2845, 2869, 2885, 2902, 2918, 2936, 2952, 2977, 2997, 3013, 3030, 3044, 3062, 3079, 3095, 3114,
                          3133, 3151, 3172, 3190, 3208, 3225, 3262, 3298, 3318, 3343, 3362, 3380, 3395, 3408, 3448]) / 1000
        change = np.array([3.2, 32.6, 15.2, 6.2, 6.8, 7.4, 0.1, 9.3, 4.7, 2.1, 0.0, 1.9, 3.0, 0.0, 27.6, 28.6, 0.0, 29.9, 0.0,
                           30.6, 31.6, 31.9, 30.9, 0.0, 29.6, 27.7, 26.0, 24.5, 0.0, 22.5, 21.3, 19.3, 17.0, 13.4, 11.2, 8.8,
                           5.9, 6.0, 0.0, 3.1, 3.1, 0.0, 3.0, 0.0, 3.0, 0.1, 0.0, 6.0], np.float32)
        jumps = [(round(f.start * 1000), round(f.end * 1000)) for f in motion.judge(change, times) if f.kind == "jump"]
        self.assertIn((2490, 2505), jumps)

    def test_the_post_replies_media_dismiss_open_with_its_doubled_step_one_frame_after_the_held_one_is_not_a_jump(self):
        times = np.array([4713, 4721, 4729, 4737, 4746, 4754, 4762, 4770, 4780, 4787, 4795, 4804, 4812, 4820, 4829, 4837, 4845,
                          4854, 4862, 4870, 4878, 4887, 4896, 4904, 4912, 4921, 4929, 4938, 4945, 4954, 4961, 4970, 4978, 4986,
                          4994, 5003]) / 1000
        change = np.array([0.0, 11.5, 12.5, 14.6, 15.0, 0.4, 15.8, 25.2, 17.9, 17.5, 17.1, 18.0, 15.8, 14.2, 13.9, 13.8, 12.5,
                           11.6, 11.6, 10.2, 9.9, 8.9, 8.8, 7.4, 7.4, 6.9, 5.6, 4.6, 5.0, 3.8, 3.8, 3.1, 3.0, 2.0, 3.0],
                          np.float32)
        self.assertNotIn("jump", [f.kind for f in motion.judge(change, times)])

    def test_a_doubled_step_one_frame_after_a_held_one_that_outruns_the_pace_is_still_a_jump(self):
        for catch_up in (60, 50):
            change = np.array([6, 10, 14, 18, 22, 24, 24, 0, 24, catch_up, 22, 18, 14, 10, 6, 3], np.float32)
            self.assertIn("jump", [f.kind for f in motion.judge(change, np.arange(len(change) + 1) * FRAME)], catch_up)

    def test_a_held_frame_after_a_still_one_shares_no_rate(self):
        change = np.array([6, 10, 14, 18, 22, 24, 0, 0, 48, 22, 18, 14, 10, 6, 3], np.float32)
        self.assertIn("jump", [f.kind for f in motion.judge(change, np.arange(len(change) + 1) * FRAME)])

    def test_a_short_fast_run_followed_by_a_long_slow_tail_is_a_jump(self):
        change, times = per_frame_changes(26, 41, 49, 50, 47, 43, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5)
        self.assertIn("jump", [f.kind for f in motion.judge(change, times)])


HEADER = "Flags,FrameTimelineVsyncId,IntendedVsync,Vsync,FrameDeadline,FrameCompleted,"
PERIOD = 1000 / 60
ZERO = {"hitches": 0, "freezes": 0}


def dump(*frames: tuple[int, float, float]) -> str:
    """Frames as (flags, intended ms, completed ms) in a framestats dump with a doubled row, as two polls give."""
    rows = [f"{flags},1,{int(start * 1e6)},{int(start * 1e6)},{int((start + 33) * 1e6)},{int(done * 1e6)}," for flags, start, done in frames]
    return "\n".join(["---PROFILEDATA---", HEADER, *rows, *rows[:1], "---PROFILEDATA---"])


def run(hitches: int, freezes: int = 0) -> motion.Timing:
    return motion.Timing(100, 16, 17, 20, hitches, freezes, 0, 20)


class FrameTimingTest(unittest.TestCase):
    def test_frames_are_counted_once_and_skipped_frames_are_ignored(self):
        skipped = (8, 1051, 23081016809750.531)
        frames = motion.parse_framestats(dump((0, 1000, 1016), (0, 1017, 1034), (4, 1034, 1050), skipped, (40, 1068, 1500)))
        self.assertEqual(frames, [(1000, 1016), (1017, 1034), (1034, 1050)])

    def test_a_row_with_a_corrupt_completion_is_no_frame(self):
        frames = motion.parse_framestats(dump((0, 1000, 1016), (1, 1017, 72904454231621.894), (0, 1034, 1050)))
        self.assertEqual(motion.timing(frames, PERIOD).worst, 16)

    def test_a_row_cut_short_with_an_empty_cell_is_left_out_and_counted(self):
        cut = "0,1,1017000000,1017000000,1050000000,"
        text = dump((0, 1000, 1016), (0, 1034, 1050)) + "\n" + cut
        self.assertEqual(motion.parse_framestats(text), [(1000, 1016), (1034, 1050)])
        self.assertEqual(motion.malformed_rows(text), 1)

    def test_a_header_cut_short_drops_its_rows_and_is_counted(self):
        cut = "---PROFILEDATA---\nFlags,FrameTimelineVsyncId,IntendedVsync,Vsync\n0,1,1100000000,1100000000\n---PROFILEDATA---"
        text = dump((0, 1000, 1016), (0, 1034, 1050)) + "\n" + cut
        self.assertEqual(motion.parse_framestats(text), [(1000, 1016), (1034, 1050)])
        self.assertEqual(motion.malformed_rows(text), 1)

    def test_a_report_with_a_row_cut_short_is_printed_with_a_warning(self):
        cut = "0,1,1017000000,1017000000,1050000000,"
        lines = motion.timing_report([dump((0, 1000, 1016), (0, 1034, 1050)) + "\n" + cut], 60, motion.parse_budget(None))
        self.assertIn("    warning: 1 malformed framestats rows left out", lines)

    def test_hitches_freezes_dropped_vsyncs_and_the_longest_gap(self):
        frames = motion.parse_framestats(dump((0, 1000, 1016), (0, 1017, 1068), (0, 1067, 1167), (0, 1167, 1183), (0, 6000, 6016)))
        stats = motion.timing(frames, PERIOD)
        self.assertEqual((stats.frames, stats.hitches, stats.freezes, stats.dropped), (5, 2, 1, 7))
        self.assertAlmostEqual(stats.longest_gap, 99, places=0)

    def test_a_pause_between_steps_is_idle_not_dropped_vsyncs(self):
        frames = motion.parse_framestats(dump((0, 1000, 1016), (0, 1240, 1256), (0, 1257, 1273)))
        self.assertEqual(motion.timing(frames, PERIOD).dropped, 13)
        frames = motion.parse_framestats(dump((0, 1000, 1016), (0, 1300, 1316), (0, 1317, 1333)))
        self.assertEqual(motion.timing(frames, PERIOD).dropped, 0)

    def test_the_period_follows_the_refresh_rate(self):
        frames = motion.parse_framestats(dump((0, 1000, 1030), (0, 1011, 1041)))
        self.assertEqual(motion.timing(frames, 1000 / 120).hitches, 2)
        self.assertEqual(motion.timing(frames, 1000 / 60).hitches, 0)

    def test_the_median_run_decides_and_one_outlier_run_does_not_fail(self):
        self.assertEqual(motion.timing_verdict([run(5), run(0), run(0)], {"hitches": 0, "freezes": 0}), [])
        self.assertEqual(motion.timing_verdict([run(1), run(5), run(3)], {"hitches": 2, "freezes": 0}), ["hitches=3>2"])

    def test_one_aggregated_reason_per_kind(self):
        reasons = motion.timing_verdict([run(4, 1), run(4, 1), run(4, 1)], {"hitches": 2, "freezes": 0})
        self.assertEqual(reasons, ["hitches=4>2", "freezes=1>0"])

    def test_hitches_within_the_budget_pass(self):
        self.assertEqual(motion.timing_verdict([run(2), run(2), run(2)], {"hitches": 2, "freezes": 0}), [])

    def test_no_frames_fails_unless_indicative(self):
        empty = motion.Timing(0, 0, 0, 0, 0, 0, 0, 0)
        self.assertEqual(motion.timing_verdict([empty], {"hitches": 0}), ["no_frames"])
        self.assertEqual(motion.timing_verdict([empty], {"hitches": 0}, True), [])
        self.assertEqual(motion.timing_verdict([run(9)], {"hitches": 0}, True), [])

    def test_the_baseline_is_the_median_rounded_up(self):
        texts = [dump((0, 1000, 1070), (0, 1100, 1170)), dump((0, 1000, 1070)), dump((0, 1000, 1016))]
        self.assertEqual(motion.baseline(texts, 60)[0], "hitches=1 freezes=0")

    def test_the_report_has_each_run_and_the_median(self):
        text = dump((0, 1000, 1016), (0, 1017, 1068))
        lines = motion.timing_report([text, text, text], 60, {"hitches": 1})
        self.assertEqual(sum(line.startswith("  run ") for line in lines), 3)
        self.assertTrue(any(line.startswith("  median: ") for line in lines))
        self.assertEqual(lines[-1], "motion_ok")


class BudgetTest(unittest.TestCase):
    def test_a_budget_line_sets_its_keys_and_hitches_and_freezes_default_to_zero(self):
        self.assertEqual(motion.parse_budget("hitches=13 start=150"), {"hitches": 13, "freezes": 0, "start": 150})

    def test_a_phone_with_no_budget_line_is_reported_and_not_judged(self):
        text = dump((0, 1000, 1100), (0, 1100, 1200))
        lines = motion.timing_report([text], 60, motion.parse_budget(None))
        self.assertIn("no budget for this phone: frame timing is reported, not judged", lines)
        self.assertEqual(lines[-1], "motion_ok")
        self.assertEqual(motion.timing_report([text], 60, motion.parse_budget(""))[-1], "motion_failed hitches=2>0 freezes=2>0")

    FLOW = "note: a flow\nsteps: Settings\nbudget redmi-note-12: hitches=13 start=150\nbudget pixel-6-pro: hitches=0\n"

    def test_each_phone_reads_its_own_budget_line(self):
        self.assertEqual(motion.flow_budget(self.FLOW, "redmi-note-12"), {"hitches": 13, "freezes": 0, "start": 150})
        self.assertEqual(motion.flow_budget(self.FLOW, "pixel-6-pro"), {"hitches": 0, "freezes": 0})

    def test_a_phone_with_no_line_in_the_flow_gets_no_budget(self):
        self.assertIsNone(motion.flow_budget(self.FLOW, "sdk_gphone64_x86_64"))
        self.assertIsNone(motion.flow_budget("budget pixel-6-pro-x: hitches=1\n", "pixel-6-pro"))

    def test_an_unknown_key_is_refused(self):
        with self.assertRaises(ValueError):
            motion.parse_budget("hitch=3")


class HeaderTest(unittest.TestCase):
    def test_the_header_names_phone_build_rate_and_accessibility(self):
        self.assertEqual(motion.header("pixel-6-pro", "abc123 clean", 60, True, "null"),
                         ["phone: pixel-6-pro", "build: abc123 clean", "refresh: 60 Hz pinned", "accessibility: none"])
        services = "com.x/.A11y:org.y/.Reader"
        self.assertEqual(motion.header("p", "b", 120, False, services)[2:],
                         ["refresh: 120 Hz peak, left to the system: frame timing is reported, not judged",
                          "accessibility: com.x/.A11y, org.y/.Reader"])

    def test_the_cold_line_reports_the_warm_pass_without_judging_it(self):
        line = motion.cold(dump((0, 1000, 1100), (0, 1100, 1200)), None, 60)
        self.assertTrue(line.startswith("cold: frames 2,"))
        self.assertIn("hitches 2", line)
        self.assertTrue(line.endswith("not judged"))


class ActionMarksTest(unittest.TestCase):
    IDLE_HITCH = (0, 1000, 1080)
    PUSH = [(0, 2000, 2150), (0, 2150, 2166), (0, 2167, 2183)]
    AFTER = (0, 3000, 3090)

    def marks(self, *marks: tuple[str, float]) -> str:
        return "\n".join(f"action={codes} at={int(at * 1e6)}" for codes, at in marks)

    def test_only_frames_inside_a_mark_are_judged(self):
        text = dump(self.IDLE_HITCH, *self.PUSH, self.AFTER)
        frames, windows = motion.run_frames(text, self.marks(("route_push", 2160), ("", 2400)))
        self.assertEqual(windows, 1)
        self.assertEqual(frames, [(start, done) for _, start, done in self.PUSH])

    def test_the_frame_that_composed_the_transition_counts_when_it_ended_just_before_the_mark(self):
        frames, _ = motion.run_frames(dump(*self.PUSH), self.marks(("route_push", 2190), ("", 2400)))
        self.assertEqual(frames[0], (2000, 2150))

    def test_a_mark_still_open_at_the_end_runs_to_the_last_frame(self):
        frames, _ = motion.run_frames(dump(self.IDLE_HITCH, *self.PUSH, self.AFTER), self.marks(("route_push", 2160)))
        self.assertEqual(len(frames), 4)

    def test_overlapping_actions_are_one_window(self):
        marks = self.marks(("route_push", 2160), ("route_push+sheet", 2200), ("sheet", 2300), ("", 2400))
        self.assertEqual(motion.run_frames(dump(*self.PUSH), marks)[1], 1)

    def test_marks_of_an_earlier_run_are_dropped(self):
        stale = self.marks(("route_push", 500), ("route_push", 2160), ("", 2400))
        frames, windows = motion.run_frames(dump(self.IDLE_HITCH, *self.PUSH), stale)
        self.assertEqual((windows, len(frames)), (1, 3))

    def test_a_run_without_marks_fails(self):
        text = dump(self.IDLE_HITCH, *self.PUSH)
        lines = motion.timing_report([text], 60, {"hitches": 9, "freezes": 9}, False, [""])
        self.assertIn("no action marks", lines[1])
        self.assertEqual(lines[-1], "motion_failed no_marks")
        self.assertEqual(motion.timing_report([text], 60, None, True, [""])[-1], "motion_failed no_marks")

    def test_a_mark_that_opened_just_before_the_first_frame_of_the_run_counts(self):
        text = dump(*self.PUSH)
        marks = self.marks(("back_swipe", 1990), ("", 2400))
        self.assertEqual(motion.parse_marks(marks, 2000), [(1990, 2400)])
        self.assertEqual(motion.run_frames(text, marks)[1], 1)
        self.assertEqual(motion.parse_marks(self.marks(("back_swipe", 1900), ("", 2400)), 2000), [])

    def run_line(self, lines: list[str], number: int) -> str:
        return next(line for line in lines if line.startswith(f"  run {number}:"))

    def test_a_run_without_marks_is_reported_and_the_rest_is_judged(self):
        marked = dump(self.IDLE_HITCH, *self.PUSH, self.AFTER)
        bare = dump(self.IDLE_HITCH, self.IDLE_HITCH, *self.PUSH)
        marks = self.marks(("route_push", 2160), ("", 2400))
        lines = motion.timing_report([marked, bare, marked], 60, {"hitches": 1, "freezes": 1}, False, [marks, "", marks], phone="p")
        self.assertTrue(self.run_line(lines, 2).endswith("no action marks, left out of the median"))
        self.assertEqual(lines[-1], "motion_ok")
        self.assertIn("  as a budget line: budget p: hitches=1 freezes=1", lines)
        self.assertEqual(motion.baseline([marked, bare, marked], 60, [marks, "", marks])[0], "hitches=1 freezes=1")

    def test_no_marks_in_half_of_the_runs_still_fails(self):
        marked = dump(self.IDLE_HITCH, *self.PUSH, self.AFTER)
        marks = self.marks(("route_push", 2160), ("", 2400))
        lines = motion.timing_report([marked, marked], 60, {"hitches": 9, "freezes": 9}, False, [marks, ""])
        self.assertEqual(lines[-1], "motion_failed no_marks")
        lines = motion.timing_report([marked, marked, marked], 60, {"hitches": 9, "freezes": 9}, False, [marks, "", ""])
        self.assertEqual(lines[-1], "motion_failed no_marks")
        lines = motion.timing_report([marked, marked], 60, {"hitches": 9, "freezes": 9}, False, ["", ""])
        self.assertEqual(lines[-1], "motion_failed no_marks")
        self.assertTrue(self.run_line(lines, 2).endswith("no action marks"))

    def test_a_mark_that_never_closes_is_judged_up_to_a_second_after_the_last_release(self):
        tail = (0, 5000, 5090)
        text = dump(*self.PUSH, tail)
        marks = "touch=down at=2100000000\ntouch=up at=2200000000\n" + self.marks(("route_push", 2160))
        lines = motion.timing_report([text], 60, {"hitches": 9, "freezes": 9}, False, [marks])
        self.assertIn("    mark 1 never closed: judged up to 1000 ms after the last release", lines)
        self.assertIn("frames 3,", self.run_line(lines, 1))

    def test_a_mark_that_never_closes_without_a_release_runs_to_the_last_frame(self):
        text = dump(*self.PUSH, (0, 5000, 5090))
        lines = motion.timing_report([text], 60, {"hitches": 9, "freezes": 9}, False, [self.marks(("route_push", 2160))])
        self.assertIn("frames 4,", self.run_line(lines, 1))
        self.assertFalse(any("never closed" in line for line in lines))

    def test_progress_lines_do_not_open_mark_windows(self):
        marks = self.marks(("route_push", 2160), ("", 2400)) + "\nsample action=route_push at=2900000000 value=1.0 target=1.0"
        self.assertEqual(motion.parse_marks(marks, 0), [(2160, 2400)])

    def test_the_budget_is_spent_inside_the_marks(self):
        text = dump(self.IDLE_HITCH, *self.PUSH, self.AFTER)
        marks = self.marks(("route_push", 2160), ("", 2400))
        self.assertEqual(motion.timing_report([text], 60, {"hitches": 1, "freezes": 1}, False, [marks])[-1], "motion_ok")
        self.assertEqual(motion.timing_report([text], 60, {"hitches": 1, "freezes": 1})[-1], "motion_failed hitches=3>1")
        self.assertEqual(motion.baseline([text], 60, [marks])[0], "hitches=1 freezes=1")

    def test_slow_frames_are_placed_after_the_open_of_their_mark(self):
        text = dump(self.IDLE_HITCH, *self.PUSH, (0, 3010, 3070), self.AFTER)
        marks = self.marks(("route_push", 2160), ("", 2400), ("sheet", 2990), ("", 3200))
        lines = motion.timing_report([text], 60, None, False, [marks])
        self.assertIn("    slow frames: freeze 150 ms at mark 1 -160 ms, hitch 90 ms at mark 2 +10 ms, hitch 60 ms at mark 2 +20 ms", lines)

    def test_a_slow_frame_names_its_main_thread_and_render_thread_time(self):
        header = "Flags,IntendedVsync,Vsync,HandleInputStart,SyncQueued,SyncStart,SwapBuffers,FrameCompleted,"
        ns = lambda ms: str(int(ms * 1e6))
        row = ",".join(["0", ns(1000), ns(1000), ns(1001), ns(1003), ns(1003), ns(1024), ns(1060)]) + ","
        text = "\n".join(["---PROFILEDATA---", header, row, "---PROFILEDATA---"])
        self.assertIn("    slow frames: hitch 60 ms at run +0 ms (ui 2 rt 21)", motion.timing_report([text], 60, None))

    def test_a_run_without_marks_places_slow_frames_after_its_first_frame(self):
        lines = motion.timing_report([dump(self.IDLE_HITCH, *self.PUSH)], 60, None)
        self.assertIn("    slow frames: hitch 80 ms at run +0 ms, freeze 150 ms at run +1000 ms", lines)

    def test_the_report_carries_the_budget_line_of_its_own_runs(self):
        text = dump(self.IDLE_HITCH, *self.PUSH, self.AFTER)
        marks = self.marks(("route_push", 2160), ("", 2400))
        lines = motion.timing_report([text, text, text], 60, None, False, [marks] * 3, phone="pixel-6-pro")
        self.assertIn(f"  as a budget line: budget pixel-6-pro: {motion.baseline([text] * 3, 60, [marks] * 3)[0]}", lines)
        self.assertIn("  as a budget line: budget pixel-6-pro: hitches=1 freezes=1", lines)

    EARLY_MARKS = ("route_push", 2160), ("", 2400), ("sheet", 2990), ("", 3300)

    def early_lines(self, *frames):
        text = dump(self.IDLE_HITCH, *self.PUSH, (0, 2995, 3009), *frames, (0, 3200, 3216))
        return motion.timing_report([text], 60, {"hitches": 9, "freezes": 9, "early": 0}, False, [self.marks(*self.EARLY_MARKS)])

    def test_a_hitch_in_the_first_50_ms_of_the_last_mark_spends_the_early_budget(self):
        self.assertEqual(self.early_lines((0, 3010, 3070))[-1], "motion_failed early=1>0")

    def test_a_freeze_straddling_the_open_of_the_last_mark_spends_the_early_budget(self):
        self.assertEqual(self.early_lines((0, 2950, 3100))[-1], "motion_failed early=1>0")

    def test_a_hitch_after_the_first_50_ms_of_the_last_mark_is_not_early(self):
        self.assertEqual(self.early_lines((0, 3045, 3105))[-1], "motion_ok")

    def test_a_hitch_in_an_earlier_mark_is_not_early(self):
        self.assertEqual(self.early_lines()[-1], "motion_ok")


class TapStartTest(unittest.TestCase):
    STALL = [(0, 2000, 2115), (0, 2017, 2130)]
    SLIDE = [(0, 2133, 2160), (0, 2150, 2177), (0, 2167, 2194)]
    MARKS = "action=route_push at=2120000000\naction= at=2400000000"
    TAP = "touch=down at=1900000000\ntouch=up at=1990000000\n"

    def test_the_composing_frame_and_the_frames_queued_behind_it_are_start_latency(self):
        moving, latency = motion.tap_start(dump(*self.STALL, *self.SLIDE), self.MARKS)
        self.assertEqual(moving, [(start, done) for _, start, done in self.SLIDE])
        self.assertEqual(latency, 130)

    IDLE = [(0, 2955, 2966), (0, 2965, 2980)]
    COMPOSE = [(0, 3002, 3012)]
    FOLLOW = [(0, 3012, 3030), (0, 3029, 3045)]
    LATE_MARKS = "action=card_toggle at=3014000000\naction= at=3300000000"

    def test_idle_frames_before_the_up_are_not_the_response(self):
        text = dump(*self.IDLE, *self.COMPOSE, *self.FOLLOW)
        marks = "touch=down at=2990000000\ntouch=up at=3000000000\n" + self.LATE_MARKS
        moving, latency = motion.tap_start(text, marks)
        self.assertEqual(latency, 12)
        self.assertEqual(moving, [(3012, 3030), (3029, 3045)])

    def test_a_tap_that_opens_two_windows_measures_each_from_its_own_up(self):
        text = dump(*self.IDLE, *self.COMPOSE, *self.FOLLOW, (0, 4002, 4030), (0, 4030, 4047))
        marks = ("touch=up at=3000000000\n" + self.LATE_MARKS
                 + "\ntouch=up at=4000000000\naction=card_toggle at=4010000000\naction= at=4300000000")
        self.assertEqual(motion.tap_start(text, marks)[1], 30)

    def test_a_flow_without_touches_measures_from_the_first_frame_of_the_window(self):
        text = dump(*self.IDLE, *self.COMPOSE, *self.FOLLOW)
        moving, latency = motion.tap_start(text, self.LATE_MARKS)
        self.assertEqual(latency, 25)
        self.assertEqual(moving, [(3002, 3012), (3012, 3030), (3029, 3045)])

    RESPONSE = [(0, 3002, 3060)]
    RESPONSE_MOVE = [(0, 3060, 3077), (0, 3077, 3094)]
    UP = "touch=down at=2990000000\ntouch=up at=3000000000\n"

    def test_the_slow_response_frame_to_the_up_is_not_a_hitch_and_an_idle_frame_before_it_does_not_move_the_cut(self):
        text = dump(*self.IDLE, *self.RESPONSE, *self.RESPONSE_MOVE)
        lines = motion.timing_report([text], 60, ZERO, False, [self.UP + self.LATE_MARKS])
        self.assertEqual(lines[-1], "motion_ok")

    def test_a_hitch_after_the_response_frame_still_counts(self):
        text = dump(*self.IDLE, *self.RESPONSE, *self.RESPONSE_MOVE, (0, 3094, 3160))
        lines = motion.timing_report([text], 60, ZERO, False, [self.UP + self.LATE_MARKS])
        self.assertEqual(lines[-1], "motion_failed hitches=1>0")

    def test_a_window_opened_by_a_tap_keeps_its_composing_frames_out_of_hitches(self):
        text = dump(*self.STALL, *self.SLIDE)
        self.assertEqual(motion.timing_report([text], 60, ZERO, False, [self.MARKS])[-1], "motion_failed hitches=2>0 freezes=2>0")
        self.assertEqual(motion.timing_report([text], 60, ZERO, False, [self.TAP + self.MARKS])[-1], "motion_ok")

    def test_a_swipe_that_ends_before_the_window_is_not_a_tap(self):
        swipe = "touch=down at=1700000000\ntouch=slop at=1720000000\ntouch=up at=1990000000\n"
        text = dump(*self.STALL, *self.SLIDE)
        self.assertEqual(motion.timing_report([text], 60, ZERO, False, [swipe + self.MARKS])[-1], "motion_failed hitches=2>0 freezes=2>0")

    def timing_cli(self, phone: str, *extra: str) -> str:
        flow = "steps: Settings\nbudget redmi-note-12: hitches=8 freezes=0 start=91\n"
        with tempfile.TemporaryDirectory() as folder:
            run = Path(folder, "run-1")
            run.mkdir()
            (run / "framestats.txt").write_text(dump(*self.STALL, *self.SLIDE))
            (run / motion.MARKS_FILE).write_text(self.MARKS)
            Path(folder, "flow").write_text(flow)
            argv = ["motion.py", "timing", str(run / "framestats.txt"), "--hz", "60", "--marks", "--flow", f"{folder}/flow", "--phone", phone, *extra]
            with mock.patch.object(sys, "argv", argv), contextlib.redirect_stdout(io.StringIO()) as out:
                motion.main()
        return out.getvalue()

    def test_the_baseline_of_a_flow_with_a_start_budget_has_start_on_every_phone(self):
        self.assertEqual(self.timing_cli("redmi-note-12", "--baseline").splitlines()[-1], "budget redmi-note-12: hitches=0 freezes=0 start=130")
        self.assertEqual(self.timing_cli("pixel-6-pro", "--baseline").splitlines()[-1], "budget pixel-6-pro: hitches=0 freezes=0 start=130")

    def test_the_baseline_prints_each_run_before_the_budget_line(self):
        lines = self.timing_cli("pixel-6-pro", "--baseline").splitlines()
        self.assertEqual(len(lines), 2)
        self.assertTrue(lines[0].startswith("run 1: frames "))
        self.assertIn("start 130 ms", lines[0])

    def test_a_baseline_run_without_marks_is_listed_and_left_out(self):
        marked = dump(*self.STALL, *self.SLIDE)
        rows = motion.baseline([marked, marked, dump(*self.SLIDE)], 60, [self.MARKS, self.MARKS, ""], True)
        self.assertEqual(len(rows), 4)
        self.assertTrue(rows[3].endswith("no action marks, left out of the median"))
        self.assertFalse(rows[1].endswith("left out of the median"))

    def test_a_phone_without_a_budget_line_reports_the_start_of_a_tapped_flow(self):
        report = self.timing_cli("pixel-6-pro")
        self.assertIn("hitches 0, freezes 0", report)
        self.assertIn("start 130 ms", report)

    def test_a_stall_in_motion_still_counts(self):
        text = dump(*self.STALL, *self.SLIDE, (0, 2184, 2300))
        self.assertEqual(motion.timing_report([text], 60, ZERO, False, [self.TAP + self.MARKS])[-1], "motion_failed hitches=1>0 freezes=1>0")


class JudgeOnlyTest(unittest.TestCase):
    PANEL = [(0, 2000, 2060), (0, 2060, 2077)]
    SWITCH = [(0, 4000, 4017), (0, 4017, 4034), (0, 4034, 4051)]
    MARKS = ("action=room_panel at=2010000000\naction= at=2300000000\n"
             "action=room_switch at=4005000000\naction=room_switch+room_panel at=4010000000\naction= at=4600000000")
    FLOW = "judge: room_switch\nsteps: Weekend | Friends\n"

    def test_only_the_named_action_is_judged(self):
        text = dump(*self.PANEL, *self.SWITCH)
        self.assertEqual(motion.timing_report([text], 60, ZERO, False, [self.MARKS])[-1], "motion_failed hitches=1>0")
        lines = motion.timing_report([text], 60, ZERO, False, [self.MARKS], only="room_switch")
        self.assertEqual(lines[-1], "motion_ok")
        self.assertIn("inside 1 action marks", lines[1])

    def test_a_hitch_inside_the_named_action_still_counts(self):
        text = dump(*self.PANEL, (0, 4000, 4070), (0, 4070, 4087))
        self.assertEqual(motion.timing_report([text], 60, ZERO, False, [self.MARKS], only="room_switch")[-1], "motion_failed hitches=1>0")

    def test_a_run_without_the_named_action_has_no_marks(self):
        text = dump(*self.PANEL)
        marks = "action=room_panel at=2010000000\naction= at=2300000000"
        self.assertIn("no_marks", motion.timing_report([text], 60, ZERO, False, [marks], only="room_switch")[-1])

    def test_the_flow_key_judge_reaches_the_report(self):
        with tempfile.TemporaryDirectory() as folder:
            run = Path(folder, "run-1")
            run.mkdir()
            (run / "framestats.txt").write_text(dump(*self.PANEL, *self.SWITCH))
            (run / motion.MARKS_FILE).write_text(self.MARKS)
            Path(folder, "flow").write_text(self.FLOW + "budget p: hitches=0 freezes=0\n")
            argv = ["motion.py", "timing", str(run / "framestats.txt"), "--hz", "60", "--marks", "--flow", f"{folder}/flow", "--phone", "p"]
            with mock.patch.object(sys, "argv", argv), contextlib.redirect_stdout(io.StringIO()) as out:
                motion.main()
        self.assertEqual(out.getvalue().splitlines()[-1], "motion_ok")

    def test_the_room_pick_photo_flow_judges_only_the_pick(self):
        self.assertEqual(flow_field("room-pick-photo", "judge"), "room_switch")


def windows_dump(**windows: list[tuple[float, float]]) -> str:
    """Frames as (vsync ms, completed ms) per window in one framestats dump."""
    lines = []
    for name, frames in windows.items():
        rows = [f"0,1,{int(at * 1e6)},{int(at * 1e6)},{int((at + 33) * 1e6)},{int(done * 1e6)}," for at, done in frames]
        lines += [f"Window: {name}", "---PROFILEDATA---", HEADER, *rows, "---PROFILEDATA---"]
    return "\n".join(lines)


def at(k: int) -> float:
    return 1000 + k * PERIOD


def drawn(*ks: int) -> list[tuple[float, float]]:
    return [(at(k), at(k) + 10) for k in ks]


def motion_log(*samples: tuple[int, float], target: float = 1.0, touches: tuple[tuple[str, float], ...] = ()) -> str:
    lines = [f"touch={kind} at={int(t * 1e6)}" for kind, t in touches] + ["action=route_push at=1000000000"]
    lines.append(f"episode action=route_push samples={len(samples)} overflow=0")
    lines += [f"sample action=route_push at={int(at(k) * 1e6)} value={value} target={target}" for k, value in samples]
    return "\n".join(lines + ["action= at=2500000000"])


class ProgressTest(unittest.TestCase):
    def drops(self, frames: str, log: str) -> float:
        return motion.judge_run(frames, log, PERIOD, False).timing.drops

    def test_a_held_finger_and_a_mark_tail_give_no_drops(self):
        frames = windows_dump(main=drawn(0, 1, 2, 3, 31, 32, 33))
        log = motion_log((0, 0.0), (1, 0.1), (2, 0.2), (3, 0.3), (4, 0.3), (31, 0.35), (32, 0.4), (33, 0.45), (34, 0.45))
        self.assertEqual(self.drops(frames, log), 0)

    def test_one_missing_period_between_two_progress_changes_is_one_drop(self):
        frames = windows_dump(main=drawn(0, 1, 3, 4))
        self.assertEqual(self.drops(frames, motion_log((0, 0.0), (1, 0.1), (3, 0.3), (4, 0.4), (5, 0.4))), 1)

    def test_a_drop_is_placed_after_the_open_of_its_mark_by_the_frame_before_it(self):
        frames = windows_dump(main=drawn(0, 1, 3, 4))
        run = motion.judge_run(frames, motion_log((0, 0.0), (1, 0.1), (3, 0.3), (4, 0.4), (5, 0.4)), PERIOD, False)
        self.assertEqual(run.slow, [f"drop 1 at mark 1 {at(1) + 10 - 1000:+.0f} ms"])

    def test_a_popup_does_not_fill_a_gap_of_the_window_under_it(self):
        frames = windows_dump(main=drawn(0, 1, 4, 5), popup=drawn(2, 3))
        run = motion.judge_run(frames, motion_log((0, 0.0), (1, 0.1), (4, 0.4), (5, 0.5)), PERIOD, False)
        self.assertEqual(run.timing.drops, 2)
        self.assertEqual(run.timing.dropped, 2)
        self.assertEqual(motion.timing(motion.parse_framestats(frames), PERIOD).dropped, 0)

    def test_start_counts_from_the_touch_before_the_first_frame_of_the_mark(self):
        frames = windows_dump(main=drawn(0, 1, 2))
        log = motion_log((0, 0.0), (1, 0.1), (2, 0.2), touches=(("down", 810), ("up", 900)))
        self.assertEqual(round(motion.judge_run(frames, log, PERIOD, False).timing.start), round(at(1) + 10 - 900))

    def test_start_ends_at_the_frame_that_drew_the_first_moved_pose_not_at_an_earlier_one_completing_after_the_up(self):
        period = 1000 / 120
        frames = windows_dump(main=[(994.3, 1005.5), (1002.6, 1021.2), (1010.9, 1025.0), (1019.2, 1037.4)])
        samples = [(1004.0, 0.0), (1004.0, 0.0115), (1010.9, 0.0369), (1019.2, 0.0783)]
        log = "\n".join(
            [f"touch=down at={int(1000 * 1e6)}", f"touch=up at={int(1000 * 1e6)}", f"action=route_push at={int(1006 * 1e6)}",
             "episode action=route_push samples=4 overflow=0"]
            + [f"sample action=route_push at={int(t * 1e6)} value={v} target=1.0" for t, v in samples]
            + [f"action= at={int(1100 * 1e6)}"]
        )
        self.assertEqual(round(motion.judge_run(frames, log, period, False).timing.start), 21)

    def test_follow_counts_from_the_move_past_the_slop_and_rest_from_the_release(self):
        frames = windows_dump(main=drawn(0, 1, 2, 3, 4))
        log = motion_log((0, 0.0), (1, 0.1), (2, 0.2), (3, 0.3), (4, 0.4), touches=(("down", 950), ("slop", 990), ("up", 1040)))
        timing = motion.judge_run(frames, log, PERIOD, False).timing
        self.assertEqual(round(timing.follow), round(at(1) + 10 - 990))
        self.assertEqual(round(timing.rest), round(at(4) + 10 - 1040))
        self.assertTrue(math.isnan(timing.start))

    def test_a_run_whose_actions_have_no_reader_says_so(self):
        lines = motion.timing_report([windows_dump(main=drawn(0, 1))], 60, None, False, ["action=route_push at=1000000000\naction= at=2500000000"])
        self.assertIn("    no progress log: the marked actions have no progress reader", lines)


class TimedActionStartTest(unittest.TestCase):
    TOGGLE = [(0, 2990.0, 2994.0), (0, 2998.3, 3004.5), (0, 3006.5, 3017.0), (0, 3014.8, 3019.4), (0, 3023.1, 3029.8)]
    TAP = "touch=down at=2910000000\ntouch=up at=3000000000\n"
    TOGGLE_MARK = "action=card_toggle at=3012400000\naction= at=3500000000\n"
    SETUP_EPISODE = "\n".join(
        ["action=room_switch at=2992000000", "episode action=room_switch samples=3 overflow=0"]
        + [f"sample action=room_switch at={int(t * 1e6)} value={v} target=-1.0" for t, v in ((2995.0, 0.0), (3003.3, -0.1), (3011.6, -0.2))]
        + ["action= at=3005000000\n"]
    )

    def test_a_tap_starts_at_the_frame_that_consumed_the_up_not_at_one_intended_before_it_completing_after(self):
        marks = self.TAP + self.TOGGLE_MARK
        self.assertEqual(motion.tap_start(dump(*self.TOGGLE), marks, "card_toggle")[1], 17)
        self.assertEqual(round(motion.judge_run(dump(*self.TOGGLE), marks, PERIOD, True, only="card_toggle").timing.start), 17)

    def test_the_frames_judged_after_a_tap_begin_at_the_frame_that_consumed_the_up(self):
        moving, _ = motion.tap_start(dump(*self.TOGGLE), self.TAP + self.TOGGLE_MARK, "card_toggle")
        self.assertEqual(moving, [(3023.1, 3029.8)])

    def test_an_episode_left_by_a_setup_step_does_not_stand_for_the_flows_own_action(self):
        marks = self.SETUP_EPISODE + self.TAP + self.TOGGLE_MARK
        lines = motion.timing_report([dump(*self.TOGGLE)], 120, ZERO, False, [marks], only="card_toggle")
        self.assertIn("    error: the timed steps produced no progress episode of card_toggle, the log holds room_switch", lines)
        self.assertEqual(lines[-1], "motion_failed no_episode")

    def test_the_other_actions_episode_gives_no_start(self):
        marks = self.SETUP_EPISODE + self.TAP + self.TOGGLE_MARK
        run = motion.judge_run(dump(*self.TOGGLE), marks, PERIOD, True, only="card_toggle")
        self.assertTrue(math.isnan(run.timing.start))
        self.assertTrue(run.error)

    def test_a_flow_without_a_judged_action_ignores_an_episode_whose_mark_ran_outside_the_timed_spans(self):
        marks = self.SETUP_EPISODE + self.TAP + self.TOGGLE_MARK
        episode = motion.parse_log(marks, 2990.0).episodes[0]
        log = motion.parse_log(marks, 2990.0)
        self.assertFalse(motion.timed_episode(episode, log, [(3012.4, 3500.0)], None))

    def test_a_flow_without_progress_episodes_still_measures_the_tap(self):
        lines = motion.timing_report([dump(*self.TOGGLE)], 120, ZERO, False, [self.TAP + self.TOGGLE_MARK], True, only="card_toggle")
        self.assertEqual(lines[-1], "motion_ok")
        self.assertIn("start 17 ms", lines[1])

    def test_the_card_toggle_flow_judges_its_own_action(self):
        self.assertEqual(flow_field("card-toggle", "judge"), "card_toggle")


class InterruptTest(unittest.TestCase):
    def verdict(self, *samples: tuple[int, float, float], down: float, marks: tuple[int, int] | None = None) -> str | None:
        lines = [f"touch=down at={int(down * 1e6)}", "episode action=shared_swipe samples=0 overflow=0"]
        lines += [f"sample action=shared_swipe at={int(at(k) * 1e6)} value={value} target={target}" for k, value, target in samples]
        if marks:
            lines += [f"action=shared_swipe at={int(at(marks[0]) * 1e6)}", f"action= at={int(at(marks[1]) * 1e6)}"]
        return motion.interrupt(motion.parse_log("\n".join(lines), 0), PERIOD)[0]

    def test_a_touch_inside_the_mark_after_the_progress_stopped_changing_had_no_effect(self):
        self.assertEqual(self.verdict((0, 0.0, 0.0), down=at(10), marks=(0, 30)), "interrupt_no_effect")
        self.assertEqual(self.verdict((0, 0.0, 0.0), down=at(40), marks=(0, 30)), "interrupt_missed")

    def test_a_second_input_that_had_no_effect_fails(self):
        self.assertEqual(self.verdict(*[(k, k / 10, 1.0) for k in range(10)], down=at(4) + 3), "interrupt_no_effect")

    def test_progress_that_jumps_after_the_input_fails(self):
        samples = [(0, 0.0, 1.0), (1, 0.1, 1.0), (2, 0.2, 1.0), (3, 0.3, 1.0), (4, 0.9, 0.0), (5, 0.85, 0.0), (6, 0.8, 0.0)]
        self.assertEqual(self.verdict(*samples, down=at(3) + 3), "interrupt_jump")

    def test_a_caught_move_that_turns_smoothly_passes(self):
        samples = [(0, 0.0, 1.0), (1, 0.1, 1.0), (2, 0.2, 1.0), (3, 0.3, 1.0), (4, 0.35, 0.0), (5, 0.36, 0.0), (6, 0.33, 0.0)]
        self.assertIsNone(self.verdict(*samples, down=at(3) + 3))

    def test_a_touch_after_the_action_ended_is_missed(self):
        self.assertEqual(self.verdict(*[(k, k / 10, 1.0) for k in range(5)], down=at(20)), "interrupt_missed")


class ChaosTest(unittest.TestCase):
    BOX = (100, 400, 1300, 2600)

    def lines(self, seed: int) -> list[list[str]]:
        return [line.split() for line in motion.plan([f"chaos:{seed},60,{','.join(map(str, self.BOX))}"])]

    def landing(self, *samples: tuple[int, float, float], ups: tuple[float, ...] = (at(2) - 3,), downs: tuple[float, ...] = ()) -> tuple[int, list[str]]:
        touches = sorted([("up", t) for t in ups] + [("down", t) for t in downs], key=lambda touch: touch[1])
        lines = [f"touch={kind} at={int(t * 1e6)}" for kind, t in touches] + ["episode action=room_switch samples=0 overflow=0"]
        lines += [f"sample action=room_switch at={int(at(k) * 1e6)} value={value} target={target}" for k, value, target in samples]
        return motion.chaos_landing(motion.parse_log("\n".join(lines), 0))

    def test_one_seed_plays_one_plan(self):
        self.assertEqual(self.lines(7), self.lines(7))
        self.assertNotEqual(self.lines(7), self.lines(8))

    def test_every_point_lies_inside_the_box_and_the_plan_runs_forward_in_whole_touches(self):
        x1, y1, x2, y2 = self.BOX
        lines = self.lines(20261117)
        self.assertTrue(all(x1 <= int(x) <= x2 and y1 <= int(y) <= y2 for _, _, x, y in lines))
        self.assertEqual([int(t) for t, *_ in lines], sorted(int(t) for t, *_ in lines))
        actions = [action for _, action, *_ in lines]
        self.assertEqual((actions.count("down"), actions.count("up")), (60, 60))
        self.assertEqual("".join(a[0] for a in actions if a != "move"), "du" * 60)

    def test_the_plan_has_taps_reversals_and_gaps_short_enough_to_catch_a_running_move(self):
        lines = self.lines(20261117)
        downs = [int(t) for t, action, *_ in lines if action == "down"]
        ups = [int(t) for t, action, *_ in lines if action == "up"]
        gaps = [down - up for up, down in zip(ups, downs[1:])]
        self.assertTrue(all(0 <= gap <= motion.CHAOS_MAX_GAP_MS for gap in gaps))
        self.assertTrue(any(gap < 200 for gap in gaps))
        self.assertTrue(any(up - down <= motion.CHAOS_MAX_TAP_MS for down, up in zip(downs, ups)))

    def test_a_release_heading_past_the_room_beside_it_is_off(self):
        judged, off = self.landing((1, 0.4, 0.0), (2, 0.4, -1.0), (3, 0.3, -1.0))
        self.assertEqual(judged, 1)
        self.assertEqual(len(off), 1)

    def test_a_release_heading_for_either_room_beside_it_is_clean(self):
        for target in (0.0, 1.0):
            self.assertEqual(self.landing((2, -0.6 if target == 0 else 0.6, target), (3, 0.5, target)), (1, []))
        self.assertEqual(self.landing((2, 1.0, 1.0)), (1, []))

    def test_an_up_with_no_sample_before_the_next_down_is_not_judged(self):
        self.assertEqual(self.landing((5, 0.4, -1.0), downs=(at(4),)), (0, []))

    def test_the_report_counts_the_off_landings_and_fails_the_flow(self):
        log = "\n".join(["action=room_switch at=1000000000", f"touch=up at={int((at(1) - 3) * 1e6)}",
                         "episode action=room_switch samples=2 overflow=0",
                         f"sample action=room_switch at={int(at(1) * 1e6)} value=0.4 target=-1.0",
                         f"sample action=room_switch at={int(at(2) * 1e6)} value=0.3 target=-1.0", "action= at=2500000000"])
        lines = motion.timing_report([windows_dump(main=drawn(0, 1, 2))], 60, None, False, [log], chaos=True)
        self.assertIn("  chaos_landing=1", lines)
        self.assertEqual(lines[-1], "motion_failed chaos_landing=1")
        clean = motion.timing_report([windows_dump(main=drawn(0, 1, 2))], 60, None, False, [log.replace("target=-1.0", "target=0.0")], chaos=True)
        self.assertIn("  chaos_landing=0", clean)
        self.assertEqual(clean[-1], "motion_ok")


class PlanTest(unittest.TestCase):
    def test_a_tap_holds_for_90_ms(self):
        self.assertEqual(motion.plan(["tap:10,20"]), ["0 down 10 20", "90 up 10 20"])

    def test_a_long_drag_holds_still_at_its_start_then_drags(self):
        lines = [line.split() for line in motion.plan(["longdrag:10,500,0,-400,700,200"])]
        self.assertEqual(lines[0], ["0", "down", "10", "500"])
        self.assertEqual(lines[1][:2], ["704", "move"])
        self.assertEqual(lines[-1], ["960", "up", "10", "100"])

    def test_then_starts_the_next_input_after_the_previous_up(self):
        lines = motion.plan(["flick:0,0,0,400,200", "then:150", "tap:5,6"])
        self.assertEqual(lines[-2:], ["350 down 5 6", "440 up 5 6"])

    def test_a_flick_and_a_drag_slow_before_lift_off_and_reach_their_end(self):
        for kind, lift in (("flick", 0.4), ("drag", 0.1)):
            moves = [int(line.split()[3]) for line in motion.plan([f"{kind}:0,0,0,800,400"]) if " move " in line]
            steps = [b - a for a, b in zip(moves, moves[1:])]
            self.assertEqual(moves[-1], 800)
            self.assertLess(steps[-1], steps[0] * (1 - lift))

    def test_a_swipe_moves_every_4_ms_at_constant_speed_to_its_end_and_lifts_there_on_time(self):
        lines = [line.split() for line in motion.plan(["swipe:540,468,540,1217,300"])]
        moves = [(int(at), int(y)) for at, action, _, y in lines if action == "move"]
        self.assertEqual(lines[0], ["0", "down", "540", "468"])
        self.assertEqual(lines[-1], ["300", "up", "540", "1217"])
        self.assertEqual(len(moves), 75)
        self.assertEqual({b[0] - a[0] for a, b in zip(moves, moves[1:])}, {4})
        self.assertLessEqual(max(abs((b[1] - a[1]) - 749 / 75) for a, b in zip(moves, moves[1:])), 1)
        self.assertEqual(moves[-1], (300, 1217))

    def test_a_pinch_lands_two_fingers_spreads_them_about_their_middle_and_lifts_the_second_first(self):
        lines = [line.split() for line in motion.plan(["pinch:400,1000,600,1000,200,3", "then:100", "tap:5,6"])]
        self.assertEqual(lines[0], ["0", "down", "400", "1000"])
        self.assertEqual(lines[1], ["16", "down2", "400", "1000", "600", "1000"])
        moves = [line for line in lines if line[1] == "move"]
        self.assertTrue(all(len(line) == 6 and int(line[2]) + int(line[4]) == 1000 for line in moves))
        self.assertEqual(moves[-1], ["216", "move", "200", "1000", "800", "1000"])
        self.assertEqual(lines[len(moves) + 2:len(moves) + 4], [["276", "up2", "200", "1000", "800", "1000"], ["292", "up", "200", "1000"]])
        self.assertEqual(lines[-2], ["392", "down", "5", "6"])

    def test_a_pinch_under_1_brings_the_fingers_together(self):
        self.assertEqual(motion.plan(["pinch:0,0,1000,0,100,0.5"])[-1], "192 up 250 0")

    def test_a_swipe_without_a_time_takes_the_300_ms_of_input_swipe(self):
        self.assertEqual(motion.plan(["swipe:0,0,0,100"])[-1], "300 up 0 100")

    def test_flicks_and_drags_move_every_4_ms_too(self):
        for kind in ("flick", "drag"):
            ats = [int(line.split()[0]) for line in motion.plan([f"{kind}:0,0,0,800,400"]) if " move " in line]
            self.assertEqual({b - a for a, b in zip(ats, ats[1:])}, {4})


class SwipeStepTest(unittest.TestCase):
    def test_a_swipe_step_plays_through_the_injector_not_input_swipe(self):
        stubs = ('adb() { echo "adb $*"; }\nplay_touch_plan() { echo "plan $*"; }\nstep_pause() { :; }\n'
                 'require_app_screen() { :; }\nRECORD_LEAVES_APP=""\n')
        done = bash(stubs + shell_functions("record_steps") + "record_steps swipe:540,468,540,1217,300 wait:0\n")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(done.stdout.strip(), "plan swipe:540,468,540,1217,300")


PANEL = (WIDTH * 4, HEIGHT * 4)
BUTTON = (240, 1120, 480, 1280)
CLOCK = (80, 160, 400, 240)


def press_clip(press_at: int, answer_at: int | None, noise: float = 0.0, ripple: bool = False) -> np.ndarray:
    """A still screen with a button; a touch dot shows on the button at press_at, the recording dot left of the clock
    at answer_at. With noise the screen trembles everywhere (a live camera behind the controls), with ripple the
    button keeps changing after the press."""
    rng = np.random.default_rng(3)
    frames = np.repeat(picture(4)[None], 40, axis=0)
    frames += rng.normal(0, noise, frames.shape).astype(np.float32)
    bx1, by1, bx2, by2 = (v // 4 for v in BUTTON)
    for index in range(press_at, len(frames)):
        frames[index, by1 + 10:by1 + 20, bx1 + 25:bx1 + 35] = 255
        if ripple:
            frames[index, by1:by2, bx1:bx2] += 3 * (index - press_at)
    if answer_at is not None:
        frames[answer_at:, 45:55, 22:32] = 250
    return frames


def press_times(frames: np.ndarray) -> np.ndarray:
    return np.arange(len(frames)) * FRAME


class PressResponseTest(unittest.TestCase):
    def masks(self, ui: tuple | None):
        shape = (HEIGHT, WIDTH)
        return motion.box_mask(shape, BUTTON, PANEL), motion.box_mask(shape, ui, PANEL) if ui else np.ones(shape, bool)

    def test_the_delay_runs_from_the_touch_frame_to_the_first_answering_frame(self):
        frames = press_clip(press_at=10, answer_at=17)
        at, delay = motion.press_response(frames, press_times(frames), *self.masks(CLOCK))
        self.assertAlmostEqual(at, 10 * FRAME)
        self.assertAlmostEqual(delay, 7 * FRAME)

    def test_an_answer_in_the_touch_frame_is_no_delay(self):
        frames = press_clip(press_at=10, answer_at=10)
        _, delay = motion.press_response(frames, press_times(frames), *self.masks(None))
        self.assertAlmostEqual(delay, 0)

    def test_the_pressed_element_changing_is_not_the_answer(self):
        frames = press_clip(press_at=10, answer_at=None, ripple=True)
        at, delay = motion.press_response(frames, press_times(frames), *self.masks(None))
        self.assertAlmostEqual(at, 10 * FRAME)
        self.assertIsNone(delay)

    def test_a_trembling_screen_before_the_press_does_not_answer_it(self):
        frames = press_clip(press_at=10, answer_at=20, noise=1.5)
        _, delay = motion.press_response(frames, press_times(frames), *self.masks(CLOCK))
        self.assertAlmostEqual(delay, 10 * FRAME)

    def test_no_touch_is_no_press(self):
        frames = np.repeat(picture(4)[None], 20, axis=0)
        self.assertEqual(motion.press_response(frames, press_times(frames), *self.masks(None)), (None, None))


class VideoVerdictTest(unittest.TestCase):
    def test_findings_fail_unless_ignored_and_a_still_video_is_no_motion(self):
        found = [motion.Finding("transition", 0, 1), motion.Finding("jump", 0.2, 0.3)]
        self.assertEqual(motion.video_reasons(found, set()), ["finding_jump"])
        self.assertEqual(motion.video_reasons(found, {"jump"}), [])
        self.assertEqual(motion.video_reasons([], set()), ["no_motion"])

    def test_a_gap_seen_under_the_recorder_does_not_fail(self):
        found = [motion.Finding("transition", 0, 1), motion.Finding("gap", 0.2, 0.3)]
        self.assertEqual(motion.video_reasons(found, set()), [])


VIDEO_CLOCK = motion.VideoClock(start_ms=100_000.0, uptime_offset_ms=500.0)
EXPECT_SLOT = "placeholder media_flight#1 0..250 ms x 0.15..0.97 y 0.25..0.70: the photo grows over its emptied slot"
SLOT = (0.4, 0.8, 0.3, 0.6)


def found_at(kind: str, start_ms: float, end_ms: float, box: tuple | None = None) -> motion.Finding:
    return motion.Finding(kind, start_ms / 1000, end_ms / 1000, box=box)


def marks_at(*events: tuple[str, float]) -> str:
    """`action=` lines at video times in ms, on the uptime clock of VIDEO_CLOCK."""
    return "".join(f"action={codes} at={round(VIDEO_CLOCK.uptime(ms / 1000) * 1e6)}\n" for codes, ms in events)


MEDIA_FLIGHT_TWICE = marks_at(("scroll+media_flight", 2000), ("scroll", 2460), ("", 2480), ("media_flight", 8000), ("", 8460))


def verdict(found: list[motion.Finding], lines: str = EXPECT_SLOT, marks: str = MEDIA_FLIGHT_TWICE, ignore: set[str] = frozenset(),
            ime: list | None = None, back: list | None = None, tolerance: motion.Tolerance = motion.NO_TOLERANCE) -> tuple[list[str], list[str]]:
    expectations = motion.parse_expectations("".join(f"expect: {line}\n" for line in lines.split("\n") if line))
    expected = [(e, motion.expectation_spans(e, marks, VIDEO_CLOCK)) for e in expectations]
    report, excused = motion.video_verdict(found, set(ignore), expected, ime or [], back or [], tolerance)
    return report, motion.video_reasons([motion.Finding("transition", 0, 9)] + found, set(ignore), excused)


class ExpectationTest(unittest.TestCase):
    def test_a_line_names_kind_mark_occurrence_window_region_and_reason(self):
        (one,) = motion.parse_expectations(f"note: x\nexpect: {EXPECT_SLOT}\n")
        self.assertEqual((one.kind, one.action, one.occurrence, one.window), ("placeholder", "media_flight", 1, (0.0, 250.0)))
        self.assertEqual(one.box, (0.15, 0.97, 0.25, 0.70))
        self.assertEqual(one.reason, "the photo grows over its emptied slot")

    def test_a_window_may_start_before_the_mark_and_may_be_the_whole_mark(self):
        (before, whole) = motion.parse_expectations(
            "expect: placeholder media_flight#1 -150..250 ms x 0..1 y 0..1: thrown\nexpect: flicker sheet x 0..1 y 0.5..1: keys\n")
        self.assertEqual(before.window, (-150.0, 250.0))
        self.assertEqual((whole.occurrence, whole.window), (None, None))

    def test_a_malformed_line_stops_the_verdict(self):
        for line in ("placeholder media_flight x 0..1 y 0..1", "placeholder media_flight 0..250 ms: no region",
                     "placeholder media_flight 250..0 ms x 0..1 y 0..1: backwards", "placeholder media_flight x 0..1.5 y 0..1: off screen",
                     "placeholder media_flight#0 x 0..1 y 0..1: no zeroth"):
            with self.assertRaises(ValueError, msg=line):
                motion.parse_expectations(f"expect: {line}\n")

    def test_a_finding_inside_kind_window_and_region_is_reported_expected_and_does_not_fail(self):
        report, reasons = verdict([found_at("placeholder", 2087, 2137, SLOT)])
        self.assertEqual(report, ["  expected placeholder 2087-2137 ms (the photo grows over its emptied slot)"])
        self.assertEqual(reasons, [])

    def test_the_same_kind_outside_the_window_or_the_region_still_fails(self):
        for outside in (found_at("placeholder", 2200, 2300, SLOT), found_at("placeholder", 2087, 2137, (0.4, 0.8, 0.6, 0.8)),
                        found_at("placeholder", 1950, 2050, SLOT)):
            report, reasons = verdict([outside])
            self.assertEqual(reasons, ["finding_placeholder"], outside)
            self.assertNotIn("expected", report[0])

    def test_another_kind_in_the_window_still_fails(self):
        self.assertEqual(verdict([found_at("flicker", 2087, 2137, SLOT)])[1], ["finding_flicker"])

    def test_an_occurrence_holds_only_for_that_span_of_the_mark_and_none_holds_for_every_span(self):
        second = found_at("placeholder", 8087, 8137, SLOT)
        self.assertEqual(verdict([second])[1], ["finding_placeholder"])
        self.assertEqual(verdict([second], EXPECT_SLOT.replace("media_flight#1", "media_flight"))[1], [])

    def test_a_whole_mark_expectation_covers_the_span_of_the_action_in_combined_codes(self):
        whole = "placeholder media_flight x 0..1 y 0..1: grows"
        self.assertEqual(verdict([found_at("placeholder", 2300, 2450, SLOT)], whole)[1], [])
        self.assertEqual(verdict([found_at("placeholder", 2450, 2470, SLOT)], whole)[1], ["finding_placeholder"])

    def test_an_expectation_that_matched_nothing_is_listed_unused(self):
        report, reasons = verdict([])
        self.assertEqual(report, [f"  unused expect: {EXPECT_SLOT}"])
        self.assertEqual(reasons, [])

    def test_a_finding_without_cells_is_the_whole_screen(self):
        jump = found_at("jump", 2087, 2097)
        self.assertEqual(verdict([jump], EXPECT_SLOT.replace("placeholder", "jump"))[1], ["finding_jump"])
        self.assertEqual(verdict([jump], "jump media_flight#1 0..250 ms x 0..1 y 0..1: dropped")[1], [])

    def test_a_kind_wide_ignore_is_labelled_so_it_can_be_counted(self):
        report, reasons = verdict([found_at("flicker", 2087, 2137, SLOT)], "", ignore={"flicker"})
        self.assertTrue(report[0].startswith("  ignore (kind-wide) flicker"), report)
        self.assertEqual(reasons, [])

    def test_no_marks_leave_every_expectation_unused_and_the_finding_failing(self):
        report, reasons = verdict([found_at("placeholder", 2087, 2137, SLOT)], marks="")
        self.assertEqual(reasons, ["finding_placeholder"])
        self.assertIn(f"  unused expect: {EXPECT_SLOT}", report)


def phone_tolerance(hz: float, height: int = 390) -> motion.Tolerance:
    """A 720 px wide recording decoded to 180 x `height` px of 12 px cells, at the run's refresh rate."""
    return motion.Tolerance(motion.screen_grid((height, 180), None, (720, height * 4)), 1 / hz)


def rows(top: int, bottom: int, height: int = 390) -> tuple[float, float, float, float]:
    return 36 / 180, 144 / 180, top * 12 / height, bottom * 12 / height


class ExpectToleranceTest(unittest.TestCase):
    """EXPECT_SLOT is x 0.15..0.97 y 0.25..0.70 at `media_flight#1` 0..250 ms, the mark opens at 2000 ms: on a 390 px
    tall grid the line touches rows 8..22 (y 96..276 px) and columns 2..14."""

    def judged(self, finding: motion.Finding, hz: float) -> list[str]:
        return verdict([finding], tolerance=phone_tolerance(hz))[1]

    def test_a_finding_one_cell_outside_the_region_is_expected(self):
        for hz in (60, 120):
            for box in (rows(8, 24), rows(7, 20), (12 / 180, 144 / 180, 0.3, 0.6), (36 / 180, 1.0, 0.3, 0.6)):
                with self.subTest(hz=hz, box=box):
                    self.assertEqual(self.judged(found_at("placeholder", 2087, 2137, box), hz), [])

    def test_a_finding_two_cells_outside_the_region_fails(self):
        for hz in (60, 120):
            for box in (rows(8, 25), rows(6, 20), (0.0, 144 / 180, 0.3, 0.6)):
                with self.subTest(hz=hz, box=box):
                    self.assertEqual(self.judged(found_at("placeholder", 2087, 2137, box), hz), ["finding_placeholder"])

    def test_a_window_edge_within_one_frame_period_is_expected_and_beyond_it_fails(self):
        for hz, inside, beyond in ((60, (1985, 2265), (1980, 2270)), (120, (1993, 2257), (1990, 2260))):
            with self.subTest(hz=hz):
                self.assertEqual(self.judged(found_at("placeholder", inside[0], 2137, SLOT), hz), [])
                self.assertEqual(self.judged(found_at("placeholder", 2087, inside[1], SLOT), hz), [])
                self.assertEqual(self.judged(found_at("placeholder", beyond[0], 2137, SLOT), hz), ["finding_placeholder"])
                self.assertEqual(self.judged(found_at("placeholder", 2087, beyond[1], SLOT), hz), ["finding_placeholder"])

    def test_the_tolerance_keeps_the_kind_and_the_occurrence(self):
        self.assertEqual(self.judged(found_at("flicker", 2087, 2137, SLOT), 60), ["finding_flicker"])
        self.assertEqual(self.judged(found_at("placeholder", 8087, 8137, SLOT), 60), ["finding_placeholder"])

    def test_a_line_that_matched_nothing_within_the_tolerance_is_still_unused(self):
        report, reasons = verdict([found_at("placeholder", 2300, 2400, SLOT)], tolerance=phone_tolerance(60))
        self.assertIn(f"  unused expect: {EXPECT_SLOT}", report)
        self.assertEqual(reasons, ["finding_placeholder"])

    def test_the_grid_of_a_flow_region_starts_at_the_region(self):
        grid = motion.screen_grid((195, 180), "0,780,720,780", (720, 1560))
        self.assertAlmostEqual(grid.y0, 0.5)
        self.assertAlmostEqual(grid.cell_h, 48 / 1560)
        top, bottom = grid.around((0.2, 0.8, 0.52, 0.6))[2:]
        self.assertAlmostEqual(top, (780 - 48) / 1560)
        self.assertAlmostEqual(bottom, (780 + 48 * 5) / 1560)

    def test_the_gate_takes_the_cell_grid_of_the_video_and_the_period_of_the_run(self):
        source = inspect.getsource(motion.gate)
        self.assertIn("Tolerance(screen_grid(frames.shape[1:], region, size), 1 / hz)", source)
        self.assertIn("video_verdict(found, ignore, expected, ime, back, tolerance)", source)

    def test_a_tile_open_placeholder_one_row_under_the_line_is_expected_at_120_hz(self):
        lines = "placeholder tile_open#1 0..250 ms x 0.15..0.97 y 0.25..0.70: the photo grows over its emptied slot"
        marks = marks_at(("tile_open", 1838.505), ("", 2303.153))
        finding = found_at("placeholder", 1930, 1937, (120 / 180, 168 / 180, 168 / 390, 288 / 390))
        self.assertEqual(verdict([finding], lines, marks)[1], ["finding_placeholder"])
        self.assertEqual(verdict([finding], lines, marks, tolerance=phone_tolerance(120))[1], [])


class VideoClockTest(unittest.TestCase):
    def test_the_v2_metadata_gives_the_elapsed_time_of_the_first_frame(self):
        data = b"mdat" + motion.CLOCK_MAGIC + struct.pack("<IqI", 2, 1794560630722073577, 2) + struct.pack("<qq", 196055519471135, 196055527000000)
        self.assertAlmostEqual(motion.first_frame_elapsed(data), 196055519.471135)

    def test_the_legacy_metadata_is_in_microseconds(self):
        data = motion.CLOCK_MAGIC_LEGACY + struct.pack("<I", 2) + struct.pack("<qq", 196055519471, 196055527000)
        self.assertAlmostEqual(motion.first_frame_elapsed(data), 196055519.471)

    def test_a_video_without_metadata_has_no_clock(self):
        self.assertIsNone(motion.first_frame_elapsed(b"ftypmp42 mdat"))
        self.assertIsNone(motion.video_clock(b"ftypmp42", "Uptime: 1 Realtime: 2"))

    def test_job_19b_media_flight_lands_just_before_its_first_moving_video_frame(self):
        data = motion.CLOCK_MAGIC + struct.pack("<IqI", 2, 0, 1) + struct.pack("<q", 196055519471135)
        clock = motion.video_clock(data, "Uptime: 183672158 Realtime: 196055372\n")
        self.assertAlmostEqual(clock.from_uptime(183674644.0), 2.339, places=3)
        self.assertAlmostEqual(clock.from_elapsed(196055519.471135 + 2369), 2.369, places=6)


SYSTEM_A16 = """panel 1440x3120
app app.fresence.dev
sample at=101.00
  mCurrentFocus=Window{1 u0 app.fresence.dev/app.fresence.FresenceActivity}
    InsetsSource id=3 type=ime frame=[0,1797][1440,3120] visible=false
sample at=101.50
  mCurrentFocus=Window{1 u0 app.fresence.dev/app.fresence.FresenceActivity}
    InsetsSource id=3 type=ime frame=[0,1797][1440,3120] visible=true
      mSource=InsetsSource: {3 mType=ime mFrame=[0,1797][1440,3120] mVisible=true mFlags=[]}
sample at=102.00
  mCurrentFocus=Window{1 u0 app.fresence.dev/app.fresence.FresenceActivity}
    InsetsSource id=3 type=ime frame=[0,1797][1440,3120] visible=true
sample at=102.50
"""

SYSTEM_A13 = """panel 1080x2400
app app.fresence.dev
sample at=101.00
  InsetsState: {mDisplayFrame=Rect(0, 0 - 1080, 2400), mSources= { InsetsSource: {mType=ITYPE_NAVIGATION_BAR, mFrame=[0,2274][1080,2400], mVisible=true}, InsetsSource: {mType=ITYPE_IME, mFrame=[0,1404][1080,2400], mVisible=true} }
sample at=101.40
    InsetsSource type=ITYPE_IME frame=[0,1404][1080,2400] visibleFrame=[0,1500][1080,2400] visible=true
"""


def system_back(back_type: str, then_focus: str = "app.fresence.dev/app.fresence.FresenceActivity") -> str:
    return ("panel 1440x3120\napp app.fresence.dev\n"
            "sample at=101.00\n  mBackAnimationInProgress=false\n  mCurrentFocus=Window{1 u0 app.fresence.dev/app.fresence.FresenceActivity}\n"
            f"sample at=101.30\n  mBackAnimationInProgress=true\n  mLastBackType={back_type}\n"
            "  mCurrentFocus=Window{1 u0 app.fresence.dev/app.fresence.FresenceActivity}\n"
            f"sample at=101.60\n  mBackAnimationInProgress=false\n  mCurrentFocus=Window{{2 u0 {then_focus}}}\n"
            "sample at=101.90\n  mBackAnimationInProgress=false\n")


class SystemSurfaceTest(unittest.TestCase):
    def test_the_ime_shows_from_the_sample_before_it_is_seen_to_the_sample_after_the_last_inside_its_frame(self):
        app, samples = motion.parse_system(SYSTEM_A16, VIDEO_CLOCK)
        self.assertEqual(app, "app.fresence.dev")
        self.assertEqual([s.at for s in samples], [1.0, 1.5, 2.0, 2.5])
        self.assertEqual(motion.ime_spans(samples), [(1.0, 2.5, (0.0, 1.0, 1797 / 3120, 1.0))])

    def test_ime_samples_of_another_frame_start_another_span(self):
        text = SYSTEM_A16.replace("frame=[0,1797][1440,3120] visible=true\nsample at=102.50", "frame=[0,1500][1440,3120] visible=true\nsample at=102.50")
        spans = motion.ime_spans(motion.parse_system(text, VIDEO_CLOCK)[1])
        self.assertEqual([(start, end) for start, end, _ in spans], [(1.0, 2.0), (1.5, 2.5)])

    def test_the_android_13_dump_and_the_inline_state_give_the_ime_frame_not_the_navigation_bar_or_the_visible_frame(self):
        _, samples = motion.parse_system(SYSTEM_A13, VIDEO_CLOCK)
        self.assertEqual([s.ime for s in samples], [(0.0, 1.0, 1404 / 2400, 1.0)] * 2)

    def test_a_finding_inside_the_visible_keyboard_is_system_ime_and_does_not_fail(self):
        ime = motion.ime_spans(motion.parse_system(SYSTEM_A16, VIDEO_CLOCK)[1])
        keys = found_at("flicker", 1627, 1654, (0.07, 0.6, 0.95, 0.985))
        report, reasons = verdict([keys], "", ime=ime)
        self.assertTrue(report[0].startswith("  system ime flicker"), report)
        self.assertEqual(reasons, [])

    def test_a_finding_from_a_cell_on_the_top_edge_of_a_keyboard_that_grew_is_system_ime(self):
        ime = motion.ime_spans(motion.parse_system(SYSTEM_A16, VIDEO_CLOCK)[1])
        edge = found_at("placeholder", 1627, 1654, (0.07, 1.0, 1797 / 3120 - 0.01, 0.8))
        self.assertEqual(verdict([edge], "", ime=ime)[1], [])

    def test_a_finding_in_the_keyboard_while_it_slides_out_after_the_last_sample_is_system_ime(self):
        ime = motion.ime_spans(motion.parse_system(SYSTEM_A16, VIDEO_CLOCK)[1])
        sliding = found_at("flicker", 2600, 2650, (0.07, 0.6, 0.95, 0.985))
        self.assertEqual(verdict([sliding], "", ime=ime)[1], [])
        self.assertEqual(verdict([found_at("flicker", 3000, 3050, (0.07, 0.6, 0.95, 0.985))], "", ime=ime)[1], ["finding_flicker"])

    def test_a_finding_above_the_keyboard_or_before_it_shows_still_fails(self):
        ime = motion.ime_spans(motion.parse_system(SYSTEM_A16, VIDEO_CLOCK)[1])
        for finding in (found_at("flicker", 1627, 1654, (0.07, 0.6, 0.5, 0.6)), found_at("flicker", 900, 950, (0.07, 0.6, 0.95, 0.985))):
            self.assertEqual(verdict([finding], "", ime=ime)[1], ["finding_flicker"], finding)

    def test_a_system_back_animation_excuses_the_whole_screen_during_it(self):
        app, samples = motion.parse_system(system_back("TYPE_CROSS_ACTIVITY"), VIDEO_CLOCK)
        back = motion.back_spans(samples, app)
        self.assertEqual(back, [(1.0, 1.6)])
        report, reasons = verdict([found_at("jump", 1350, 1380)], "", back=back)
        self.assertTrue(report[0].startswith("  system back jump"), report)
        self.assertEqual(reasons, [])
        self.assertEqual(verdict([found_at("jump", 1650, 1680)], "", back=back)[1], ["finding_jump"])

    def test_the_apps_own_back_callback_is_not_a_system_surface(self):
        app, samples = motion.parse_system(system_back("TYPE_CALLBACK"), VIDEO_CLOCK)
        self.assertEqual(motion.back_spans(samples, app), [])

    def test_a_back_to_home_that_leaves_the_app_holds_to_the_end_of_the_video(self):
        app, samples = motion.parse_system(system_back("TYPE_RETURN_TO_HOME", "com.google.android.apps.nexuslauncher/.NexusLauncherActivity"), VIDEO_CLOCK)
        self.assertEqual(motion.back_spans(samples, app), [(1.0, math.inf)])


def wm_proto_tail(back: bytes) -> str:
    """The end of `dumpsys window --proto`: the tail of field 2 (a 0x62 byte inside it), fields 9-11, then field 12."""
    head = bytes([0x12, 0x05, 0x62, 0x07, 0x08, 0x01, 0x10]) + bytes([0x48, 0x00, 0x50, 0x00, 0x58, 0x01])
    return (head + bytes([0x62, len(back)]) + back).hex()


def back_message(running: bool, kind: int, activity: str = "") -> bytes:
    kind_bytes = b"" if kind == 0 else bytes([0x10]) + (bytes([kind]) if kind > 0 else bytes([0xFF] * 9 + [0x01]))
    name = activity.encode()
    return (bytes([0x08, 0x01]) if running else b"") + kind_bytes + (bytes([0x22, len(name)]) + name if name else b"")


def android16_back(message: bytes, then_focus: str = "app.fresence.dev/app.fresence.FresenceActivity") -> str:
    focus = "  mCurrentFocus=Window{1 u0 app.fresence.dev/app.fresence.FresenceActivity}\n"
    rest = f"backproto={wm_proto_tail(back_message(False, 1))}\n"
    return ("panel 1440x3120\napp app.fresence.dev\n"
            f"sample at=101.00\n{focus}{rest}"
            f"sample at=101.30\n{focus}backproto={wm_proto_tail(message)}\n"
            f"sample at=101.60\n  mCurrentFocus=Window{{2 u0 {then_focus}}}\n{rest}"
            f"sample at=101.90\n{rest}")


class Android16BackTest(unittest.TestCase):
    def test_the_proto_tail_gives_the_running_state_and_type_of_the_back(self):
        self.assertEqual(motion.back_proto(bytes.fromhex(wm_proto_tail(back_message(True, 1)))), (True, "RETURN_TO_HOME"))
        self.assertEqual(motion.back_proto(bytes.fromhex(wm_proto_tail(back_message(False, 4)))), (False, "CALLBACK"))
        self.assertEqual(motion.back_proto(bytes.fromhex(wm_proto_tail(back_message(True, 2, "app.fresence.dev/app.fresence.FresenceActivity")))),
                         (True, "CROSS_ACTIVITY"))

    def test_default_values_left_out_of_the_proto_read_as_idle_and_dialog_close(self):
        self.assertEqual(motion.back_proto(bytes.fromhex(wm_proto_tail(b""))), (False, "DIALOG_CLOSE"))
        self.assertEqual(motion.back_proto(bytes.fromhex(wm_proto_tail(back_message(False, -1)))), (False, "UNDEFINED"))

    def test_a_tail_that_does_not_end_with_the_back_message_gives_nothing(self):
        self.assertIsNone(motion.back_proto(bytes.fromhex(wm_proto_tail(back_message(True, 1)))[:-1]))
        self.assertIsNone(motion.back_proto(b""))

    def test_a_back_to_home_on_android_16_is_a_system_back_to_the_end_of_the_video(self):
        app, samples = motion.parse_system(android16_back(back_message(True, 1), "com.google.android.apps.nexuslauncher/.NexusLauncherActivity"), VIDEO_CLOCK)
        self.assertEqual([s.back for s in samples], [False, True, False, False])
        self.assertEqual(motion.back_spans(samples, app), [(1.0, math.inf)])

    def test_the_apps_own_back_on_android_16_is_not_a_system_surface(self):
        app, samples = motion.parse_system(android16_back(back_message(False, 4)), VIDEO_CLOCK)
        self.assertEqual(motion.back_spans(samples, app), [])

    def test_the_report_of_a_recording_names_the_back_span_on_the_video_clock(self):
        video = motion.CLOCK_MAGIC + struct.pack("<IqI", 2, 0, 1) + struct.pack("<q", 100_000_000_000)
        report = motion.system_report(video, android16_back(back_message(True, 1), "com.google.android.apps.nexuslauncher/.NexusLauncherActivity"))
        self.assertEqual(report, ["system: 4 samples, ime visible in 0, system back in 1", "system back 1000..end ms"])

    def test_the_poll_takes_the_proto_tail_and_a_leaving_record_samples_and_reports_it(self):
        self.assertIn("backproto=\\$(dumpsys window --proto | tail -c $MOTION_BACK_PROTO_BYTES | od -An -tx1", shell_functions("motion_system_poll"))
        record = shell_functions("record")
        self.assertIn('motion_system_poll "$dir/system.txt" &', record)
        self.assertIn('motion.py" system "$dir/$name.mp4" "$dir/system.txt"', record)
        self.assertIn('wait "$recorder"', record)


PIXEL_TAIL_CALLBACK = ("73656e63652e46726573656e63654163746976697479222e6170702e66726573656e63652e6465762f6170702e66726573656e63652e"
                       "46726573656e636541637469766974792a1208c7c2e9011a0b496e7075744d6574686f64580162021004")
PIXEL_TAIL_TO_HOME = ("74792a1208c7c2e9011a0b496e7075744d6574686f6458016246080110011801223c636f6d2e676f6f676c652e616e64726f69642e"
                      "617070732e6e657875736c61756e636865722f2e4e657875734c61756e6368657241637469766974792801")
PIXEL_TAIL_IDLE = ("4163746976697479223c636f6d2e676f6f676c652e616e64726f69642e617070732e6e657875736c61756e636865722f2e4e657875734c"
                   "61756e6368657241637469766974792a1208c7c2e9011a0b496e7075744d6574686f64580162021001")
APP_FOCUS = "  mCurrentFocus=Window{e574f81 u0 app.fresence.dev/app.fresence.FresenceActivity}\n"
LAUNCHER_FOCUS = "  mCurrentFocus=Window{68cea0d u0 com.google.android.apps.nexuslauncher/com.google.android.apps.nexuslauncher.NexusLauncherActivity}\n"
TEXT_TAIL = b"  mLastBackType=b\"\" com.example.launcher/.HomeScreen"


def job_21_back_home() -> str:
    """`record back-home-pixel --leaves-app` of job 21: 16 polls, the ends of their `backproto=` tails (the Pixel's
    `dumpsys window --proto`), the focus moving to the launcher at the ninth."""
    tails = [PIXEL_TAIL_CALLBACK] * 5 + [PIXEL_TAIL_TO_HOME] * 5 + [PIXEL_TAIL_IDLE] * 6
    at = [212219.08, 212219.49, 212219.90, 212220.30, 212220.71, 212221.13, 212221.53, 212221.92, 212222.32, 212222.72,
          212223.12, 212223.55, 212223.98, 212224.40, 212224.85, 212225.27]
    return "panel 1440x3120\napp app.fresence.dev\n" + "".join(
        f"sample at={seconds:.2f}\n{APP_FOCUS if i < 8 else LAUNCHER_FOCUS}backproto={tail}\n" for i, (seconds, tail) in enumerate(zip(at, tails)))


class Android16DumpTest(unittest.TestCase):
    def test_the_pixel_tails_read_as_the_apps_callback_a_running_back_to_home_and_its_idle_end(self):
        self.assertEqual(motion.back_proto(bytes.fromhex(PIXEL_TAIL_CALLBACK)), (False, "CALLBACK"))
        self.assertEqual(motion.back_proto(bytes.fromhex(PIXEL_TAIL_TO_HOME)), (True, "RETURN_TO_HOME"))
        self.assertEqual(motion.back_proto(bytes.fromhex(PIXEL_TAIL_IDLE)), (False, "RETURN_TO_HOME"))

    def test_consecutive_back_samples_are_one_span_to_the_end_of_the_video(self):
        video = motion.CLOCK_MAGIC + struct.pack("<IqI", 2, 0, 1) + struct.pack("<q", 212219_140_000_000)
        report = motion.system_report(video, job_21_back_home())
        self.assertEqual(report, ["system: 16 samples, ime visible in 0, system back in 5", "system back 1570..end ms"])

    def test_a_back_that_stays_in_the_app_is_one_span_to_the_sample_after_the_last(self):
        text = job_21_back_home().replace(LAUNCHER_FOCUS, APP_FOCUS)
        app, samples = motion.parse_system(text, motion.VideoClock(212219_140.0, 0))
        (span,) = motion.back_spans(samples, app)
        self.assertAlmostEqual(span[0], 1.57)
        self.assertAlmostEqual(span[1], 3.98)

    def test_a_tail_of_dump_text_is_not_read_as_the_back_message(self):
        self.assertIsNone(motion.back_proto(TEXT_TAIL))
        self.assertIsNone(motion.back_proto(b"    InsetsSource id=3 type=ime frame=[0,0][0,0] visible=false\n"))

    def test_a_text_tail_leaves_the_back_state_of_the_text_lines(self):
        text = ("panel 1440x3120\napp app.fresence.dev\nsample at=101.00\n  mBackAnimationInProgress=true\n"
                f"  mLastBackType=TYPE_RETURN_TO_HOME\nbackproto={TEXT_TAIL.hex()}\n")
        self.assertEqual([s.back for s in motion.parse_system(text, VIDEO_CLOCK)[1]], [True])


XIAOMI_TAIL_CALLBACK = "656e636541637469766974792a1208f39fcf041a0b496e7075744d6574686f645801620410041801"
XIAOMI_TAIL_HOME_IDLE = "6865722e4c61756e636865722a1208f39fcf041a0b496e7075744d6574686f645801620410011801"
XIAOMI_TAIL_HOME_RUNNING = "656e636541637469766974792a1208f39fcf041a0b496e7075744d6574686f6458016206080110011801"
XIAOMI_APP = "  mCurrentFocus=Window{3af1703 u0 app.fresence.dev/app.fresence.FresenceActivity}\n"
XIAOMI_HOME = "  mCurrentFocus=Window{d0ec0e8 u0 com.miui.home/com.miui.home.launcher.Launcher}\n"


class XiaomiPollTest(unittest.TestCase):
    def poll(self, adb_seconds: float) -> tuple[list[str], list[float]]:
        with tempfile.TemporaryDirectory() as tmp:
            stubs = (f'APP_ID=app.fresence.dev MOTION_SYSTEM_POLL_SECONDS=0.2 MOTION_BACK_PROTO_BYTES=512\n'
                     f"MOTION_SYSTEM_LINES='mCurrentFocus='\n"
                     f'adb() {{ [ "$2" = wm ] && {{ echo "Physical size: 1080x2400"; return; }}; echo "$*" >> {tmp}/adb; command sleep {adb_seconds}; }}\n'
                     f'sleep() {{ echo "$1" >> {tmp}/sleep; [ "$(wc -l < {tmp}/sleep)" -lt 3 ] || exit 0; }}\n')
            done = bash(stubs + shell_functions("motion_system_poll") + f"motion_system_poll {tmp}/system.txt\n")
            self.assertEqual(done.returncode, 0, done.stderr)
            return Path(tmp, "adb").read_text().splitlines(), [float(s) for s in Path(tmp, "sleep").read_text().split()]

    def test_one_sample_reads_the_displays_section_and_the_proto_tail(self):
        (command, *_), _ = self.poll(0)
        self.assertIn("dumpsys window displays | grep -E 'mCurrentFocus='", command)
        self.assertIn("dumpsys window --proto | tail -c 512 | od -An -tx1", command)
        self.assertNotIn("dumpsys window |", command)

    def test_a_sample_starts_every_period_and_a_slow_dump_is_followed_at_once(self):
        _, rests = self.poll(0.05)
        self.assertTrue(all(0.05 <= rest <= 0.15 for rest in rests), rests)
        _, rests = self.poll(0.25)
        self.assertEqual(rests, [0.0, 0.0, 0.0])

    def test_the_period_is_shorter_than_a_system_back_commit(self):
        self.assertIn("MOTION_SYSTEM_POLL_SECONDS=0.2\n", ANDROID.read_text())

    def test_the_xiaomi_tails_read_as_the_apps_callback_a_running_back_to_home_and_its_idle_end(self):
        self.assertEqual(motion.back_proto(bytes.fromhex(XIAOMI_TAIL_CALLBACK)), (False, "CALLBACK"))
        self.assertEqual(motion.back_proto(bytes.fromhex(XIAOMI_TAIL_HOME_RUNNING)), (True, "RETURN_TO_HOME"))
        self.assertEqual(motion.back_proto(bytes.fromhex(XIAOMI_TAIL_HOME_IDLE)), (False, "RETURN_TO_HOME"))

    def test_a_back_to_home_sampled_once_at_the_period_is_one_span_to_the_end(self):
        at = [563163.03, 563163.23, 563163.43, 563163.63, 563163.83]
        tails = [XIAOMI_TAIL_CALLBACK, XIAOMI_TAIL_CALLBACK, XIAOMI_TAIL_HOME_RUNNING, XIAOMI_TAIL_HOME_IDLE, XIAOMI_TAIL_HOME_IDLE]
        focus = [XIAOMI_APP, XIAOMI_APP, XIAOMI_APP, "  mCurrentFocus=null\n", XIAOMI_HOME]
        text = "panel 1080x2400\napp app.fresence.dev\n" + "".join(
            f"sample at={seconds:.2f}\n{line}backproto={tail}\n" for seconds, line, tail in zip(at, focus, tails))
        app, samples = motion.parse_system(text, motion.VideoClock(563162_000.0, 0))
        self.assertEqual([s.back for s in samples], [False, False, True, False, False])
        (span,) = motion.back_spans(samples, app)
        self.assertAlmostEqual(span[0], 1.23)
        self.assertEqual(span[1], math.inf)


class AnchorStepTest(unittest.TestCase):
    def run_steps(self, script: str) -> subprocess.CompletedProcess:
        stubs = ('die() { echo "$*" >&2; exit 1; }\ndie_missing() { die "$@"; }\nlookup() { "$@"; }\n'
                 'text_center() { [ "$1" = Close ] && echo "120 2900"; }\n')
        return bash(stubs + shell_functions("percent_step", "anchor_step") + script)

    def test_an_anchor_holds_both_coordinates_so_the_percentages_after_it_keep_their_axis(self):
        done = self.run_steps("percent_step 'flick:@Close,15%,40%,180' 1000 2000\n")
        self.assertEqual(done.stdout.strip(), "flick:@Close,150,800,180")
        done = self.run_steps("percent_step 'drag:10%,50%,@Close,400' 1000 2000\n")
        self.assertEqual(done.stdout.strip(), "drag:100,1000,@Close,400")

    def test_an_anchor_is_the_center_of_the_element_when_the_step_runs(self):
        done = self.run_steps('anchor_step flick:@Close,150,800,180\necho "$ANCHORED"\n')
        self.assertEqual(done.stdout.strip(), "flick:120,2900,150,800,180")

    def test_a_missing_element_fails_the_step(self):
        done = self.run_steps('anchor_step flick:@Maya,150,800,180\necho "$ANCHORED"\n')
        self.assertNotEqual(done.returncode, 0)
        self.assertIn('no element with text or description "Maya"', done.stderr)


class TileStepTest(unittest.TestCase):
    def test_a_tile_step_taps_the_centre_of_the_whole_tile_and_keeps_the_rows_it_read(self):
        with tempfile.TemporaryDirectory() as tmp:
            stubs = (f'SHOT_DIR="{tmp}" ROOT=/repo SEEK_DRAGS=8\ndie() {{ echo "$*" >&2; exit 1; }}\ndie_missing() {{ die "$@"; }}\n'
                     'adb() { [ "$*" = "shell input keyevent KEYCODE_WAKEUP" ] || echo "adb $*"; }\n'
                     "uv() { [ \"${@: -1}\" = Clip ] && printf '401 1709\\n|Clip|[98,1406][705,2013]\\n|Photo|[735,1406][1342,2013]\\n'; }\n"
                     'seek_center() { "$1" "$2"; }\nstep_pause() { :; }\nrequire_app_screen() { :; }\n')
            done = bash(stubs + shell_functions("tile_center", "record_steps") + "record_steps tile:Clip\n")
            self.assertEqual(done.returncode, 0, done.stderr)
            self.assertEqual(done.stdout.strip(), "adb shell input tap 401 1709")
            self.assertEqual(Path(tmp, "tile.txt").read_text(), "|Clip|[98,1406][705,2013]\n|Photo|[735,1406][1342,2013]\ntap 401 1709\n")

    def test_a_tile_never_whole_in_the_band_stops_the_step_with_the_drag_count(self):
        with tempfile.TemporaryDirectory() as tmp:
            stubs = (f'SHOT_DIR="{tmp}" ROOT=/repo SEEK_DRAGS=8\ndie() {{ echo "$*" >&2; exit 1; }}\ndie_missing() {{ die "$@"; }}\n'
                     "adb() { :; }\nuv() { printf '\\n|Clip|[98,313][705,520]\\n'; }\n"
                     'seek_center() { "$1" "$2"; }\nstep_pause() { :; }\nrequire_app_screen() { :; }\n')
            done = bash(stubs + shell_functions("tile_center", "record_steps") + "record_steps tile:Clip\n")
            self.assertNotEqual(done.returncode, 0)
            self.assertIn('no whole tile described "Clip" after 8 drags each way', done.stderr)
            self.assertIn("|Clip|[98,313][705,520]", Path(tmp, "tile.txt").read_text())


class FrameWindowTest(unittest.TestCase):
    CLOCK = motion.VideoClock(start_ms=10_000.0, uptime_offset_ms=500.0)
    MARKS = ("touch=down at=9505000000\n"
             "action=media_flight at=9512000000\n"
             "episode action=media_flight samples=2 overflow=0\n"
             "sample action=media_flight at=9516000000 value=0.25 target=1.0 rect=10.5,200.0,710.0,900.0\n"
             "sample action=media_flight at=9524000000 value=0.5 target=1.0\n"
             "action= at=9540000000\n")

    def lines(self, start: float, end: float) -> list[str]:
        times = np.array([0.0, 0.010, 0.020, 0.036])
        frames = np.stack([np.zeros((4, 4)), np.zeros((4, 4)), np.full((4, 4), 3.0), np.full((4, 4), 7.0)]).astype(np.float32)
        return motion.window_lines(times, frames, self.MARKS, self.CLOCK, start, end)

    def test_marks_touches_and_samples_sit_between_the_frames_on_the_video_clock(self):
        self.assertEqual(self.lines(0, 50), [
            "      0.0 frame 0 gap 0.0 ms rms 0.0",
            "      5.0 touch down",
            "     10.0 frame 1 gap 10.0 ms rms 0.0",
            "     12.0 mark media_flight",
            "     16.0 sample media_flight value=0.25 target=1.0 rect=10.5,200.0,710.0,900.0",
            "     20.0 frame 2 gap 10.0 ms rms 3.0",
            "     24.0 sample media_flight value=0.5 target=1.0",
            "     36.0 frame 3 gap 16.0 ms rms 4.0",
            "     40.0 mark -",
        ])

    def test_only_the_window_is_printed_and_a_frame_keeps_its_gap_to_the_one_before(self):
        self.assertEqual(self.lines(15, 30), [
            "     16.0 sample media_flight value=0.25 target=1.0 rect=10.5,200.0,710.0,900.0",
            "     20.0 frame 2 gap 10.0 ms rms 3.0",
            "     24.0 sample media_flight value=0.5 target=1.0",
        ])

    def test_the_command_is_wired(self):
        self.assertIn('commands.add_parser("frames"', inspect.getsource(motion.main))


class StaleStepTest(unittest.TestCase):
    def test_a_seek_names_its_drag_count(self):
        text = ANDROID.read_text()
        self.assertNotIn("after  drags", text)
        self.assertEqual(text.count("after $SEEK_DRAGS drags each way"), 3)

    def test_a_stale_step_keeps_the_rows_with_bounds_and_a_shot(self):
        with tempfile.TemporaryDirectory() as tmp:
            stubs = (f'SHOT_DIR="{tmp}"\ndie() {{ echo "$*" >&2; exit 1; }}\nscreen_line() {{ echo wakefulness=Awake; }}\n'
                     "ui() { printf '%s' 'Friends||[0,0][100,50]\n|Details|[498,1480][582,1564]\n'; }\n"
                     'shot() { echo "$SHOT_DIR/$1.png"; }\n')
            done = bash(stubs + shell_functions("screen_labels", "die_missing") + 'die_missing "no element"\n')
            self.assertNotEqual(done.returncode, 0)
            self.assertIn('the screen shows: "Friends", "Details"', done.stderr)
            self.assertIn(f"rows with bounds {tmp}/missing.txt, {tmp}/missing.png", done.stderr)
            self.assertIn("|Details|[498,1480][582,1564]", Path(tmp, "missing.txt").read_text())


class PlaceTest(unittest.TestCase):
    def cells(self) -> motion.Finding:
        return motion.Finding("placeholder", 0, 0.1, cells={(9, 1), (10, 6)})

    def test_cells_map_to_fractions_of_the_screen(self):
        finding = self.cells()
        motion.place([finding], (390, 180), None, (720, 1560))
        self.assertEqual(finding.box, (12 / 180, 84 / 180, 108 / 390, 132 / 390))

    def test_a_flow_region_crop_maps_back_to_the_whole_screen(self):
        finding = self.cells()
        motion.place([finding], (195, 180), "0,780,720,780", (720, 1560))
        self.assertEqual(finding.box, (12 / 180, 84 / 180, (780 + 108 * 4) / 1560, (780 + 132 * 4) / 1560))


ANDROID = Path(__file__).parents[1] / "run" / "android"
FLOWS = Path(__file__).parents[1] / "run" / "android.d" / "motion-flows.d"


class FlowExpectationTest(unittest.TestCase):
    def test_every_flow_file_parses_its_expect_lines(self):
        for flow in FLOWS.iterdir():
            motion.parse_expectations(flow.read_text())

    def test_the_media_flows_carry_no_expect_or_ignore_line_so_every_finding_in_them_fails(self):
        marks = marks_at(("tile_open", 1838.505), ("", 2303.153), ("media_flight", 4522.390), ("", 4974.238))
        for name in ("media-flight", "media-dismiss"):
            flow = (FLOWS / name).read_text()
            with self.subTest(flow=name):
                self.assertEqual(motion.flow_field(flow, "ignore"), "")
                self.assertEqual(motion.parse_expectations(flow), [])
                for finding in (found_at("placeholder", 1912, 1978, (0.2, 0.9, 0.3, 0.6)), found_at("jump", 4838, 4847)):
                    self.assertEqual(verdict([finding], "", marks, tolerance=phone_tolerance(120))[1], [f"finding_{finding.kind}"])


class LeavesAppTest(unittest.TestCase):
    def end_check(self, focus: str, leaves: bool) -> subprocess.CompletedProcess:
        stubs = (f'APP_ID=app.fresence.dev FOCUS_ATTEMPTS=1 FOCUS_PAUSE_SECONDS=0\ndie() {{ echo "$*" >&2; exit 1; }}\n'
                 f'read_screen() {{ SCREEN_WAKE=Awake SCREEN_FOCUS="{focus}" SCREEN_APP="{focus}"; }}\nscreen_text() {{ echo "focus={focus}"; }}\n')
        return bash(stubs + shell_functions("app_on_screen", "require_app_screen", "require_left_app", "step_pause", "record_steps")
                    + ("RECORD_LEAVES_APP=1 " if leaves else "") + "record_steps wait:0\n")

    def test_a_record_that_leaves_the_app_accepts_the_launcher_at_the_end(self):
        self.assertEqual(self.end_check("Window{1 u0 com.google.android.apps.nexuslauncher/.NexusLauncherActivity}", True).returncode, 0)

    def test_without_the_flag_the_launcher_at_the_end_voids_the_run(self):
        done = self.end_check("Window{1 u0 com.google.android.apps.nexuslauncher/.NexusLauncherActivity}", False)
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("screen_not_app", done.stderr)

    def test_a_record_that_should_leave_but_stays_in_the_app_is_void(self):
        done = self.end_check("Window{1 u0 app.fresence.dev/app.fresence.FresenceActivity}", True)
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("screen_still_app", done.stderr)

    def record_log(self, *args: str) -> list[str]:
        with tempfile.TemporaryDirectory() as tmp:
            stubs = (f'RECORD_DIR={tmp} RECORD_SECONDS=3 RECORD_LEAD_SECONDS=0 RECORD_FLUSH_SECONDS=0 RECORD_FPS=60 '
                     f'RECORD_FRAME_WIDTH=1 RECORD_SHEET_COLUMNS=1 RESTORE_ON_EXIT="" ROOT={tmp} STEP_USAGE=steps\n'
                     f'note() {{ echo "$*" >> {tmp}/log; }}\ndie() {{ echo "$*" >&2; exit 1; }}\n'
                     'demo() { note "demo $*"; }\nparse_steps() { note "parse $*"; STEPS=("$@"); }\n'
                     'record_steps() { note "steps $*"; }\nadb() { note "adb $1 $2"; }\nmotion_system_poll() { :; }\n'
                     'hide_keyboard() { :; }\nrecord_size() { echo 720x1560; }\nuv() { :; }\nffmpeg() { :; }\nmagick() { :; }\n')
            done = bash(stubs + shell_functions("record") + "record back-home " + " ".join(args) + "\n")
            self.assertEqual(done.returncode, 0, done.stderr)
            return Path(tmp, "log").read_text().splitlines()

    def test_a_record_that_leaves_the_app_starts_from_the_room_of_the_demo(self):
        log = self.record_log("--leaves-app", "back:commit")
        self.assertEqual(log[0], "demo Regular")
        self.assertLess(log.index("demo Regular"), log.index("parse back:commit"))
        self.assertLess(log.index("demo Regular"), log.index("adb shell screenrecord"))

    def test_a_plain_record_starts_where_the_screen_is(self):
        self.assertNotIn("demo Regular", self.record_log("tap:50%,50%"))

    def test_the_flag_is_an_option_of_record_only(self):
        body = shell_functions("record")
        self.assertIn('--leaves-app) RECORD_LEAVES_APP=1; shift ;;', body)
        self.assertIn('RECORD_LEAVES_APP=""', body)
        self.assertNotIn("RECORD_LEAVES_APP", shell_functions("motion", "motion_pass", "demo"))


class GateWiringTest(unittest.TestCase):
    def test_the_record_pass_samples_the_system_beside_the_framestats_and_the_gate_reads_the_flow(self):
        self.assertIn('motion_system_poll "$dir/system.txt" &', shell_functions("motion_pass"))
        self.assertIn('video_args=(--hz "$hz" --flow "$MOTION_FLOWS/$flow")', shell_functions("motion"))
        self.assertEqual(motion.SYSTEM_FILE, "system.txt")


def shell_functions(*names: str) -> str:
    out = []
    for name in names:
        match = re.search(rf"^{name}\(\) \{{\n.*?^}}\n", ANDROID.read_text(), re.M | re.S)
        assert match, name
        out.append(match.group(0))
    return "".join(out)


def bash(script: str) -> subprocess.CompletedProcess:
    return subprocess.run(["bash", "-c", "set -euo pipefail\n" + script], capture_output=True, text=True)


def flow_field(flow: str, key: str) -> str:
    for line in (FLOWS / flow).read_text().splitlines():
        if line.startswith(f"{key}: "):
            return line[len(key) + 2:]
    return ""


class WaitAfterTest(unittest.TestCase):
    def run_wait(self, waits: str, steps: str = "'hold:Nika' 'wait:1' 'Editor' 'key:4'") -> subprocess.CompletedProcess:
        return bash(
            shell_functions("apply_wait_after")
            + 'die() { echo "$*" >&2; exit 1; }\n'
            + f"MOTION_FLOW=f STEPS=({steps}) MOTION_WAITS=({waits})\napply_wait_after\nprintf '%s\\n' \"${{STEPS[@]}}\"\n"
        )

    def test_a_wait_goes_right_after_the_named_step(self):
        done = self.run_wait("'hold:Nika=30'")
        self.assertEqual(done.stdout.split(), ["hold:Nika", "wait:30", "wait:1", "Editor", "key:4"])

    def test_the_wait_follows_the_first_match_only_and_several_waits_stack(self):
        done = self.run_wait("'Editor=2.5' 'key:4=1'", "'Editor' 'Editor' 'key:4'")
        self.assertEqual(done.stdout.split(), ["Editor", "wait:2.5", "Editor", "key:4", "wait:1"])

    def test_no_waits_leave_the_steps_alone(self):
        self.assertEqual(self.run_wait("", "'a' 'b'").stdout.split(), ["a", "b"])

    def test_a_step_the_flow_does_not_have_stops_the_run_and_names_the_steps(self):
        done = self.run_wait("'Gallery=3'")
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("no step \"Gallery\"", done.stderr)
        self.assertIn("hold:Nika", done.stderr)

    def test_a_malformed_spec_stops_the_run(self):
        for spec in ("'hold:Nika'", "'hold:Nika=soon'", "'hold:Nika='"):
            self.assertNotEqual(self.run_wait(spec).returncode, 0, spec)

    def test_both_commands_take_the_option_and_keep_a_held_run_apart_from_the_plain_one(self):
        source = ANDROID.read_text()
        self.assertIn("--wait-after) MOTION_WAITS+=", source)
        self.assertIn('set -- "$flow$held" ', source)
        self.assertIn("$flow${unpinned:+-unpinned}${scales0:+-scale0}$held", source)


class StepSecondsTest(unittest.TestCase):
    def seconds(self, extra: int, *steps: str) -> str:
        args = " ".join(f"'{s}'" for s in steps)
        return bash("RECORD_STEP_SECONDS=1\n" + shell_functions("steps_seconds") + f"steps_seconds {extra} {args}\n").stdout.strip()

    def test_waits_count_in_full_and_other_steps_one_pause_each(self):
        self.assertEqual(self.seconds(3, "Friends", "wait:1.5", "Office", "wait:30"), "37")

    def test_no_steps_are_just_the_extra(self):
        self.assertEqual(self.seconds(0), "0")
        self.assertEqual(self.seconds(3), "3")


class ColdTraceTest(unittest.TestCase):
    def trace_source(self) -> str:
        return shell_functions("trace_once")

    def test_perfetto_starts_before_the_app_restarts(self):
        body = self.trace_source()
        self.assertLess(body.index("perfetto -c -"), body.index('trace_restart "$flow"'))

    def test_without_the_restart_flag_the_flow_opens_before_the_recording_as_before(self):
        body = self.trace_source()
        self.assertLess(body.index("motion_open"), body.index("perfetto -c -"))
        self.assertIn("-[tcsfir]", shell_functions("parse_perf_args"))

    def test_the_restart_makes_the_trace_longer_by_the_startup_and_the_setup(self):
        self.assertIn("TRACE_RESTART_SECONDS", self.trace_source())
        self.assertIn('steps_seconds 0 "${SETUP[@]}"', self.trace_source())

    def run_restart(self, flow: str, composables: str) -> list[str]:
        script = (
            shell_functions("trace_restart", "trace_composables_on")
            + 'APP_ID=app PERF_COMPOSABLES="' + composables + '"\n'
            + 'adb() { echo "adb $*" >&2; }\n'
            + 'record_steps() { echo "steps $*" >&2; }\n'
            + 'motion_open() { echo "open composables=${TRACE_COMPOSABLES_ON_START:-}" >&2; }\n'
            + f'trace_restart "{flow}"\n'
        )
        return bash(script).stderr.splitlines()

    def test_a_plain_trace_stops_the_app_launches_it_and_then_enables_composables(self):
        lines = self.run_restart("", "1")
        self.assertEqual(lines[0], "adb shell am force-stop app")
        self.assertEqual(lines[1], "steps launch")
        self.assertIn("ENABLE_TRACING", lines[2])

    def test_a_plain_trace_without_c_sends_no_broadcast(self):
        self.assertEqual(self.run_restart("", ""), ["adb shell am force-stop app", "steps launch"])

    def test_a_flow_trace_restarts_through_the_flow_entry_and_hands_c_to_it(self):
        self.assertEqual(self.run_restart("room-pick", "1"), ["open composables=1"])
        self.assertEqual(self.run_restart("room-pick", ""), ["open composables="])

    def test_the_demo_enables_composables_right_after_it_starts_the_app(self):
        body = shell_functions("demo")
        self.assertLess(body.index("am start"), body.index("trace_composables_on"))


class TracePathTest(unittest.TestCase):
    STUBS = ('PERF_DIR=/perf TRACE_REMOTE_DIR=/phone PROFILE_REMOTE_DIR=/phone SCENARIO_SECONDS=0 TRACE_SECONDS=8 PROFILE_SECONDS=8 STEP_USAGE=steps\n'
             'phone_name() { echo redmi-note-12; }\nrequire_r8_install() { :; }\nrequire_unit_animation_scales() { :; }\n'
             'parse_steps() { :; }\nmotion_flow() { STEPS=(tap:Time); }\nmkdir() { echo "$out"; exit 0; }\n')

    def out(self, command: str, *args: str) -> str:
        done = bash(self.STUBS + shell_functions("parse_perf_args", command, *(["trace_once"] if command == "trace" else [])) + f'{command} {" ".join(args)}\n')
        self.assertEqual(done.returncode, 0, done.stderr)
        return done.stdout.strip()

    def test_a_named_trace_carries_the_phone_like_a_flow_trace(self):
        self.assertEqual(self.out("trace", "sheet-idle3", "-c", "-t", "62", "wait:1"), "/perf/sheet-idle3-redmi-note-12.perfetto-trace")
        self.assertEqual(self.out("trace", "--flow", "time-open"), "/perf/time-open-redmi-note-12.perfetto-trace")

    def test_a_held_flow_trace_names_the_phone_once(self):
        self.assertEqual(self.out("trace", "--flow", "time-open", "--wait-after", "tap:Time=2"),
                         "/perf/time-open-held-redmi-note-12.perfetto-trace")

    def test_a_profile_carries_the_phone_too(self):
        self.assertEqual(self.out("profile", "scroll", "wait:1"), "/perf/scroll-redmi-note-12.simpleperf.data")


class TraceBufferTest(unittest.TestCase):
    PRELUDE = "TRACE_BUFFER_MIN_KB=65536\nTRACE_BUFFER_KB_PER_SECOND=8192\nTRACE_BUFFER_MAX_KB=393216\n"

    def kb(self, seconds: int) -> subprocess.CompletedProcess:
        return bash(self.PRELUDE + shell_functions("trace_buffer_kb") + f"trace_buffer_kb {seconds}\n")

    def test_a_short_trace_keeps_the_default_ring(self):
        self.assertEqual(self.kb(5).stdout.strip(), "65536")

    def test_a_23_second_restart_trace_holds_the_134_mb_job_16_wrote(self):
        self.assertGreater(int(self.kb(23).stdout), 134 * 1024)

    def test_the_buffer_is_capped_and_says_so(self):
        done = self.kb(600)
        self.assertEqual(done.stdout.strip(), "393216")
        self.assertIn("trace_buffer_capped", done.stderr)

    def test_the_config_sizes_the_first_buffer_and_defaults_to_the_minimum(self):
        script = (self.PRELUDE + 'TRACE_ATRACE_CATEGORIES="gfx" APP_ID=app\n' + shell_functions("trace_config")
                  + "trace_config 5 | grep -m1 buffers\ntrace_config 5 200000 | grep -m1 buffers\n")
        self.assertEqual(bash(script).stdout.splitlines(),
                         ["buffers { size_kb: 65536 fill_policy: RING_BUFFER }", "buffers { size_kb: 200000 fill_policy: RING_BUFFER }"])

    def test_only_a_restart_trace_grows_the_buffer(self):
        body = shell_functions("trace_once")
        self.assertIn('[ -z "$PERF_RESTART" ] || buffer_kb=$(trace_buffer_kb "$PERF_SECONDS")', body)
        self.assertIn('trace_config "$PERF_SECONDS" "$buffer_kb"', body)


class SeekDirectionTest(unittest.TestCase):
    def drags(self, finder: str) -> subprocess.CompletedProcess:
        script = ("SEEK_TOP_PCT=10 SEEK_BOTTOM_PCT=90 SEEK_DRAGS=3 SEEK_DRAG_PCT=40 SEEK_DRAG_MS=1 SEEK_SETTLE_SECONDS=0\n"
                  'screen_size() { echo "1000 2000"; }\nplay_touch_plan() { echo "$1"; }\n' + f"{finder}() {{ return 1; }}\n"
                  + shell_functions("seek_center") + f"seek_center {finder} x || echo gave_up\n")
        return bash(script)

    def test_a_label_that_is_not_found_is_looked_for_down_the_list_and_then_back_up(self):
        done = self.drags("nothing")
        self.assertEqual(done.stdout.strip(), "gave_up")
        directions = ["up" if int(p.split(",")[1]) > int(p.split(",")[3]) else "down" for p in done.stderr.splitlines()]
        self.assertEqual(directions, ["up"] * 3 + ["down"] * 3)


class RoomPickPhotoFlowTest(unittest.TestCase):
    def test_the_flow_ends_by_arriving_in_the_friends_room_from_a_room_two_away(self):
        steps = [s.strip() for s in flow_field("room-pick-photo", "steps").split("|")]
        setup = [s.strip() for s in flow_field("room-pick-photo", "setup").split("|")]
        self.assertEqual(steps[-2:], ["Friends", "wait:1.5"])
        self.assertEqual(setup[-2], "Weekend")
        self.assertEqual(steps[0], "Weekend")

    def test_the_flow_has_no_budget_line_until_it_is_measured(self):
        self.assertEqual(flow_field("room-pick-photo", "budget pixel-6-pro"), "")


class DeviceBarTest(unittest.TestCase):
    PIXEL_BAR = {"hitches": 1, "freezes": 0, "start": 100, "follow": 100}
    MULTI_STEP = {"hold-steps"}

    def test_a_pixel_line_is_the_bar_and_not_the_best_median_seen(self):
        for flow in sorted(FLOWS.iterdir()):
            line = flow_field(flow.name, "budget pixel-6-pro")
            if not line or flow.name in self.MULTI_STEP:
                continue
            for key, value in motion.parse_budget(line).items():
                with self.subTest(flow=flow.name, key=key):
                    self.assertEqual(value, self.PIXEL_BAR.get(key), line)

    def test_a_xiaomi_line_gates_no_drops_follow_or_rest(self):
        for flow in sorted(FLOWS.iterdir()):
            line = flow_field(flow.name, "budget redmi-note-12")
            with self.subTest(flow=flow.name):
                self.assertFalse(set(motion.parse_budget(line or None) or {}) & {"drops", "follow", "rest"}, line)


class Job33SmoothMotionTest(unittest.TestCase):
    """Job 33 Pixel `back-cancel` and `sticker-pile` videos: smooth motion the detector took for a defect."""

    def test_a_page_that_slows_to_rest_and_is_pulled_back_is_not_a_flicker(self):
        for name in ("back-cancel-reversal-a", "back-cancel-reversal-b"):
            with self.subTest(clip=name):
                self.assertNotIn("flicker", kinds(*clip(name)))

    def test_a_drag_at_constant_speed_that_hands_over_to_a_decay_is_not_a_jump(self):
        self.assertNotIn("jump", kinds(*clip("back-cancel-drag-knee")))

    def test_a_note_flying_into_its_row_on_a_spring_is_not_a_jump(self):
        self.assertNotIn("jump", kinds(*clip("sticker-pile-close-knee")))

    def test_a_note_shrinking_into_its_row_at_the_end_of_the_close_is_not_a_jump(self):
        self.assertNotIn("jump", kinds(*clip("sticker-pile-close-tail")))

    def test_a_frame_that_skips_ahead_in_a_steady_slide_is_still_a_jump(self):
        self.assertIn("jump", kinds(page_slide([8] * 8 + [30] + [8] * 8)))

    def test_a_glyph_frame_on_the_page_at_its_turn_is_still_a_flicker(self):
        frames, times = clip("back-cancel-reversal-a")
        frames[11, 100:140, 80:120] = 250
        self.assertIn("flicker", kinds(frames, times))


class Job34RecordingHoleTest(unittest.TestCase):
    """Job 34 Pixel `back-cancel` video, frames 154-173: a swipe held at its turn across a 65 ms recording hole."""

    HOLE_START = 9
    BLINK = (slice(200, 240), slice(60, 100))

    def blinked(self, at: int) -> list[str]:
        frames, times = clip("back-cancel-held-hole")
        frames[(at,) + self.BLINK] = 250
        return kinds(frames, times)

    def test_a_page_held_across_a_recording_hole_and_moved_back_is_not_a_flicker(self):
        frames, times = clip("back-cancel-held-hole")
        self.assertGreater(times[self.HOLE_START + 1] - times[self.HOLE_START], 0.06)
        self.assertNotIn("flicker", kinds(frames, times))

    def test_the_same_return_without_the_hole_is_a_flicker(self):
        frames, times = clip("back-cancel-held-hole")
        closed = times.copy()
        closed[self.HOLE_START + 1:] -= times[self.HOLE_START + 1] - times[self.HOLE_START] - np.median(np.diff(times[:self.HOLE_START]))
        self.assertIn("flicker", kinds(frames, closed))

    def test_a_blink_before_the_hole_is_still_a_flicker(self):
        for at in (3, 5):
            with self.subTest(at=at):
                self.assertIn("flicker", self.blinked(at))

    def test_a_blink_after_the_hole_is_still_a_flicker(self):
        for at in (12, 13):
            with self.subTest(at=at):
                self.assertIn("flicker", self.blinked(at))

    def test_a_blink_on_the_frame_the_hole_ends_with_is_still_a_flicker(self):
        self.assertIn("flicker", self.blinked(self.HOLE_START + 1))


FULL_HEADER = "Flags,FrameTimelineVsyncId,IntendedVsync,Vsync,InputEventId,HandleInputStart,FrameCompleted,GpuCompleted,"


def snapshot(uptime: int, *frames: tuple[int, int, float, float, int]) -> str:
    """One poll: frames as (flags, vsync id, intended ms, completed ms, gpu completed ns)."""
    rows = [f"{flags},{vsync},{int(start * 1e6)},{int(start * 1e6)},{9 if flags == 4 else 0},{int(start * 1e6) + 500000},{int(done * 1e6)},{gpu},"
            for flags, vsync, start, done, gpu in frames]
    return "\n".join([motion.DUMP_START, f"Uptime: {uptime} Realtime: {uptime + 1000}", "", "Window: app/Main", "---PROFILEDATA---",
                      FULL_HEADER, *rows, "---PROFILEDATA---", ""])


POLLS = "".join([
    snapshot(1100, (0, 10, 1000, 1016, 0), (0, 11, 1017, 1034, 0), (4, 12, 1034, 1050, 0)),
    snapshot(1400, (0, 11, 1017, 1034, 1040), (4, 12, 1034, 1050, 1060), (8, 13, 1051, 23081016809750, 0), (0, 14, 1068, 1085, 0)),
    snapshot(2400, (0, 20, 2000, 2016, 0), (0, 21, 2017, 2034, 0)),
])
POLL_CLOCK = motion.VideoClock(0, 0)


def frame_ids(text: str) -> list[int]:
    return [row["FrameTimelineVsyncId"] for rows in motion.full_rows(text)[0].values() for _, row in sorted(rows.items())]


def row_ids(lines: list[str]) -> list[str]:
    return [re.search(r"vsync id (\d+)", line).group(1) for line in lines]


class MergedFramestatsTest(unittest.TestCase):
    def test_every_frame_of_overlapping_polls_is_kept_once_in_intended_order(self):
        self.assertEqual(frame_ids(motion.merge_dumps(POLLS)), [10, 11, 12, 13, 14, 20, 21])

    def test_a_later_read_of_a_frame_replaces_the_earlier_one_with_its_filled_columns(self):
        rows = next(iter(motion.full_rows(motion.merge_dumps(POLLS))[0].values()))
        self.assertEqual(rows[1017_000_000]["GpuCompleted"], 1040)

    def test_a_skipped_frame_stays_in_the_merge_and_out_of_the_timing(self):
        merged = motion.merge_dumps(POLLS)
        self.assertIn(13, frame_ids(merged))
        self.assertNotIn(1051, [start for start, _ in motion.parse_framestats(merged)])

    def test_the_merge_reads_back_as_the_same_frames_as_the_polls(self):
        self.assertEqual(motion.parse_framestats(motion.merge_dumps(POLLS)), motion.parse_framestats(POLLS))

    def test_the_merge_keeps_the_clock_of_the_first_poll(self):
        self.assertIn("Uptime: 1100 Realtime: 2100", motion.merge_dumps(POLLS))


class WindowRowsTest(unittest.TestCase):
    def rows(self, start: float, end: float) -> list[str]:
        return motion.window_rows(motion.merge_dumps(POLLS), POLL_CLOCK, start, end)

    def test_a_window_lists_the_frames_that_cover_it_with_their_times_and_flags(self):
        lines = self.rows(1.040, 1.060)
        self.assertEqual(row_ids(lines), ["10", "11", "12", "13", "14"])
        self.assertIn("1034.0 intended,    1050.0 completed,   16.0 ms, flags 4", lines[2])
        self.assertIn("flags 8 skipped", lines[3])
        self.assertIn("n/a completed", lines[3])
        self.assertIn("input +0.5 ms", lines[2])

    def test_a_window_inside_the_gap_between_polls_has_no_rows(self):
        self.assertEqual(self.rows(1.3, 1.5), ["    framestats_missing"])

    def test_a_window_outside_the_pass_has_no_rows(self):
        self.assertEqual(self.rows(30.0, 31.0), ["    framestats_missing"])

    def test_a_frame_that_started_before_the_window_and_ends_inside_it_is_listed(self):
        self.assertEqual(row_ids(self.rows(2.030, 2.031)), ["20", "21"])

    def test_rows_are_cut_at_the_cap_and_the_line_says_how_many_are_left(self):
        many = snapshot(5000, *[(0, n, 3000 + n * 8, 3000 + n * 8 + 10, 0) for n in range(60)])
        lines = motion.window_rows(motion.merge_dumps(many), POLL_CLOCK, 3.0, 3.5)
        self.assertEqual(len(lines), motion.FRAME_ROWS_MAX + 1)
        self.assertIn(motion.FULL_FILE, lines[-1])

    def test_the_times_are_on_the_video_clock(self):
        clock = motion.VideoClock(500, 0)
        self.assertIn("500.0 intended", motion.window_rows(motion.merge_dumps(POLLS), clock, 0.5, 0.5)[0])


class FindingFramesTest(unittest.TestCase):
    def test_the_gate_writes_the_merged_file_names_it_and_lists_rows_per_finding(self):
        found = [motion.Finding("transition", 1.0, 1.1), motion.Finding("jump", 1.040, 1.060, "RMS per frame 20")]
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / motion.FULL_FILE
            lines = motion.finding_frames(found, POLLS, POLL_CLOCK, path)
            self.assertEqual(frame_ids(path.read_text()), [10, 11, 12, 13, 14, 20, 21])
        self.assertEqual(lines[0], f"framestats: {motion.FULL_FILE}, 7 rows of 3 dumps")
        self.assertTrue(lines[1].startswith("  framestats rows for jump"))
        self.assertEqual(len([line for line in lines if "framestats rows for" in line]), 1)
        self.assertEqual(row_ids(lines[2:]), ["10", "11", "12", "13", "14"])

    def test_a_finding_in_a_gap_says_framestats_missing(self):
        with tempfile.TemporaryDirectory() as folder:
            lines = motion.finding_frames([motion.Finding("jump", 1.3, 1.5)], POLLS, POLL_CLOCK, Path(folder) / motion.FULL_FILE)
        self.assertEqual(lines[-1], "    framestats_missing")

    def test_without_a_clock_the_file_is_still_written_and_the_findings_are_not_placed(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / motion.FULL_FILE
            lines = motion.finding_frames([motion.Finding("jump", 1.0, 1.1)], POLLS, None, path)
            self.assertTrue(path.exists())
        self.assertIn("framestats_missing", lines[-1])


def gate_report(*findings: str, kinds: str = "", ok: bool = False) -> str:
    rows = ["video pass, under recording (never fails): frames 600", "  transition    1820-2310 ms  58 frames, change 735",
            "  expected flicker 100-200 ms (justified)"]
    rows += [f"  {finding}" for finding in findings]
    rows.append("motion_ok" if ok else f"motion_failed {kinds}".strip())
    return "\n".join(rows)


def finding(kind: str, start: int, end: int) -> str:
    return f"{kind:<11} {start:6}-{end} ms  RMS per frame 54"


class MotionCleanupTest(unittest.TestCase):
    def run_cleanup(self, setup: str) -> subprocess.CompletedProcess:
        return bash(
            shell_functions("motion_cleanup")
            + "adb() { :; }\nMOTION_MARK_TAG=t MOTION_PIDFILE=/dev/null\n" + setup + "\nmotion_cleanup\necho cleaned\n")

    def test_a_motion_killed_before_the_gate_array_exists_cleans_up_quietly(self):
        result = self.run_cleanup("")
        self.assertEqual(result.stdout.strip(), "cleaned")
        self.assertNotIn("unbound", result.stderr)

    def test_an_empty_gate_array_cleans_up_quietly(self):
        result = self.run_cleanup("MOTION_GATE=()")
        self.assertEqual(result.stdout.strip(), "cleaned")
        self.assertEqual(result.stderr, "")

    def test_the_running_gate_passes_are_killed(self):
        result = self.run_cleanup('sleep 30 & first=$!\nsleep 30 & second=$!\nMOTION_GATE=("$first" "$second")\n'
                                  'motion_cleanup\nwait "$first" "$second" || true\nkill -0 "$first" 2>/dev/null && echo alive')
        self.assertEqual(result.stdout.split(), ["cleaned"])


NAV_PREFIX = "com.android.internal.systemui.navbar"
NAV_SCRIPT_TAIL = (
    "".join(re.findall(r"^NAV_[A-Z0-9_]*=.*\n", ANDROID.read_text(), re.M))
    + "NAV_SETTLE_SECONDS=0\n"
    + shell_functions("motion_field", "apply_flow_nav", "record_nav_settings", "motion_cleanup")
    + "MOTION_MARK_TAG=t MOTION_PIDFILE=/dev/null\ntrap motion_cleanup EXIT\napply_flow_nav f\n"
)


class FlowNavTest(unittest.TestCase):
    def run_nav(self, flow_lines: str, overlays: list[str], mode: str = "0", serial: str = "") -> tuple[subprocess.CompletedProcess, list[str]]:
        tmp = Path(tempfile.mkdtemp())
        (tmp / "f").write_text(flow_lines)
        listing = "\\n".join(overlays)
        script = (
            f'MOTION_FLOWS="{tmp}"\nLOG="{tmp}/adb.log"\nANDROID_SERIAL={serial}\n'
            'die() { echo "$*" >&2; exit 1; }\n'
            f'adb() {{ echo "$*" >> "$LOG"; case "$*" in "shell cmd overlay list") printf "{listing}\\n" ;; '
            f'"shell settings get secure navigation_mode") echo {mode} ;; esac; }}\n'
            + NAV_SCRIPT_TAIL
        )
        done = bash(script)
        log = (tmp / "adb.log").read_text().splitlines() if (tmp / "adb.log").exists() else []
        return done, [line for line in log if line.startswith(("shell cmd overlay enable", "shell cmd overlay disable"))]

    def run_phone(self, overlays: list[str], settings: dict[str, str], gestural_restores: dict[str, str], mode_after: str = "0", lost_writes: int = 0) -> tuple[subprocess.CompletedProcess, list[str], dict[str, str]]:
        tmp = Path(tempfile.mkdtemp())
        (tmp / "f").write_text("nav: 3button\n")
        (tmp / "lost").write_text(f"{lost_writes}\n")
        store = tmp / "settings"
        store.mkdir()
        for name, value in settings.items():
            (store / name).write_text(value + "\n")
        listing = "\\n".join(overlays)
        restored = "".join(f'echo {value} > "{store}/{name}"; ' for name, value in gestural_restores.items())
        script = (
            f'MOTION_FLOWS="{tmp}"\nLOG="{tmp}/adb.log"\n'
            'die() { echo "$*" >&2; exit 1; }\n'
            'adb() { echo "$*" >> "$LOG"; set -- $*\n'
            f'  case "$*" in "shell cmd overlay list") printf "{listing}\\n" ;;\n'
            f'    *"enable-exclusive --category {NAV_PREFIX}.threebutton") echo {mode_after} > "{store}/secure.navigation_mode"; '
            f'[ ! -f "{store}/global.force_fsg_nav_bar" ] || echo 0 > "{store}/global.force_fsg_nav_bar" ;;\n'
            f'    *"enable-exclusive --category {NAV_PREFIX}.gestural") {restored}: ;;\n'
            f'    "shell settings get "*) cat "{store}/$4.$5" 2>/dev/null || echo null ;;\n'
            f'    "shell settings put "*) lost=$(cat "{tmp}/lost"); if [ "$lost" -gt 0 ]; then echo $((lost - 1)) > "{tmp}/lost"; '
            f'echo 0 > "{store}/$4.$5"; else echo "$6" > "{store}/$4.$5"; fi ;;\n'
            '  esac; }\n'
            + NAV_SCRIPT_TAIL
        )
        done = bash(script)
        log = (tmp / "adb.log").read_text().splitlines()
        puts = [line for line in log if line.startswith("shell settings put")]
        final = {path.name: path.read_text().strip() for path in store.iterdir()}
        return done, puts, final

    def gestural(self) -> list[str]:
        return [f"[ ] {NAV_PREFIX}.threebutton", f"[ ] {NAV_PREFIX}.transparent", f"[x] {NAV_PREFIX}.gestural"]

    def test_the_media_flows_ask_for_three_button_navigation_and_no_other_flow_does(self):
        asking = sorted(path.name for path in FLOWS.iterdir() if flow_field(path.name, "nav"))
        self.assertEqual(asking, ["clip-counter-pill", "media-dismiss", "media-dismiss-chaos", "media-flight"])
        for flow in asking:
            self.assertEqual(flow_field(flow, "nav"), "3button")

    def test_the_overlay_goes_to_three_buttons_and_the_original_one_comes_back(self):
        done, calls = self.run_nav("nav: 3button\n", self.gestural())
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(calls, [f"shell cmd overlay enable-exclusive --category {NAV_PREFIX}.threebutton",
                                 f"shell cmd overlay enable-exclusive --category {NAV_PREFIX}.gestural"])

    def test_a_phone_that_had_no_navigation_overlay_enabled_gets_the_three_button_one_disabled_again(self):
        done, calls = self.run_nav("nav: 3button\n", [f"[ ] {NAV_PREFIX}.threebutton", f"[ ] {NAV_PREFIX}.gestural"])
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(calls[-1], f"shell cmd overlay disable {NAV_PREFIX}.threebutton")

    def test_a_phone_with_the_gesture_choice_in_settings_gets_both_settings_written_back(self):
        none_enabled = [f"[ ] {NAV_PREFIX}.threebutton", f"[ ] {NAV_PREFIX}.transparent", f"[ ] {NAV_PREFIX}.gestural"]
        done, puts, final = self.run_phone(none_enabled, {"secure.navigation_mode": "2", "global.force_fsg_nav_bar": "1"}, {})
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(final, {"secure.navigation_mode": "2", "global.force_fsg_nav_bar": "1"})
        self.assertIn("shell settings put secure navigation_mode 2", puts)

    def test_a_phone_with_the_gesture_choice_in_settings_is_restored_after_an_abort_too(self):
        none_enabled = [f"[ ] {NAV_PREFIX}.threebutton", f"[ ] {NAV_PREFIX}.gestural"]
        done, puts, final = self.run_phone(none_enabled, {"secure.navigation_mode": "2", "global.force_fsg_nav_bar": "1"}, {}, mode_after="2")
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("motion_stopped", done.stderr)
        self.assertEqual(final, {"secure.navigation_mode": "2", "global.force_fsg_nav_bar": "1"})
        self.assertIn("shell settings put global force_fsg_nav_bar 1", puts)

    def test_settings_the_phone_rewrites_after_the_overlay_change_are_written_again(self):
        none_enabled = [f"[ ] {NAV_PREFIX}.threebutton", f"[ ] {NAV_PREFIX}.gestural"]
        done, puts, final = self.run_phone(none_enabled, {"secure.navigation_mode": "2", "global.force_fsg_nav_bar": "1"}, {}, lost_writes=2)
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(final, {"secure.navigation_mode": "2", "global.force_fsg_nav_bar": "1"})
        self.assertEqual(len(puts), 4)

    def test_a_setting_the_phone_does_not_have_is_not_written(self):
        none_enabled = [f"[ ] {NAV_PREFIX}.threebutton", f"[ ] {NAV_PREFIX}.gestural"]
        done, puts, final = self.run_phone(none_enabled, {"secure.navigation_mode": "2"}, {})
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(final, {"secure.navigation_mode": "2"})
        self.assertEqual(puts, ["shell settings put secure navigation_mode 2"])

    def test_the_gestural_overlay_phone_writes_no_settings_when_the_overlay_brings_them_back(self):
        done, puts, final = self.run_phone(self.gestural(), {"secure.navigation_mode": "2"}, {"secure.navigation_mode": "2"})
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(puts, [])
        self.assertEqual(final, {"secure.navigation_mode": "2"})

    def test_a_flow_without_the_line_leaves_the_navigation_alone(self):
        done, calls = self.run_nav("demo: Regular\n", self.gestural(), mode="2")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(calls, [])

    def test_a_flow_without_the_line_stops_on_a_phone_left_in_three_button_navigation(self):
        done, calls = self.run_nav("demo: Regular\n", self.gestural(), mode="0")
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("would run hollow", done.stderr)
        self.assertEqual(calls, [])

    def test_the_portrait_lock_is_put_back_after_the_app_launch_and_after_the_setup(self):
        body = shell_functions("motion_open")
        self.assertLess(body.index('demo "${options[@]}"'), body.index("hold_portrait"))
        self.assertLess(body.index("record_steps"), body.rindex("hold_portrait"))
        self.assertIn("accelerometer_rotation 0", shell_functions("hold_portrait"))

    def test_every_pass_opens_with_the_notification_shade_collapsed(self):
        self.assertIn("adb shell cmd statusbar collapse", shell_functions("motion_open"))

    def test_an_emulator_keeps_whatever_navigation_it_has(self):
        done, calls = self.run_nav("demo: Regular\n", self.gestural(), mode="0", serial="emulator-5554")
        self.assertEqual(done.returncode, 0, done.stderr)

    def test_a_phone_without_the_overlay_stops_the_run_and_changes_nothing(self):
        done, calls = self.run_nav("nav: 3button\n", [f"[x] {NAV_PREFIX}.gestural"])
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("motion_stopped", done.stderr)
        self.assertEqual(calls, [])

    def test_an_unknown_mode_stops_the_run(self):
        done, calls = self.run_nav("nav: 2button\n", self.gestural())
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("motion_stopped", done.stderr)
        self.assertEqual(calls, [])

    def test_a_mode_that_stays_gestural_stops_the_run_and_the_cleanup_still_restores(self):
        done, calls = self.run_nav("nav: 3button\n", self.gestural(), mode="2")
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("motion_stopped", done.stderr)
        self.assertEqual(calls, [f"shell cmd overlay enable-exclusive --category {NAV_PREFIX}.threebutton",
                                 f"shell cmd overlay enable-exclusive --category {NAV_PREFIX}.gestural"])

    def test_the_cleanup_restores_the_navigation_and_the_run_applies_it_under_that_cleanup(self):
        source = ANDROID.read_text()
        self.assertIn("$MOTION_NAV_RESTORE", shell_functions("motion_cleanup"))
        self.assertRegex(source, r'RESTORE_ON_EXIT="motion_cleanup;"\n  apply_flow_nav "\$flow"')


ABORT_STUBS = r"""
die() { echo "error: $*" >&2; exit 1; }
adb() { case "$*" in "exec-out screencap -p") printf PNG ;; *"settings get"*) echo 120 ;; esac; }
uv() {
  case "$*" in
    *android-ui.py*) echo "Close||[1,2][3,4]" ;;
    *"motion.py timing"*) echo "timing of ${#MOTION_TIMING_FILES[@]} runs"; echo motion_ok ;;
    *"motion.py gate"*) sleep 0.3; echo "gate finding"; echo motion_ok ;;
    *"motion.py votes"*) echo "votes of $(( $# - 4 )) reports"; echo motion_ok ;;
  esac
}
nice() { shift 2; "$@"; }
phase_mark() { :; }
motion_field() { :; }
motion_flow() { STEPS=(a b); }
require_unit_animation_scales() { :; }
require_r8_install() { :; }
apply_flow_nav() { :; }
phone_name() { echo testphone; }
installed_source() { echo "abc head"; }
motion_pass() {
  local dir=$1 mode=$2
  rm -rf "$dir" && mkdir -p "$dir"
  MOTION_PROGRESS=${dir#"$MOTION_OUT/"} MOTION_STEP=""
  : > "$dir/framestats.txt"
  [ "$mode" != record ] || { : > "$dir/real.mp4"; : > "$dir/slow.mp4"; }
  [ "$dir" != "$MOTION_OUT/$STOP_AT" ] || { MOTION_STEP='no element "Close"'; die "no element with text or description \"Close\""; }
}
"""


class AbortReportTest(unittest.TestCase):
    def run_motion(self, stop_at: str, *args: str) -> tuple[subprocess.CompletedProcess, Path]:
        tmp = Path(tempfile.mkdtemp())
        script = (
            ABORT_STUBS
            + shell_functions("motion", "motion_cleanup")
            + f"OUT={tmp}/unsynced/android/motion MAIN_ROOT={tmp} ROOT={tmp} STOP_AT={stop_at} ANDROID_SERIAL=emulator-1\n"
            + f"INSTALLED={tmp}/inst MOTION_FLOWS={tmp}/flows MOTION_RUNS=3 MOTION_VIDEO_RUNS=1 MOTION_FAILED_EXIT=3\n"
            + "MOTION_SLOW_FRAME_MS=25 MOTION_MARK_TAG=t MOTION_PIDFILE=/dev/null\n"
            + f"echo flow > {tmp}/inst.motion-warm\n"
            + "trap 'motion_cleanup' EXIT\n"
            + "motion f " + " ".join(args) + "\n"
        )
        return bash(script), tmp / "unsynced/android/motion/testphone/f"

    def test_a_step_that_fails_in_the_third_timing_run_still_prints_the_two_finished_runs(self):
        done, _ = self.run_motion("run-3", "-n", "3")
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn("timing of 2 runs", done.stdout)
        self.assertIn('motion_aborted: pass', done.stdout)
        self.assertNotIn("unbound", done.stderr)

    def test_the_aborted_line_names_the_pass_and_the_step(self):
        done, _ = self.run_motion("run-2", "-n", "3")
        self.assertIn('motion_aborted: pass run-2 step "no element "Close""', done.stdout)

    def test_a_failure_in_the_first_run_prints_the_aborted_line_without_a_timing(self):
        done, _ = self.run_motion("run-1", "-n", "3")
        self.assertEqual(done.returncode, 1)
        self.assertIn("motion_aborted: pass run-1", done.stdout)
        self.assertNotIn("timing of", done.stdout)

    def test_a_failed_video_pass_keeps_the_gate_of_the_finished_one_and_the_timing(self):
        done, _ = self.run_motion("video/run-2", "-n", "2", "--video-runs", "3")
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn("timing of 2 runs", done.stdout)
        self.assertIn("votes of 1 reports", done.stdout)
        self.assertIn("motion_aborted: pass video/run-2", done.stdout)

    def test_the_stopped_run_saves_the_screen_and_the_ui_rows_and_names_the_folder(self):
        done, out = self.run_motion("run-2", "-n", "3")
        self.assertEqual((out / "abort/screen.png").read_text(), "PNG")
        self.assertIn("Close", (out / "abort/ui.txt").read_text())
        self.assertIn(f"abort: {out}/abort", done.stdout)
        self.assertIn("motion_aborted", (out / "report.txt").read_text())

    def test_a_finished_run_prints_no_aborted_line(self):
        done, out = self.run_motion("none", "-n", "2")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertNotIn("motion_aborted", done.stdout)
        self.assertFalse((out / "abort").exists())


class StepShotTest(unittest.TestCase):
    def run_shot(self, setup: str) -> subprocess.CompletedProcess:
        return bash(
            'adb() { printf PNG; }\n' + shell_functions("motion_step_shot") + setup)

    def test_a_shot_step_saves_the_screencap_under_the_pass_dir(self):
        tmp = Path(tempfile.mkdtemp())
        done = self.run_shot(f"MOTION_SHOT_DIR={tmp}/run-1/shots\nmotion_step_shot opened\n")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual((tmp / "run-1/shots/opened.png").read_text(), "PNG")

    def test_a_shot_step_outside_a_motion_pass_is_skipped_with_a_note(self):
        done = self.run_shot("motion_step_shot opened\n")
        self.assertEqual(done.returncode, 0)
        self.assertIn("shot_skipped name=opened", done.stderr)

    def test_a_named_shot_needs_no_pause_before_it_like_a_wait(self):
        lines = [line for line in ANDROID.read_text().splitlines() if line.startswith(("is_number()", "is_lookup_step()"))]
        done = bash("\n".join(lines) + "\nis_lookup_step shot:a && echo lookup\nis_lookup_step Close && echo lookup\n")
        self.assertEqual(done.stdout.split(), ["lookup"])

    def test_a_flow_step_list_with_a_shot_runs_the_other_steps_around_it(self):
        tmp = Path(tempfile.mkdtemp())
        script = (
            'die() { echo "error: $*" >&2; exit 1; }\nadb() { printf PNG; }\nstep_pause() { :; }\nrequire_app_screen() { :; }\n'
            + shell_functions("record_steps", "motion_step_shot")
            + f"MOTION_SHOT_DIR={tmp}/shots\nrecord_steps wait:0 shot:before wait:0 shot:after\necho \"$MOTION_STEP\"\n")
        done = bash(script)
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(sorted(p.name for p in (tmp / "shots").iterdir()), ["after.png", "before.png"])
        self.assertEqual(done.stdout.strip(), "shot:after")


class HoldCheckTest(unittest.TestCase):
    def run_hold(self, serial_given: str, held: str, *command: str, devices: str = "") -> subprocess.CompletedProcess:
        quoted = " ".join(f"'{part}'" for part in command)
        return bash(
            shell_functions("hold_check")
            + f"adb() {{ printf 'List of devices attached\\n{devices}'; }}\n"
            + f"SERIAL_GIVEN='{serial_given}' ANDROID_SERIAL='{held}'\nhold_check hold -- {quoted}\necho allowed\n")

    def test_a_nested_command_that_sets_another_serial_is_refused_with_exit_2(self):
        result = self.run_hold("1", "emulator-5564", "env", "ANDROID_SERIAL=1B2C", "tools/run/android", "motion", "x")
        self.assertEqual(result.returncode, 2)
        self.assertIn("ANDROID_SERIAL=1B2C", result.stderr)
        self.assertNotIn("allowed", result.stdout)

    def test_a_serial_set_inside_a_shell_string_is_refused(self):
        result = self.run_hold("1", "emulator-5564", "bash", "-c", "ANDROID_SERIAL=1B2C tools/run/android install")
        self.assertEqual(result.returncode, 2)

    def test_the_same_serial_is_allowed(self):
        result = self.run_hold("1", "1B2C", "env", "ANDROID_SERIAL=1B2C", "tools/run/android", "motion", "x")
        self.assertEqual(result.returncode, 0)
        self.assertIn("allowed", result.stdout)

    def test_a_script_that_exports_another_serial_is_refused(self):
        with tempfile.TemporaryDirectory() as folder:
            script = Path(folder) / "job.sh"
            script.write_text("#!/bin/bash\nexport ANDROID_SERIAL=1B2C\ndev/android motion x\n")
            result = self.run_hold("1", "emulator-5564", str(script))
        self.assertEqual(result.returncode, 2)
        self.assertIn("job.sh sets ANDROID_SERIAL=1B2C", result.stderr)

    def test_no_serial_with_two_devices_attached_is_refused(self):
        result = self.run_hold("", "emulator-5564", "tools/run/android", "motion", "x", devices="emulator-5564\\tdevice\\n1B2C\\tdevice\\n")
        self.assertEqual(result.returncode, 2)
        self.assertIn("more than one device", result.stderr)

    def test_no_serial_with_one_device_is_allowed(self):
        result = self.run_hold("", "emulator-5564", "tools/run/android", "motion", "x", devices="emulator-5564\\tdevice\\n")
        self.assertEqual(result.returncode, 0)

    def test_a_given_serial_with_two_devices_attached_is_allowed(self):
        result = self.run_hold("1", "1B2C", "tools/run/android", "motion", "x", devices="emulator-5564\\tdevice\\n1B2C\\tdevice\\n")
        self.assertEqual(result.returncode, 0)

    def test_the_check_runs_before_the_lock_is_taken(self):
        text = ANDROID.read_text()
        self.assertLess(text.index('|| hold_check "$@"'), text.index('|| take_lock "$@"'))


class VideoVotesTest(unittest.TestCase):
    def verdict(self, reports: list[str]) -> list[str]:
        return motion.votes(reports)

    def test_a_finding_in_one_of_five_runs_is_a_note_and_the_flow_passes(self):
        clean = gate_report(ok=True)
        lines = self.verdict([clean, gate_report(finding("jump", 4100, 4110), kinds="finding_jump"), clean, clean, clean])
        self.assertEqual(lines[-1], "motion_ok")
        self.assertTrue(any("note: finding_jump 4100-4110 ms in 1 of 5 video runs (2)" in line for line in lines))

    def test_a_finding_in_three_of_five_runs_fails_and_names_the_runs(self):
        shown = gate_report(finding("jump", 4100, 4110), kinds="finding_jump")
        near = gate_report(finding("jump", 4180, 4195), kinds="finding_jump")
        clean = gate_report(ok=True)
        lines = self.verdict([shown, clean, near, shown, clean])
        self.assertEqual(lines[-1], "motion_failed finding_jump")
        self.assertTrue(any(line.startswith("  voted jump") and "3 of 5 runs (1 3 4)" in line for line in lines))

    def test_spans_far_apart_in_three_runs_do_not_vote_together(self):
        runs = [gate_report(finding("jump", start, start + 10), kinds="finding_jump") for start in (1000, 3000, 6000)]
        lines = self.verdict(runs + [gate_report(ok=True)] * 2)
        self.assertEqual(lines[-1], "motion_ok")
        self.assertEqual(sum("note: finding_jump" in line for line in lines), 3)

    def test_kinds_are_counted_apart(self):
        jump = gate_report(finding("jump", 4100, 4110), kinds="finding_jump")
        flicker = gate_report(finding("flicker", 4100, 4110), kinds="finding_flicker")
        lines = self.verdict([jump, flicker, jump, flicker, gate_report(ok=True)])
        self.assertEqual(lines[-1], "motion_ok")

    def test_a_single_pass_is_judged_as_the_gate_judged_it(self):
        self.assertEqual(self.verdict([gate_report(finding("jump", 4100, 4110), kinds="finding_jump")])[-1], "motion_failed finding_jump")
        self.assertEqual(self.verdict([gate_report(ok=True)])[-1], "motion_ok")

    def test_an_excused_finding_never_votes(self):
        lines = self.verdict([gate_report("expected jump 4100-4110 ms (justified)", ok=True)] * 3)
        self.assertEqual(lines[-1], "motion_ok")

    def test_no_motion_in_most_runs_fails(self):
        broken = gate_report(kinds="no_motion")
        self.assertEqual(self.verdict([broken, broken, gate_report(ok=True)])[-1], "motion_failed no_motion")

    def test_a_missing_report_is_a_gate_error(self):
        self.assertEqual(self.verdict(["", ""])[-1], "motion_failed gate_error")

    def marked(self, origin: int, *findings: str, kinds: str = "") -> str:
        lines = gate_report(*findings, kinds=kinds, ok=not findings).splitlines()
        return "\n".join(lines[:1] + [f"first action mark: {origin} ms"] + lines[1:])

    def test_the_same_flicker_in_passes_that_start_their_steps_at_other_times_is_one_finding(self):
        origins = (4802, 4811, 4836, 4878, 5307)
        runs = [self.marked(at, finding("flicker", at + 50, at + 52), kinds="finding_flicker") for at in origins]
        lines = self.verdict(runs)
        self.assertEqual(lines[-1], "motion_failed finding_flicker")
        self.assertTrue(any("voted flicker 4852-5359 ms in 5 of 5 runs (1 2 3 4 5), +50..+52 ms after the first action mark" in line for line in lines))
        self.assertFalse(any("note:" in line for line in lines))

    def test_three_of_five_passes_far_apart_in_video_time_still_reach_the_majority(self):
        clean = self.marked(4000)
        runs = [self.marked(at, finding("jump", at + 50, at + 60), kinds="finding_jump") for at in (4000, 5000, 6500)]
        lines = self.verdict([runs[0], clean, runs[1], clean, runs[2]])
        self.assertEqual(lines[-1], "motion_failed finding_jump")
        self.assertTrue(any(line.startswith("  voted jump") and "3 of 5 runs (1 3 5)" in line for line in lines))

    def test_findings_at_different_places_of_the_transition_do_not_vote_together(self):
        runs = [self.marked(at, finding("jump", at + off, at + off + 10), kinds="finding_jump")
                for at, off in ((4000, 50), (4000, 700), (4000, 1500))]
        lines = self.verdict(runs + [self.marked(4000)] * 2)
        self.assertEqual(lines[-1], "motion_ok")
        self.assertEqual(sum("note: finding_jump" in line for line in lines), 3)

    def test_the_note_carries_the_absolute_span_and_the_offset(self):
        lines = self.verdict([self.marked(4802, finding("flicker", 4852, 4854), kinds="finding_flicker")] + [self.marked(4800)] * 4)
        self.assertEqual(lines[-1], "motion_ok")
        self.assertTrue(any("note: finding_flicker 4852-4854 ms in 1 of 5 video runs (1), +50..+52 ms after the first action mark" in line for line in lines))

    def test_a_pass_without_a_mark_keeps_comparing_by_video_time(self):
        runs = [gate_report(finding("jump", 4100, 4110), kinds="finding_jump") for _ in range(3)]
        self.assertEqual(self.verdict(runs)[-1], "motion_failed finding_jump")
        self.assertFalse(any("after the first action mark" in line for line in self.verdict(runs)))

    def test_the_gate_prints_the_first_action_mark_on_the_video_clock(self):
        marks = marks_at(("route_push", 2120), ("", 2400), ("card_toggle", 5000), ("", 5300))
        self.assertEqual(motion.first_mark_lines(marks, VIDEO_CLOCK), ["first action mark: 2120 ms"])
        self.assertEqual(motion.first_mark_lines("", VIDEO_CLOCK), [])

    def test_the_first_mark_line_is_read_by_the_votes(self):
        line = motion.first_mark_lines(marks_at(("route_push", 2120), ("", 2400)), VIDEO_CLOCK)[0]
        self.assertTrue(motion.FIRST_MARK_LINE.match(line))

    def test_the_flag_is_in_the_usage_and_the_shell_reads_the_votes(self):
        body = shell_functions("motion")
        self.assertIn("--video-runs", body)
        self.assertIn('motion.py" votes', body)


HAS_MAGICK = shutil.which("magick") is not None
SCALE0_STUBS = r"""
die() { echo "error: $*" >&2; exit 1; }
adb() {
  echo "$*" >> "$LOG"
  case "$*" in
    "shell settings get global "*) echo 1.0 ;;
    "shell settings put global "*) echo "$6" > "$TMP/scale" ;;
  esac
}
uv() { :; }
phase_mark() { :; }
motion_field() { [ "$2" != after-tap ] || echo "${AFTER_TAP-Details}"; }
motion_flow() { STEPS=(a b); }
parse_steps() { STEPS=(); [ -z "$1" ] || STEPS=("$1"); }
require_unit_animation_scales() { echo "require $*" >> "$LOG"; }
require_r8_install() { :; }
apply_flow_nav() { :; }
phone_name() { echo testphone; }
installed_source() { echo "abc head"; }
motion_open() { echo open >> "$LOG"; }
record_steps() {
  echo "steps $*" >> "$LOG"
  [ "$*" != Details ] || touch "$TMP/tapped"
  [ "$(cat "$TMP/scale")" != 0 ] || [ "$*" != "a b" ] || [ -z "${DIE_AT_ZERO-}" ] || { MOTION_STEP=b; die "no element"; }
  [ "$*" != Details ] || [ -z "${TAP_FAILS-}" ] || die "no element Details"
}
motion_step_shot() {
  mkdir -p "$MOTION_SHOT_DIR"
  local scale=$(cat "$TMP/scale") name=$1
  [ "$name" != after-tap ] || scale=tap
  cp "$TMP/img-$scale.png" "$MOTION_SHOT_DIR/$name.png"
}
"""


def png(path: Path, size: str = "100x100", block: int = 0) -> None:
    command = ["magick", "-size", size, "xc:white"]
    if block:
        command += ["-fill", "black", "-draw", f"rectangle 0,0 {block - 1},99"]
    subprocess.run(command + [str(path)], check=True)


@unittest.skipUnless(HAS_MAGICK, "needs ImageMagick")
class ImageDiffTest(unittest.TestCase):
    def percent(self, first: dict, second: dict) -> float:
        tmp = Path(tempfile.mkdtemp())
        png(tmp / "a.png", **first)
        png(tmp / "b.png", **second)
        script = ("MOTION_SCALE0_FUZZ=3%\n" + shell_functions("image_diff_percent") + f'image_diff_percent {tmp}/a.png {tmp}/b.png\n')
        done = bash(script)
        self.assertEqual(done.returncode, 0, done.stderr)
        return float(done.stdout)

    def test_equal_images_differ_by_nothing(self):
        self.assertEqual(self.percent({}, {}), 0.0)

    def test_a_tenth_of_the_picture_changed_reads_ten_percent(self):
        self.assertAlmostEqual(self.percent({}, {"block": 10}), 10.0, places=2)

    def test_images_of_different_sizes_read_as_all_different(self):
        self.assertEqual(self.percent({}, {"size": "100x90"}), 100.0)

    def test_pixels_at_the_edge_of_the_fuzz_read_as_a_small_share_not_as_all_different(self):
        tmp = Path(tempfile.mkdtemp())
        png(tmp / "a.png")
        subprocess.run(["magick", "-size", "100x100", "xc:white", "-fill", "rgb(243,243,243)", "-draw", "rectangle 0,0,9,99", str(tmp / "b.png")], check=True)
        script = "MOTION_SCALE0_FUZZ=3%\n" + shell_functions("image_diff_percent") + f"image_diff_percent {tmp}/a.png {tmp}/b.png\n"
        done = bash(script)
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertLess(float(done.stdout), 1.0)


@unittest.skipUnless(HAS_MAGICK, "needs ImageMagick")
class ScalesZeroTest(unittest.TestCase):
    def run_motion(self, *args: str, normal: int = 0, zero: int = 0, tapped: int = 20, env: str = "", flow: str = "") -> tuple[subprocess.CompletedProcess, Path]:
        tmp = Path(tempfile.mkdtemp())
        png(tmp / "img-1.0.png", block=normal)
        png(tmp / "img-0.png", block=zero)
        png(tmp / "img-tap.png", block=zero + tapped)
        script = (
            SCALE0_STUBS
            + shell_functions("motion", "motion_cleanup", "motion_scales_zero", "motion_scale_pass", "image_diff_percent",
                              "scale0_say", "save_animation_scales", "set_animation_scales")
            + f"TMP={tmp} LOG={tmp}/log ROOT={tmp} MAIN_ROOT={tmp} INSTALLED={tmp}/inst MOTION_FLOWS={tmp}/flows\n"
            + "ANIMATION_SCALES='animator_duration_scale transition_animation_scale window_animation_scale'\n"
            + "MOTION_SCALE0_FUZZ=3% MOTION_SCALE0_MAX_PERCENT=0.05 MOTION_SCALE0_TAP_MIN_PERCENT=1 MOTION_SETTLE_SECONDS=0\n"
            + "MOTION_RUNS=3 MOTION_VIDEO_RUNS=1 MOTION_BASELINE_RUNS=5 MOTION_FAILED_EXIT=3 MOTION_MARK_TAG=t MOTION_PIDFILE=/dev/null ANDROID_SERIAL=emulator-1\n"
            + f"{env}\ntrap motion_cleanup EXIT\nmotion f {' '.join(args)}\n")
        done = bash(script)
        return done, tmp

    def puts(self, tmp: Path) -> list[str]:
        return [line.split()[-1] for line in (tmp / "log").read_text().splitlines() if line.startswith("shell settings put global")]

    def test_the_flag_runs_the_flow_at_scale_one_and_at_zero_and_both_screens_are_saved(self):
        done, tmp = self.run_motion("--scales-zero")
        self.assertEqual(done.returncode, 0, done.stderr)
        out = tmp / "unsynced/android/motion/testphone/f-scale0"
        self.assertTrue((out / "scale-1/shots/end.png").exists())
        self.assertTrue((out / "scale-0/shots/end.png").exists())
        self.assertEqual(self.puts(tmp)[:6], ["1.0"] * 3 + ["0"] * 3)

    def test_matching_ends_and_a_tap_that_changes_the_screen_print_the_three_verdicts(self):
        done, tmp = self.run_motion("--scales-zero")
        lines = done.stdout.splitlines()
        self.assertRegex(lines[0], r"^scale0_equal 0\.0000 \S+scale-1/shots/end\.png \S+scale-0/shots/end\.png$")
        self.assertRegex(lines[1], r"^scale0_tap_ok 20\.0000 \S+scale-0/shots/end\.png \S+after-tap\.png$")
        self.assertEqual(lines[2], "scale0_ok")
        self.assertIn("scale0_ok", (tmp / "unsynced/android/motion/testphone/f-scale0/report.txt").read_text())

    def test_the_tap_runs_after_the_end_shot_of_the_zero_pass(self):
        done, tmp = self.run_motion("--scales-zero")
        steps = [line for line in (tmp / "log").read_text().splitlines() if line.startswith("steps")]
        self.assertEqual(steps, ["steps a b", "steps a b", "steps Details"])

    def test_ends_that_differ_fail_with_the_percent_and_both_paths_and_exit_with_the_failed_code(self):
        done, _ = self.run_motion("--scales-zero", zero=5, tapped=0)
        self.assertEqual(done.returncode, 3)
        self.assertRegex(done.stdout, r"scale0_differs 5\.0000 \S+scale-1/shots/end\.png \S+scale-0/shots/end\.png")
        self.assertIn("scale0_failed equal tap", done.stdout)

    def test_a_tap_that_changes_nothing_is_a_failed_tap(self):
        done, _ = self.run_motion("--scales-zero", tapped=0)
        self.assertEqual(done.returncode, 3)
        self.assertIn("scale0_equal", done.stdout)
        self.assertRegex(done.stdout, r"scale0_tap_failed 0\.0000 ")
        self.assertIn("scale0_failed tap", done.stdout)

    def test_a_tap_step_that_finds_no_element_is_a_failed_tap_and_the_run_goes_on(self):
        done, _ = self.run_motion("--scales-zero", env="TAP_FAILS=1")
        self.assertEqual(done.returncode, 3)
        self.assertRegex(done.stdout, r"scale0_tap_failed \S+ \S+ \S+ step_status=1")

    def test_the_saved_scales_come_back_when_the_run_ends(self):
        done, tmp = self.run_motion("--scales-zero")
        self.assertEqual(self.puts(tmp)[-3:], ["1.0"] * 3)

    def test_the_saved_scales_come_back_when_a_step_aborts_the_run(self):
        done, tmp = self.run_motion("--scales-zero", env="DIE_AT_ZERO=1")
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn("motion_aborted: pass scale-0", done.stdout)
        self.assertEqual(self.puts(tmp)[-3:], ["1.0"] * 3)

    def test_a_flow_without_an_after_tap_line_stops_before_any_setting_changes(self):
        done, tmp = self.run_motion("--scales-zero", env="AFTER_TAP=")
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("after-tap", done.stderr)
        self.assertEqual(self.puts(tmp), [])

    def test_the_mode_runs_no_timing_pass_and_skips_the_refresh_rate_check(self):
        done, tmp = self.run_motion("--scales-zero")
        log = (tmp / "log").read_text()
        self.assertIn("require --unpinned", log)
        self.assertNotIn("screenrecord", log)
        self.assertNotIn("motion_ok", done.stdout)

    def test_the_mode_does_not_combine_with_a_baseline(self):
        done, _ = self.run_motion("--scales-zero", "--baseline")
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("do not combine", done.stderr)

    def test_the_cleanup_writes_the_saved_scales_back(self):
        log = Path(tempfile.mkdtemp()) / "log"
        done = bash(
            f'adb() {{ echo "$*" >> {log}; }}\n' + shell_functions("motion_cleanup")
            + "MOTION_MARK_TAG=t MOTION_PIDFILE=/dev/null\nMOTION_SCALES_RESTORE='a=1.0 b=1.0 '\nmotion_cleanup\n")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn("shell settings put global a 1.0", log.read_text())
        self.assertIn("shell settings put global b 1.0", log.read_text())


class ScalesZeroFlowsTest(unittest.TestCase):
    def test_the_four_flows_of_task_10_3_name_a_follow_up_tap(self):
        for flow in ("room-switch", "editor-open", "media-flight", "card-toggle"):
            self.assertTrue(flow_field(flow, "after-tap"), flow)


class RunSummaryTest(unittest.TestCase):
    def test_a_kept_result_reads_as_its_verdict_and_one_column_per_measure_across_runs(self):
        out = Path(tempfile.mkdtemp()) / "pixel-6-pro" / "card-pill@b45"
        out.mkdir(parents=True)
        (out / "timing.txt").write_text(
            "build: abc123 head\n"
            "  run 1: frames 229, frame time ms p50 9.8 p90 11.9 max 23.5, hitches 0, freezes 0, dropped vsyncs 8, longest present gap 42 ms, drops 1, follow 29 ms, rest 456 ms, inside 3 action marks\n"
            "  run 2: frames 230, frame time ms p50 10.4 p90 11.9 max 20.3, hitches 1, freezes 0, dropped vsyncs 7, longest present gap 40 ms, drops 2, follow 28 ms, rest 453 ms, inside 3 action marks\n"
            "  median: frames 230, hitches 0\n  as a budget line: budget pixel-6-pro: hitches=0\nmotion_ok\n")
        (out / "report.txt").write_text("motion_failed finding_flicker\n")
        (out / "sf.txt").write_text("sf_dropped 0 in 3 action marks\n")
        lines = motion.run_summary(out)
        self.assertEqual("pixel-6-pro/card-pill@b45  motion_failed finding_flicker  sf_dropped 0 in 3 action marks  build abc123 head", lines[0])
        self.assertEqual("  runs hitches 0,1  freezes 0,0  dropped vsyncs 8,7  drops 1,2  follow 29,28  rest 456,453  p50 9.8,10.4", lines[1])
        self.assertEqual(["  median: frames 230, hitches 0", "  as a budget line: budget pixel-6-pro: hitches=0"], lines[2:])

    def test_a_run_that_never_finished_says_so(self):
        out = Path(tempfile.mkdtemp()) / "phone" / "flow"
        out.mkdir(parents=True)
        self.assertIn("no verdict", motion.run_summary(out)[0])


if __name__ == "__main__":
    unittest.main()
