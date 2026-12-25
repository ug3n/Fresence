package app.fresence.platform.haptic

import app.fresence.ui.platform.AccelerometerSample
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val IDLE_END_MS = 1_000L
private const val PLAY_MS = 7_015L
private const val GAP_MS = 600L

class HapticProbeTest {
    private val samples = checkNotNull(javaClass.getResource("/haptic-probe/pixel6pro-click.csv")).readText().lines()
        .filter { it.isNotBlank() }
        .map { line -> line.split(",").let { AccelerometerSample(it[0].toLong(), it[1].toFloat(), it[2].toFloat(), it[3].toFloat()) } }
    private val idle = idleLevel(samples.filter { it.atMs < IDLE_END_MS })

    @Test
    fun aClickOnThePixelIsShortStrongAndRingsBriefly() {
        val click = assertNotNull(measurePlay(samples, idle, PLAY_MS, PLAY_MS + GAP_MS))
        assertTrue(click.durationMs in 10..60, "duration ${click.durationMs}")
        assertTrue(click.peakMg > 15, "peak ${click.peakMg}")
        assertTrue(click.tailMs < click.durationMs, "tail ${click.tailMs} of ${click.durationMs}")
    }

    @Test
    fun aStillPhoneFeelsNothing() {
        assertNull(measurePlay(samples, idle, 0, IDLE_END_MS))
    }

    @Test
    fun theFixtureWasRecordedAtTheHighSamplingRate() {
        assertTrue(sampleRateHz(samples.filter { it.atMs < IDLE_END_MS }) > 400)
    }
}
