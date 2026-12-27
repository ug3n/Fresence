package app.fresence.card.media

import androidx.compose.ui.unit.Density
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StripRowTest {
    private val room = 222f

    private fun row(count: Int) = StripRow(count, room, Density(1f))

    private fun positions(count: Int) = generateSequence(0f) { it + 0.05f }.takeWhile { it <= count - 1 }

    @Test
    fun thumbsNeverOverlapAndKeepTheirGapAtAnyPosition() {
        for (count in listOf(1, 2, 4, 5, 40)) {
            for (position in positions(count)) {
                for (at in 0 until count - 1) {
                    val gap = row(count).cell(at + 1, position).left - row(count).cell(at, position).right
                    assertTrue(abs(gap - 4f) < 0.01f, "$count posts at $position: a gap of $gap after $at")
                }
            }
        }
    }

    @Test
    fun aShortStripStandsStillInTheMiddle() {
        for (position in positions(4)) {
            assertEquals(room, row(4).cell(0, position).left + row(4).cell(3, position).right, 0.01f)
        }
    }

    @Test
    fun aLongStripKeepsTheShownPostInTheMiddleAndItsEndsAtTheEdges() {
        assertEquals(room / 2, row(40).cell(20, 20f).center.x, 0.01f)
        assertEquals(0f, row(40).cell(0, 0f).left, 0.01f)
        assertEquals(room, row(40).cell(39, 39f).right, 0.01f)
    }

    @Test
    fun theStripMovesWithoutJumps() {
        for (count in listOf(4, 5, 40)) {
            positions(count).zipWithNext { from, to ->
                val moved = abs(row(count).cell(count / 2, to).left - row(count).cell(count / 2, from).left)
                assertTrue(moved <= 0.05f * 45f, "$count posts from $from to $to: moved $moved")
            }
        }
    }

    @Test
    fun aTapFindsTheThumbUnderTheFinger() {
        for (position in listOf(0f, 7.4f, 39f)) {
            val row = row(40)
            for (at in row.seen(position)) {
                val x = row.cell(at, position).center.x
                if (x in 0f..room) assertEquals(at, row.at(x, position))
            }
        }
    }

    @Test
    fun everyThumbInTheRoomIsComposed() {
        for (count in listOf(1, 4, 5, 40)) {
            for (position in positions(count)) {
                val row = row(count)
                val drawn = (0 until count).filter { at -> row.cell(at, position).let { it.right > 0f && it.left < room } }
                assertTrue(drawn.all { it in row.seen(position) }, "$count posts at $position: $drawn drawn, ${row.seen(position)} composed")
            }
        }
    }

    @Test
    fun aPostThatLeftFreesItsSlotWithoutMovingTheOthersAtFirst() {
        val before = row(40)
        val after = row(39)
        for (at in 20..23) {
            val stood = before.cell(at + 1, 20f).left
            val stands = after.cell(at, 19f, StripShift(20, 1f)).left
            assertTrue(abs(stood - stands) <= 44f, "post $at jumped from $stood to $stands")
        }
        assertEquals(after.cell(25, 20f), after.cell(25, 20f, StripShift(20, 0f)))
    }
}
