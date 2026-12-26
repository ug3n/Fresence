package app.fresence.media

import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertNull

private const val WRITERS = 4
private const val WRITES = 20_000

class RecentCacheThreadsTest {
    @Test
    fun writersOnSeveralThreadsDoNotBreakTheCache() {
        val cache = RecentCache<String, Int>(capacity = 8)
        var failure: Throwable? = null
        List(WRITERS) { writer ->
            thread {
                runCatching { repeat(WRITES) { cache["$writer:$it"] = it } }.onFailure { failure = it }
            }
        }.forEach { it.join() }
        assertNull(failure)
    }
}
