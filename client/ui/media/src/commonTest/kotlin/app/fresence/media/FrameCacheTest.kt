package app.fresence.media

import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FrameCacheTest {
    @Test
    fun frameShrinksUntilItsShorterSideCoversTheTile() {
        assertEquals(IntSize(640, 360), coverSize(1920, 1080, side = 360))
        assertEquals(IntSize(360, 640), coverSize(1080, 1920, side = 360))
        assertNull(coverSize(480, 360, side = 360))
    }

    @Test
    fun aFrameAskedForWithNoSideKeepsItsSize() {
        assertNull(coverSize(480, 480, side = null))
    }

    @Test
    fun frameDecodedForALargerTileServesSmallerOnes() {
        val cache = FrameCache<String>(capacity = 2)
        cache.put("clip", side = 400, frame = "large")
        assertEquals("large", cache.get("clip", side = 200))
        assertNull(cache.get("clip", side = 800))
    }

    @Test
    fun smallerFrameDoesNotReplaceALargerOne() {
        val cache = FrameCache<String>(capacity = 2)
        cache.put("clip", side = 400, frame = "large")
        cache.put("clip", side = 100, frame = "small")
        assertEquals("large", cache.get("clip", side = 100))
    }

    @Test
    fun leastRecentlyUsedFrameLeavesFirst() {
        val cache = FrameCache<String>(capacity = 2)
        cache.put("a", side = 100, frame = "a")
        cache.put("b", side = 100, frame = "b")
        cache.get("a", side = 100)
        cache.put("c", side = 100, frame = "c")
        assertEquals("a", cache.get("a", side = 100))
        assertNull(cache.get("b", side = 100))
        assertEquals("c", cache.get("c", side = 100))
    }
}
