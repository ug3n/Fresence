package app.fresence.desktop.ffmpeg

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class KeptLoudnessTest {
    @Test
    fun theVolumeAndTheMuteComeBackOnTheNextStart() = runTest {
        val agent = SampleAgent(DemoClock(Instant.parse("2026-10-12T12:00:00Z")))
        val loudness = agent.model.value.config.loudness()
        assertEquals(false to 1f, loudness.muted to loudness.level)
        val keeping = launch { keep(loudness, agent) }

        loudness.set(0.4f)
        loudness.toggle()
        advanceTimeBy(1.seconds)
        keeping.cancel()

        val next = agent.model.value.config.loudness()
        assertEquals(true to 0.4f, next.muted to next.level)
    }
}
