package app.fresence.card.scene

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import fresence.content.v1.Tap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val WIDTH = 150
private const val HEIGHT = 170
private const val SPARE = HEIGHT - WIDTH

class SceneCellTest {
    private val plate = Color(0xFF0000FF)
    private val ink = Color(0xFFFF0000)

    private fun scene(boxes: List<String>) = parseScene("""{"w":150,"h":150,"plate":"#0000FF","nodes":[${boxes.joinToString(",")}]}""")

    private fun drawn(scene: Scene, height: Int = HEIGHT, corner: Float = 0f) =
        ScenePlayer(SceneTexts(TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr), emptyMap())).run {
            show(scene, lightColorScheme(), 0L, animate = false)
            drawCell(WIDTH, height, corner)
        }

    private fun cell(vararg boxes: String, height: Int = HEIGHT, corner: Float = 0f) = drawn(scene(boxes.toList()), height, corner).image.toPixelMap()

    private fun taps(box: String, whole: Tap? = null, least: Float = 0f): List<CellTap> {
        val plain = scene(listOf(box))
        val act = SceneNode("act", NodeKind.GROUP, emptyMap(), emptyMap(), emptyMap(), plain.nodes, clip = null, tap = Tap(act = "act"))
        val scene = Scene(plain.width, plain.height, plain.plate, listOf(act), whole)
        return drawn(scene).taps(scene, { _, _ -> 0f }, 0L, least)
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

    @Test
    fun aTapAreaLiesOverItsNodeWhereTheDrawingMovedInTheCell() {
        val top = 50f + SPARE / 2
        assertEquals(Rect(50f, top, 100f, top + 50), taps(box(50, 50, 50, 50)).single().area)
        assertEquals(Rect(0f, 100f + SPARE, 150f, 150f + SPARE), taps(box(0, 100, 150, 50)).single().area)
    }

    @Test
    fun aTapAreaGrowsWithADrawingThatCoversTheCell() {
        val area = taps(box(50, 0, 50, 150)).single().area
        assertEquals(0f, area.top, 0.5f)
        assertEquals(HEIGHT.toFloat(), area.bottom, 0.5f)
        assertEquals(50f * HEIGHT / WIDTH, area.width, 0.5f)
    }

    @Test
    fun aSmallNodeTakesAFingerWithoutLeavingTheCell() {
        val area = taps(box(140, 140, 10, 10), least = 48f).single().area
        assertEquals(Rect(WIDTH - 48f, HEIGHT - 48f, WIDTH.toFloat(), HEIGHT.toFloat()), area)
    }

    @Test
    fun theActOfTheWholeTileLiesUnderTheActsOfItsNodes() {
        val taps = taps(box(50, 50, 50, 50), whole = Tap(act = "all"))
        assertEquals(listOf("all", "act"), taps.map { it.tap.act })
        assertEquals(Rect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat()), taps.first().area)
    }

    @Test
    fun onlyASceneWithARunningClockTicks() {
        fun ticks(text: String) = scene(listOf("""{"k":"text","text":"$text"}""")).ticks(wallMs = 1_000)
        assertTrue(ticks("{until:60000:ms}"))
        assertFalse(ticks("{until:500:ms}"))
        assertFalse(ticks("12 cups"))
    }
}
