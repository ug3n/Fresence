package app.fresence.card.media

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PictureStackTest {
    private val steps = (0..20).map { it / 20f }

    private fun Map<String, Float>.seen(): Map<String, Float> {
        val seen = mutableMapOf<String, Float>()
        for (id in keys) {
            val alpha = alphaOf(id)
            seen.keys.forEach { seen[it] = seen.getValue(it) * (1f - alpha) }
            seen[id] = alpha
        }
        return seen
    }

    private fun assertSame(expected: Map<String, Float>, actual: Map<String, Float>, what: String) =
        (expected.keys + actual.keys).forEach { assertTrue(abs((expected[it] ?: 0f) - (actual[it] ?: 0f)) < 0.001f, "$what: $expected and $actual") }

    @Test
    fun everyPictureIsSeenByItsShareAndNoCardShowsThrough() {
        for (risen in steps) {
            val drawn = blended(mapOf("a" to 0.6f, "b" to 0.4f), mapOf("c" to 0.7f, "d" to 0.3f), risen)
            assertSame(drawn, drawn.seen(), "at $risen")
            assertEquals(1f, drawn.values.sum(), 0.001f)
            assertEquals(1f, drawn.alphaOf(drawn.keys.first()))
        }
    }

    @Test
    fun aPickBeginsFromWhatIsDrawnAndEndsAtItsPicture() {
        val midFade = blended(mapOf("a" to 1f), mapOf("b" to 1f), 0.3f)
        assertSame(midFade, blended(midFade, mapOf("c" to 1f), 0f), "just picked")
        assertEquals(mapOf("c" to 1f), blended(midFade, mapOf("c" to 1f), 1f))
    }

    @Test
    fun aPictureComingBackIsDrawnOnceAndOnlyGrows() {
        val midFade = blended(mapOf("a" to 1f), mapOf("b" to 1f), 0.3f)
        val back = steps.map { blended(midFade, mapOf("a" to 1f), it).getValue("a") }
        assertEquals(0.7f, back.first(), 0.001f)
        assertTrue(back.zipWithNext().all { (was, now) -> now >= was }, "$back")
        assertEquals(1f, back.last())
    }

    @Test
    fun theHandStandsBetweenTwoPagesAndNeverPastTheEnds() {
        assertEquals(mapOf(1 to 0.75f, 2 to 0.25f), pagesAt(1.25f, 4))
        assertEquals(mapOf(2 to 1f), pagesAt(2f, 4))
        assertEquals(mapOf(0 to 1f), pagesAt(-0.3f, 4))
        assertEquals(mapOf(3 to 1f), pagesAt(3.4f, 4))
        assertEquals(emptyMap(), pagesAt(0f, 0))
    }
}
