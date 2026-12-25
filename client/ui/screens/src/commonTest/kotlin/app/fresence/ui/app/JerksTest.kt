package app.fresence.ui.app

import androidx.compose.ui.geometry.Offset
import app.fresence.ui.feedback.jerks
import app.fresence.ui.platform.AccelerometerSample
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val GRAVITY = 9.8f
private const val PHONE_UPTIME_MS = 1_234_567L
private const val SAMPLE_MS = 20L

class JerksTest {
    private fun samples(vararg accelerations: Triple<Float, Float, Float>) =
        accelerations.mapIndexed { i, (x, y, z) -> AccelerometerSample(PHONE_UPTIME_MS + i * SAMPLE_MS, x, y, z) }

    private val rest = Triple(0f, GRAVITY, 0f)

    @Test
    fun aFirstJerkOfAPhoneThatHasBeenOnForAWhileShakesTheGlobe() = runTest {
        val jerks = samples(rest, rest, Triple(30f, GRAVITY, 0f), rest).asFlow().jerks().toList()

        assertEquals(1, jerks.size)
        assertTrue(jerks.single().x > 0.9f, "a jerk to the right came out as ${jerks.single()}")
    }

    @Test
    fun gravityAloneIsNoJerk() = runTest {
        assertEquals(emptyList<Offset>(), samples(rest, rest, Triple(GRAVITY, 0f, 0f), Triple(GRAVITY, 0f, 0f)).asFlow().jerks().toList())
    }

    @Test
    fun jerksCloserThan150MsCountOnce() = runTest {
        val jerk = Triple(30f, GRAVITY, 0f)
        val back = Triple(-30f, GRAVITY, 0f)

        assertEquals(1, samples(rest, jerk, back, jerk).asFlow().jerks().toList().size)
    }
}
