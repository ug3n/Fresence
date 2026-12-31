package app.fresence.card.scene

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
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
import fresence.content.v1.Outline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val ZOOM = 4
private const val WIDE = 152
private const val HIGH = 72
private const val SIZE = 14f
private const val TOP = 12f
private const val ROOM = 100f
private const val SECOND_LINE = TOP + SIZE + 1
private const val EDGE = 8
private const val DOT = 4
private const val SHORT_TITLE = "Red moon"
private const val LONG_WORD = "Donaudampfschifffahrtsgesellschaftskapitaensmuetzenhersteller"
private const val EMOJI = "Party \uD83C\uDF89\uD83C\uDF8A\uD83C\uDF88 \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67 all night long with everyone we know"
private const val HEBREW = "שיר ארוך מאוד על הים ועל הרוח שבאה בלילה אל העיר הישנה"

internal fun title(text: String, lines: Int = 2, align: String = "start", x: Float = 4f) = Scene(
    width = WIDE.toFloat(),
    height = HIGH.toFloat(),
    plate = "#000000",
    nodes = listOf(
        SceneNode(
            id = "title",
            kind = NodeKind.TEXT,
            nums = mapOf("x" to Num.Rest(x), "y" to Num.Rest(TOP), "size" to Num.Rest(SIZE), "maxW" to Num.Rest(ROOM)),
            words = mapOf("text" to text, "fill" to "#ffffff", "base" to "top", "align" to align),
            lists = emptyMap(),
            children = emptyList(),
            clip = null,
            lines = lines,
        ),
    ),
)

private class Ink(private val points: List<Pair<Int, Int>>) {
    val box = Rect(
        points.minOf { it.first } / ZOOM.toFloat(),
        points.minOf { it.second } / ZOOM.toFloat(),
        (points.maxOf { it.first } + 1) / ZOOM.toFloat(),
        (points.maxOf { it.second } + 1) / ZOOM.toFloat(),
    )

    fun endsInDots(leftward: Boolean = false): Boolean {
        val second = points.filter { it.second > SECOND_LINE * ZOOM }
        val edge = if (leftward) second.minOf { it.first } else second.maxOf { it.first }
        val rows = second.filter { kotlin.math.abs(it.first - edge) < EDGE * ZOOM }.map { it.second }
        return rows.max() - rows.min() < DOT * ZOOM
    }
}

class SceneGlyphTextTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private var replays = 0
    private val pictures = CanvasPictures(
        { drawing, colors ->
            replays++
            SkiaCanvasReplayer.replay(drawing, colors)
        },
        disk = null,
    )
    private val texts = SceneTexts(TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr), mapOf("strong" to FontFamily.Default)) {
        GlyphPrint(CanvasHost(pictures, "1")).also { scope.launch { it.run() } }
    }

    private val square = Outline(verbs = "MLLLZ", steps = listOf(0, -400, 200, 0, 0, 400, -200, 0))
    private val red = CanvasOp(fill = CanvasFill(outline = 0, paint = CanvasPaint(color = "#ff0000")))
    private val digits = "0123456789:".mapIndexed { i, c -> Glyph(char = c.toString(), advance = 30f + i / 10f, ops = listOf(red)) }
    private val set = GlyphSet(name = "hand", height = 40f, glyphs = digits)

    @AfterTest
    fun stop() = scope.cancel()

    private fun count(text: String, size: Num = Num.Rest(20f)): Scene {
        val node = SceneNode(
            id = "count",
            kind = NodeKind.TEXT,
            nums = mapOf("x" to Num.Rest(4f), "y" to Num.Rest(TOP), "size" to size),
            words = mapOf("text" to text, "fill" to "#ffffff", "base" to "top", "glyphs" to "hand"),
            lists = emptyMap(),
            children = emptyList(),
            clip = null,
        )
        return Scene(WIDE.toFloat(), HIGH.toFloat(), "#000000", listOf(node), outlines = listOf(square), glyphs = listOf(set))
    }

    private fun player(scene: Scene) = ScenePlayer(texts).apply { show(scene, lightColorScheme(), 0L, animate = false) }

    private fun ScenePlayer.pixels(): PixelMap {
        val image = ImageBitmap(WIDE, HIGH)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(WIDE.toFloat(), HIGH.toFloat())) { draw(this) }
        return image.toPixelMap()
    }

    private fun ScenePlayer.colors(): Set<Color> = pixels().let { map -> (0 until WIDE).flatMap { x -> (0 until HIGH).map { map[x, it] } }.toSet() }

    private fun ScenePlayer.printed(): Set<Color> = runBlocking {
        withTimeout(5.seconds) {
            while (Color.Red !in colors()) yield()
            colors()
        }
    }

    @Test
    fun aCountIsDrawnInItsFaceUntilItsGlyphsAreThereAndAMinuteReplaysNothing() {
        val until = 12 * 60_000L + 5_000L
        val player = player(count("{until:$until:ms}"))
        assertTrue(Color.White in player.colors(), "the face while the glyphs are printed")

        assertTrue(Color.White !in player.printed(), "the glyphs in place of the face")
        assertEquals(11, replays)

        player.tell(60_000L)
        assertTrue(Color.Red in player.colors())
        assertEquals(11, replays)
    }

    @Test
    fun aTextWithACharacterTheSetLacksIsDrawnWholeInItsFace() {
        player(count("12")).printed()
        val other = player(count("1 h")).colors()

        assertTrue(Color.White in other && Color.Red !in other)
    }

    @Test
    fun aSizeInMotionPrintsItsGlyphsOnce() {
        val player = player(count("12", Num.Loop(listOf(10f, 20f), seconds = 1f, phase = 0f, ease = LoopEase.LINEAR)))
        player.printed()
        repeat(5) {
            player.time.seconds += 0.13f
            assertTrue(Color.Red in player.colors())
        }

        assertEquals(11, replays)
    }

    @Test
    fun aForgottenPlayerGivesUpItsRoom() {
        val player = player(count("12"))
        player.printed()
        assertTrue(pictures.largestScale.isFinite())

        player.onForgotten()

        assertEquals(Float.POSITIVE_INFINITY, pictures.largestScale)
    }
}

class SceneTextTest {
    private val texts = SceneTexts(TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr), mapOf("strong" to FontFamily.Default))

    private fun player(scene: Scene) = ScenePlayer(texts).apply { show(scene, lightColorScheme(), 0L, animate = false) }

    private fun ScenePlayer.ink(): Ink {
        val image = ImageBitmap(WIDE * ZOOM, HIGH * ZOOM)
        val size = Size(image.width.toFloat(), image.height.toFloat())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), size) { draw(this) }
        val pixels = image.toPixelMap()
        return Ink((0 until image.width).flatMap { x -> (0 until image.height).filter { pixels[x, it].alpha > 0.3f }.map { x to it } })
    }

    private fun ink(scene: Scene) = player(scene).ink()

    private fun assertTwoLinesCutWithDots(ink: Ink, left: Float, leftward: Boolean = false) {
        assertTrue(ink.box.top >= TOP - 3 && ink.box.bottom > TOP + SIZE * LINE_PITCH, "two lines: ${ink.box}")
        assertTrue(ink.box.bottom < TOP + 2 * SIZE * LINE_PITCH, "no third line: ${ink.box}")
        assertTrue(ink.box.left >= left - 1 && ink.box.right <= left + ROOM + 1, "inside its room: ${ink.box}")
        assertTrue(ink.endsInDots(leftward), "an ellipsis at the end")
    }

    @Test
    fun aLongWordTakesTwoLinesAndEndsWithAnEllipsis() {
        assertTwoLinesCutWithDots(ink(title(LONG_WORD)), left = 4f)
    }

    @Test
    fun aTitleWithEmojiTakesTwoLinesAndEndsWithAnEllipsis() {
        assertTwoLinesCutWithDots(ink(title(EMOJI)), left = 4f)
    }

    @Test
    fun aRightToLeftTitleEndsWithItsEllipsisOnTheLeft() {
        assertTwoLinesCutWithDots(ink(title(HEBREW, align = "end", x = 148f)), left = 148f - ROOM, leftward = true)
    }

    @Test
    fun aTitleThatFitsIsDrawnAsOneLineTheSameAsWithoutALimit() {
        val wide = texts.widthOf(SHORT_TITLE, "strong") * SIZE
        assertTrue(wide <= ROOM, "the title of this test must fit the room: $wide of $ROOM")
        val limited = ink(title(SHORT_TITLE, align = "center", x = 76f)).box
        val free = ink(title(SHORT_TITLE, lines = 0, align = "center", x = 76f)).box

        assertTrue(limited.bottom < TOP + SIZE * LINE_PITCH, "one line: $limited")
        listOf(limited.left - free.left, limited.top - free.top, limited.right - free.right, limited.bottom - free.bottom)
            .forEach { assertTrue(kotlin.math.abs(it) <= 0.5f, "$limited against $free") }
    }

    @Test
    fun aLimitOfOneLineCutsInsteadOfShrinking() {
        val cut = ink(title(LONG_WORD, lines = 1)).box
        val shrunk = ink(title(LONG_WORD, lines = 0)).box

        assertTrue(cut.height > 2 * shrunk.height, "$cut against $shrunk")
        assertTrue(cut.bottom < TOP + SIZE * LINE_PITCH && cut.right <= 4f + ROOM + 1, "$cut")
    }

    @Test
    fun theBoxForTapsAndAScreenReaderCoversBothLines() {
        val word = "a".repeat(60)
        val ink = ink(title(word)).box
        val box = textBox(word, texts.widthOf(word, "strong"), SIZE, ROOM, "start", "top", lines = 2)!!.translate(4f, TOP)

        assertTrue(kotlin.math.abs(box.bottom - ink.bottom) <= 2f, "$box against $ink")
    }

    @Test
    fun aNewTitleTakesThePlaceOfTheOldOne() {
        val player = player(title(LONG_WORD))
        player.show(title(HEBREW), lightColorScheme(), 0L, animate = true)
        repeat(240) { player.step(1f / 60f, true, 0L) }

        assertEquals(ink(title(HEBREW)).box, player.ink().box)
        assertTrue(!player.settling)
    }

    @Test
    fun aSceneReadFromAStringAsksForNoLines() {
        val read = parseScene("""{"nodes":[{"k":"text","id":"title","text":"$LONG_WORD","maxW":100,"lines":2}]}""")

        assertEquals(0, read.nodes.single().lines)
    }
}
