package app.fresence.card.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SceneOutlineTest {
    @Test
    fun aCircleIsDrawnCentredInItsBoxAndFillsIt() {
        val points = outlinePoints("circle")
        val xs = points.filterIndexed { index, _ -> index % 2 == 0 }
        val ys = points.filterIndexed { index, _ -> index % 2 == 1 }

        listOf(xs, ys).forEach { axis ->
            assertEquals(-0.5f, axis.min(), TOLERANCE)
            assertEquals(0.5f, axis.max(), TOLERANCE)
        }
    }

    @Test
    fun aLineThatTurnsBackHasNoSpikeAtTheBend() {
        val tail = smoothLine(floatArrayOf(14f, -6f, 29f, -8f, 34f, -20f, 31f, -34f), 96).toList().chunked(2)

        val sharpest = tail.zipWithNext { a, b -> atan2(b[1] - a[1], b[0] - a[0]) }
            .zipWithNext { a, b -> abs(b - a).let { min(it, 2 * PI.toFloat() - it) } }
            .max()
        assertTrue(sharpest < SMOOTH_TURN, "it turns by $sharpest at once")
    }

    @Test
    fun aLineOfValuesNeverRisesOverItsHighestOne() {
        val values = smoothLine(floatArrayOf(0f, 40f, 10f, 8f, 20f, 8f, 30f, 36f), 96).toList().chunked(2)

        assertTrue(values.minOf { it[1] } >= 8f - TOLERANCE)
    }
}

private const val TOLERANCE = 0.0005f
private const val SMOOTH_TURN = 0.35f
