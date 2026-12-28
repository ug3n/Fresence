package app.fresence.card.scene

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals

private const val WIDTH = 150
private const val HEIGHT = 170
private const val SPARE = HEIGHT - WIDTH

class SceneCellTest {
    private val plate = Color(0xFF0000FF)
    private val ink = Color(0xFFFF0000)

    private fun cell(vararg boxes: String, height: Int = HEIGHT, corner: Float = 0f) =
        ScenePlayer(SceneTexts(TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr), emptyMap())).run {
            show(parseScene("""{"w":150,"h":150,"plate":"#0000FF","nodes":[${boxes.joinToString(",")}]}"""), lightColorScheme(), 0L, animate = false)
            drawCell(WIDTH, height, corner).toPixelMap()
        }

    private fun box(x: Int, y: Int, w: Int, h: Int) = """{"k":"shape","x":${x + w / 2},"y":${y + h / 2},"w":$w,"h":$h,"shape":"round:1:0","fill":"#FF0000"}"""

    @Test
    fun aFreeDrawingStandsInTheMiddleOfAPlateThatFillsTheCell() {
        val map = cell(box(50, 50, 50, 50))
        assertEquals(WIDTH to HEIGHT, map.width to map.height)
        assertEquals(plate, map[75, 0])
        assertEquals(plate, map[75, HEIGHT - 1])
        assertEquals(plate, map[75, 50 + SPARE / 2 - 2])
        assertEquals(ink, map[75, 50 + SPARE / 2 + 2])
    }

    @Test
    fun aDrawingThatStandsOnTheBottomKeepsStandingThere() {
        val map = cell(box(0, 100, 150, 50))
        assertEquals(ink, map[75, HEIGHT - 1])
        assertEquals(plate, map[75, 100 + SPARE - 2])
    }

    @Test
    fun aDrawingThatHangsFromTheTopKeepsHangingThere() {
        val map = cell(box(0, 0, 150, 50))
        assertEquals(ink, map[75, 0])
        assertEquals(plate, map[75, 52])
    }

    @Test
    fun aDrawingFromEdgeToEdgeLeavesNoStripOfThePlate() {
        val map = cell(box(50, 0, 50, 150))
        assertEquals(ink, map[75, 0])
        assertEquals(ink, map[75, HEIGHT - 1])
    }

    @Test
    fun aCellFarFromTheTilesShapeDoesNotCropTheDrawing() {
        val map = cell(box(0, 0, 150, 150), height = 300)
        assertEquals(plate, map[75, 70])
        assertEquals(ink, map[2, 150])
        assertEquals(ink, map[WIDTH - 3, 150])
    }

    @Test
    fun theCornersAreCutOutOfTheDrawingToo() {
        val map = cell(box(0, 0, 150, 150), corner = 28f)
        assertEquals(0f, map[0, 0].alpha)
        assertEquals(0f, map[WIDTH - 1, HEIGHT - 1].alpha)
    }
}
