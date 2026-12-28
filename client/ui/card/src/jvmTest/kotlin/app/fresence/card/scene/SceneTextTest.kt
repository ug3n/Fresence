package app.fresence.card.scene

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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
