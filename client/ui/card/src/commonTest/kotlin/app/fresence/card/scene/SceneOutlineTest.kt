package app.fresence.card.scene

import kotlin.test.Test
import kotlin.test.assertEquals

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
}

private const val TOLERANCE = 0.0005f
