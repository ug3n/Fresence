package app.fresence.card.scene

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Num
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import fresence.content.v1.Tap
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import fresence.content.v1.Scene as WireScene
import fresence.content.v1.SceneNode as WireNode

private const val WIDTH = 150
private const val HEIGHT = 170
private const val SPARE = HEIGHT - WIDTH

class SceneCellTest {
    private val plate = Color(0xFF0000FF)
    private val ink = Color(0xFFFF0000)

    private fun scene(boxes: List<String>) = parseScene("""{"w":150,"h":150,"plate":"#0000FF","nodes":[${boxes.joinToString(",")}]}""")

    private fun texts() = SceneTexts(TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr), mapOf("strong" to FontFamily.Default))

    private fun drawn(scene: Scene, height: Int = HEIGHT, corner: Float = 0f) = ScenePlayer(texts()).run {
        show(scene, lightColorScheme(), 0L, animate = false)
        drawCell(WIDTH, height, corner)
    }

    private fun cell(vararg boxes: String, height: Int = HEIGHT, corner: Float = 0f) = drawn(scene(boxes.toList()), height, corner).image.toPixelMap()

    @Test
    fun aBitmapOfASceneWithACanvasHasTheCanvasPixels() {
        val fill = CanvasOp(fill = CanvasFill(outline = 0, paint = CanvasPaint(color = "#ff0000")))
        val square = listOf(Outline(verbs = "MLLLZ", steps = listOf(0, 0, 100, 0, 0, 100, -100, 0)))
        val node = WireNode(x = Num(value_ = 40f), y = Num(value_ = 30f), canvas = SceneCanvas(w = 20f, h = 20f, ops = listOf(fill)))
        val wire = WireScene(width = 152f, height = 72f, plate = "#0000ff", nodes = listOf(node))
        val scene = checkNotNull(sceneOf(wire, square))
        val host = CanvasHost(CanvasPictures(SkiaCanvasReplayer, disk = null), "test")
        val colors = lightColorScheme()
        fun <T> opened(use: (CellCanvases) -> T): T = CellCanvases(texts(), scene, colors, 0L) { host }.use(use)

        val replayed = opened { runBlocking { it.replayed { it.player.drawCell(304, 144, 0f) } } }
        val next = opened { it.player.drawCell(304, 144, 0f) to it.whole }

        val map = replayed.image.toPixelMap()
        assertEquals(Color.Red, map[70, 50])
        assertEquals(plate, map[20, 20])
        assertEquals(Color.Red, next.first.image.toPixelMap()[70, 50])
        assertTrue(next.second)
    }

    @Test
    fun aBitmapOfATextWithGlyphsOfAProgramHasTheGlyphsAndNotTheFace() {
        val fill = CanvasOp(fill = CanvasFill(outline = 0, paint = CanvasPaint(color = "#ff0000")))
        val square = Outline(verbs = "MLLLZ", steps = listOf(0, -200, 200, 0, 0, 200, -200, 0))
        val set = GlyphSet(name = "hand", height = 20f, glyphs = listOf(Glyph(char = "1", advance = 20f, ops = listOf(fill))))
        val origin = app.fresence.card.scene.Num.Rest(0f)
        val node = SceneNode(
            id = "count",
            kind = NodeKind.TEXT,
            nums = mapOf("x" to origin, "y" to origin, "size" to app.fresence.card.scene.Num.Rest(20f)),
            words = mapOf("text" to "1", "fill" to "#000000", "base" to "top", "glyphs" to "hand"),
            lists = emptyMap(),
            children = emptyList(),
            clip = null,
        )
        val scene = Scene(20f, 20f, "#ffffff", listOf(node), outlines = listOf(square), glyphs = listOf(set))
        val host = CanvasHost(CanvasPictures(SkiaCanvasReplayer, disk = null), "test")
        val colors = lightColorScheme()
        fun <T> opened(use: (CellCanvases) -> T): T = CellCanvases(texts(), scene, colors, 0L) { host }.use(use)

        val cold = opened { it.player.drawCell(200, 200, 0f) to it.whole }
        val replayed = opened { runBlocking { it.replayed { it.player.drawCell(200, 200, 0f) } } }
        val next = opened { it.player.drawCell(200, 200, 0f) to it.whole }

        assertFalse(cold.second)
        assertEquals(Color.Red, replayed.image.toPixelMap()[100, 100])
        assertEquals(Color.Red, next.first.image.toPixelMap()[100, 100])
        assertTrue(next.second)
    }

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
