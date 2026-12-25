package app.fresence.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecentCacheTest {
    @Test
    fun leastRecentlyUsedEntryLeavesFirst() {
        val cache = RecentCache<String, Int>(capacity = 2)
        cache["a"] = 1
        cache["b"] = 2
        cache["a"]
        cache["c"] = 3
        assertEquals(1, cache["a"])
        assertNull(cache["b"])
        assertEquals(3, cache["c"])
    }

    @Test
    fun aStoredFailureIsKeptSoItIsNotDecodedAgain() {
        val cache = RecentCache<String, Result<Int>>(capacity = 2)
        cache["broken"] = Result.failure(IllegalArgumentException("undecodable"))
        assertTrue(assertNotNull(cache["broken"]).isFailure)
    }

    @Test
    fun settingAKeyAgainReplacesItsValue() {
        val cache = RecentCache<String, Int>(capacity = 2)
        cache["a"] = 1
        cache["a"] = 2
        cache["b"] = 3
        assertEquals(2, cache["a"])
    }

    @Test
    fun clearedCacheHoldsNothing() {
        val cache = RecentCache<String, Int>(capacity = 2)
        cache["a"] = 1
        cache.clear()
        assertNull(cache["a"])
    }
}
