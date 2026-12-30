package app.fresence.ui.media.capture

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_MS = 1000f / 60
private const val REPORT_MS = 200

class CaptureVoiceTest {
    @Test
    fun aVoiceAtArmsLengthIsSeenAndALaughFillsTheRange() {
        assertEquals(0f, loudness(0.0015f), "a quiet room")
        assertTrue(loudness(0.01f) in 0.25f..0.4f, "speech at arm's length shows ${loudness(0.01f)}")
        assertTrue(loudness(0.025f) in 0.5f..0.65f, "speech up close shows ${loudness(0.025f)}")
        assertEquals(1f, loudness(0.2f), "a loud laugh")
    }

    @Test
    fun theLevelRisesFastFallsSlowerAndMovesOnEveryFrame() {
        val envelope = VoiceEnvelope()
        val rise = List(7) { envelope.advance(1f, FRAME_MS) }
        assertTrue(rise.last() > 0.9f, "117 ms after the voice starts the level is ${rise.last()}")
        val fall = List(60) { envelope.advance(0f, FRAME_MS) }
        assertTrue(fall[11] > 0.3f, "200 ms after the voice stops the level is already ${fall[11]}")
        assertTrue(fall.last() < 0.05f, "a second after the voice stops the level is still ${fall.last()}")
        assertTrue(fall.zipWithNext().all { (before, after) -> after < before }, "the level stands still between samples")
    }

    @Test
    fun aSteadyVoiceMovesWithoutSteps() {
        val peaks = floatArrayOf(0.025f, 0.028f, 0.023f, 0.027f, 0.022f)
        val envelope = VoiceEnvelope()
        val settled = List(300) { envelope.advance(loudness(peaks[(it * FRAME_MS / REPORT_MS).toInt() % peaks.size]), FRAME_MS) }.drop(30)
        val steps = settled.zipWithNext { before, after -> abs(after - before) }
        assertTrue(steps.max() < 0.03f, "a steady voice steps by ${steps.max()} in one frame")
        assertTrue(steps.count { it > 0f } > steps.size * 9 / 10, "the level stands still between reports")
    }
}
