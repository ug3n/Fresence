package app.fresence.card.motion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

private const val FRAME_MS = 80L

class LoopTimeTest {
    @Test
    fun aSkyBackFromMinutesInTheBackgroundGoesOnFromWhereItStoodInsteadOfLeaping() {
        val time = LoopTime()
        time.advance(0L, FRAME_MS)
        val away = FRAME_MS + 5.minutes.inWholeMilliseconds
        time.advance(FRAME_MS, away)
        assertTrue(time.elapsed.longValue <= 3 * FRAME_MS, "the sky leapt ${time.elapsed.longValue} ms ahead in its first frame back")
        val back = time.elapsed.longValue
        time.advance(away, away + FRAME_MS)
        assertEquals(back + FRAME_MS, time.elapsed.longValue)
    }
}
