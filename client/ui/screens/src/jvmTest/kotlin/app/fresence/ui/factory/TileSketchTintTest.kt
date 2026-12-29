package app.fresence.ui.factory

import androidx.compose.ui.graphics.Color
import app.fresence.model.scene.TileSketch
import app.fresence.model.scene.TileSketchShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class TileSketchTintTest {
    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()
    private val blue = 0xFF0000FF.toInt()

    private val sketch = TileSketch(
        red,
        red,
        listOf(
            TileSketchShape(circle = false, x = 0f, y = 0.5f, width = 1f, height = 1f, color = green),
            TileSketchShape(circle = true, x = 0f, y = 0f, width = 1f, height = 0.4f, color = blue),
        ),
    )

    @Test
    fun aPointTakesTheFrontmostShapeOverIt() {
        assertEquals(Color(red), sketch.colourAt(0.05f, 0.2f), "beside the circle, which is as wide as the box is low")
        assertEquals(Color(blue), sketch.colourAt(0.5f, 0.2f))
        assertEquals(Color(green), sketch.colourAt(0.5f, 0.9f))
    }

    @Test
    fun theColoursSpreadFromTheMiddle() {
        val tone = Color.Gray
        val tint = SketchTint()
        assertEquals(tone, tint.over(tone, 0.5f, 0.45f, 0.5f, 0))
        tint.tell(sketch, 1000)
        assertEquals(tone, tint.over(tone, 0.5f, 0.45f, 0.5f, 1000))
        assertNotEquals(tone, tint.over(tone, 0.5f, 0.45f, 0.5f, 1400))
        assertEquals(tone, tint.over(tone, 0.05f, 0.05f, 0.5f, 1400), "the corner is not reached yet")
        assertEquals(Color(red), tint.over(tone, 0.5f, 0.45f, 0.5f, 4000))
    }
}
