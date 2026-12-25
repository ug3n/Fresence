package app.fresence.card.tile

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RimCutsTest {
    private val gap = 0.03f

    private fun covered(segments: Float, at: Float, until: Float = 1f) = rimCuts(segments, gap, until).firstOrNull { at in it.from..it.to }?.alpha ?: 0f

    @Test
    fun oneUnseenPostClosesTheRim() {
        assertEquals(listOf(RimCut(0f, 1f, 1f)), rimCuts(1f, gap, until = 1f))
    }

    @Test
    fun everyUnseenPostHasItsOwnEvenSegmentWithAGapAtTheTop() {
        val cuts = rimCuts(3f, gap, until = 1f)
        assertEquals(3, cuts.size)
        cuts.forEach { assertEquals(1 / 3f - gap, it.to - it.from, absoluteTolerance = 0.0001f) }
        assertEquals(gap / 2, cuts.first().from, absoluteTolerance = 0.0001f)
        assertEquals(1f - gap / 2, cuts.last().to, absoluteTolerance = 0.0001f)
    }

    @Test
    fun aRimDrawingInOrDrainingEndsWhereItIsToldTo() {
        assertEquals(0.5f, rimCuts(3f, gap, until = 0.5f).last().to)
        assertEquals(0.2f, rimCuts(1f, gap, until = 0.2f).single().to)
    }

    @Test
    fun aSeenPostGivesItsSegmentAwayWithoutAPop() {
        val step = 0.002f
        val probes = List(200) { (it + 0.5f) / 200 }
        var segments = 4f
        while (segments - step > 1f) {
            val inked = probes.sumOf { covered(segments, it).toDouble() } / probes.size
            val next = probes.sumOf { covered(segments - step, it).toDouble() } / probes.size
            assertTrue(abs(inked - next) < 0.03, "the rim jumps from $inked to $next at $segments segments")
            segments -= step
        }
    }

    @Test
    fun manyPostsOnASmallTileKeepSegmentsLongerThanTheirGaps() {
        assertEquals(6f, rimCapacity(length = 280f, gap = 8f))
        assertEquals(4f, rimCapacity(length = 140f, gap = 8f))
        assertEquals(1f, rimCapacity(length = 20f, gap = 8f))
    }
}
