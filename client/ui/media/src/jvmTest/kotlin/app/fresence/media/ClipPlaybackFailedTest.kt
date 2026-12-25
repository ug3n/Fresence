package app.fresence.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ClipPlaybackFailedTest {
    @Test
    fun theFailureGoesAsTheCauseAndNotAsAField() {
        val error = RuntimeException("renderer error", IllegalStateException("codec NO_MEMORY"))
        var fields = emptyMap<String, Any?>()
        var cause: Throwable? = null
        val log: LogError = { event, logged, thrown ->
            assertEquals(CLIP_PLAYBACK_FAILED_EVENT, event)
            fields = logged.toMap()
            cause = thrown
        }

        log.clipPlaybackFailed("/cache/a.cached.mp4", error)

        assertSame(error, cause)
        assertEquals(mapOf<String, Any?>("kind" to "clip", "file" to "a.cached.mp4"), fields)
    }
}
