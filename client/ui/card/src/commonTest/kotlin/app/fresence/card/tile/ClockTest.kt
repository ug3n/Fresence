package app.fresence.card.tile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import fresence.content.v1.Form
import kotlinx.datetime.LocalTime
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClockTest {
    @Test
    fun narrowTilesStackTheDigitsInEveryForm() {
        assertEquals(ClockLayout.STACKED, clockLayout(Form.FORM_CLOCK, 1, 1))
        assertEquals(ClockLayout.STACKED, clockLayout(Form.FORM_CLOCK, 1, 2))
        assertEquals(ClockLayout.STACKED, clockLayout(Form.FORM_DAY, 1, 1))
    }

    @Test
    fun oneRowClockTilesPutTheTimeOnOneLine() {
        assertEquals(ClockLayout.ROW, clockLayout(Form.FORM_CLOCK, 2, 1))
        assertEquals(ClockLayout.ROW, clockLayout(Form.FORM_CLOCK, 3, 1))
        assertEquals(ClockLayout.ROW, clockLayout(Form.FORM_CLOCK, 4, 1))
    }

    @Test
    fun clockTilesOfTwoRowsStackHoursOverMinutesAndWideOnesWidenThem() {
        assertEquals(ClockLayout.STACKED, clockLayout(Form.FORM_CLOCK, 2, 2))
        assertEquals(ClockLayout.STACKED, clockLayout(Form.FORM_CLOCK, 2, 4))
        assertEquals(ClockLayout.STACKED, clockLayout(Form.FORM_CLOCK, 3, 4))
        assertEquals(ClockLayout.WIDE, clockLayout(Form.FORM_CLOCK, 3, 2))
        assertEquals(ClockLayout.WIDE, clockLayout(Form.FORM_CLOCK, 4, 2))
    }

    @Test
    fun widgetsWithoutAFormKeepTheClockForm() {
        assertEquals(clockLayout(Form.FORM_CLOCK, 2, 2), clockLayout(null, 2, 2))
        assertEquals(clockLayout(Form.FORM_CLOCK, 4, 2), clockLayout(null, 4, 2))
    }

    @Test
    fun dayRowsAndCornerCarryTheDayBar() {
        assertEquals(ClockLayout.DAY_ROW_SHORT, clockLayout(Form.FORM_DAY, 2, 1))
        assertEquals(ClockLayout.DAY_ROW_SHORT, clockLayout(Form.FORM_DAY, 3, 1))
        assertEquals(ClockLayout.DAY_ROW_LONG, clockLayout(Form.FORM_DAY, 4, 1))
        assertEquals(ClockLayout.DAY_CORNER, clockLayout(Form.FORM_DAY, 2, 2))
    }

    @Test
    fun dayShowsSegmentsFromThreeColumnsOrThreeRows() {
        assertEquals(ClockLayout.SIDE_BY_SIDE, clockLayout(Form.FORM_DAY, 3, 2))
        assertEquals(ClockLayout.SIDE_BY_SIDE, clockLayout(Form.FORM_DAY, 4, 2))
        assertEquals(ClockLayout.TALL, clockLayout(Form.FORM_DAY, 2, 3))
        assertEquals(ClockLayout.TALL, clockLayout(Form.FORM_DAY, 2, 4))
        assertEquals(ClockLayout.TALL, clockLayout(Form.FORM_DAY, 3, 4))
    }

    @Test
    fun faceShowsTheDialOnANarrowTileTheSweepOnASquareOneAndDigitsOnAWideOne() {
        assertEquals(ClockLayout.FACE_DIAL, clockLayout(Form.FORM_FACE, 1, 1))
        assertEquals(ClockLayout.FACE_DIAL, clockLayout(Form.FORM_FACE, 1, 2))
        assertEquals(ClockLayout.ROW, clockLayout(Form.FORM_FACE, 2, 1))
        assertEquals(ClockLayout.ROW, clockLayout(Form.FORM_FACE, 3, 1))
        assertEquals(ClockLayout.WIDE, clockLayout(Form.FORM_FACE, 3, 2))
        assertEquals(ClockLayout.FACE_COLUMN, clockLayout(Form.FORM_FACE, 2, 2))
        assertEquals(ClockLayout.FACE_COLUMN, clockLayout(Form.FORM_FACE, 2, 3))
    }

    @Test
    fun sweepFaceDigitsNeverSitOnAHandAtAnyMinute() {
        listOf(Size(160f, 160f), Size(160f, 240f)).forEach { tile ->
            val center = Offset(tile.width / 2, tile.height / 2)
            for (minute in 0 until 12 * 60) {
                val time = LocalTime(minute / 60, minute % 60)
                val spot = sweepTimeSpot(time, tile, pad = 10f, clearance = 4f)
                assertTrue(spot.left >= 0f && spot.top >= 0f && spot.right <= tile.width && spot.bottom <= tile.height, "$time spot $spot")
                sweepHands(time, tile.minDimension).forEach { hand ->
                    val nearest = (0..200).minOf { step ->
                        val point = center + handTip(hand.turns, hand.length * step / 200)
                        val dx = maxOf(spot.left - point.x, 0f, point.x - spot.right)
                        val dy = maxOf(spot.top - point.y, 0f, point.y - spot.bottom)
                        sqrt(dx * dx + dy * dy) - hand.width / 2
                    }
                    assertTrue(nearest > 0f, "$time on ${tile.width}x${tile.height}: digits $spot overlap the hand at ${hand.turns} by ${-nearest}")
                }
            }
        }
    }
}
