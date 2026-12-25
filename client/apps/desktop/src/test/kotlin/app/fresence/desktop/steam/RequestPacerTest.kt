package app.fresence.desktop.steam

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class RequestPacerTest {
    @Test
    fun `paced requests take turns a gap apart`() = runTest {
        val pacer = RequestPacer(
            2.seconds,
            object : Clock {
                override fun now() = Instant.fromEpochMilliseconds(currentTime)
            },
        )
        repeat(3) { pacer.waitTurn() }
        assertEquals(4.seconds.inWholeMilliseconds, currentTime)

        delay(10.seconds)
        pacer.waitTurn()
        assertEquals(14.seconds.inWholeMilliseconds, currentTime)
    }
}
