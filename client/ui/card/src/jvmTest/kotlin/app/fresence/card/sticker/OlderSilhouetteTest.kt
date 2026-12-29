package app.fresence.card.sticker

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.model.STICKER_GRID
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import fresence.content.v1.StickerText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PIXELS = 400
private const val INKED = 127
private const val SHORT = "Йорш, бо!"
private const val LONG = "are you coming to the lake on Sunday or not, bring the big green bag"

internal fun List<Offset>.surrounds(p: Offset): Boolean = indices.count { k ->
    val a = this[k]
    val b = this[(k + 1) % size]
    (a.y <= p.y) != (b.y <= p.y) && p.x < a.x + (p.y - a.y) / (b.y - a.y) * (b.x - a.x)
} % 2 == 1

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class OlderSilhouetteTest {
    private val density = Density(2f)
    private val pen = MarkPen(TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr), FontFamily.Default)
    private val layout = PaperWords(pen)
    private val plain = StickerShape.STICKER_SHAPE_UNSPECIFIED
    private val canvas = Rect(0f, 0f, PIXELS.toFloat(), PIXELS.toFloat())
    private val square = canvas.deflate(PIXELS * STICKER_INSET)

    private val older: Map<Paper, RoundedPolygon> = mapOf(
        Paper.PAPER_YELLOW to MaterialShapes.Cookie9Sided,
        Paper.PAPER_PINK to MaterialShapes.Clover4Leaf,
        Paper.PAPER_BLUE to MaterialShapes.SoftBurst,
        Paper.PAPER_GREEN to MaterialShapes.Arch,
    )
    private val olderRims = older.mapValues { it.value.normalized().rim(24) }
    private val cookie = stickerRim(plain, 24)
    private val outlines = HashMap<Triple<String, TextUnit, Float>, List<Offset>>()

    private fun inked(draw: DrawScope.() -> Unit): List<Offset> {
        val image = ImageBitmap(PIXELS, PIXELS)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(canvas.width, canvas.height), draw)
        val pixels = IntArray(PIXELS * PIXELS)
        image.readPixels(pixels)
        return pixels.indices.filter { pixels[it] ushr 24 > INKED }.map { Offset((it % PIXELS + 0.5f) / PIXELS, (it / PIXELS + 0.5f) / PIXELS) }
    }

    private fun outline(text: StickerText): List<Offset> {
        val placed = checkNotNull(density.placeWords(text, square, pen, stickerSafe(plain)))
        val input = placed.layout.layoutInput
        val shape = outlines.getOrPut(Triple(input.text.text, input.style.fontSize, placed.tilt)) {
            val half = Offset(placed.layout.size.width / 2f, placed.layout.size.height / 2f)
            val topLeft = canvas.center - half.turned(placed.tilt)
            val ink = inked { rotate(placed.tilt, topLeft) { drawText(placed.layout, Color.Black, topLeft) } }
            val rows = ink.groupBy { it.y }.values.flatMap { row -> listOf(row.minBy { it.x }, row.maxBy { it.x }) }
            val columns = ink.groupBy { it.x }.values.flatMap { column -> listOf(column.minBy { it.y }, column.maxBy { it.y }) }
            (rows + columns).distinct().map { it - Offset(0.5f, 0.5f) }
        }
        val middle = placed.centreOn(canvas)
        return shape.map { middle + it }
    }

    private fun assertInside(rim: List<Offset>, points: List<Offset>, what: String) {
        assertTrue(points.isNotEmpty(), "$what: nothing drawn")
        val outside = points.filterNot { rim.surrounds(it) }
        assertTrue(outside.isEmpty(), "$what: ${outside.size} of ${points.size} outside, first at ${outside.firstOrNull()}")
    }

    private fun longestTaken(paper: Paper): String {
        var typed = LONG
        while (layout.fit("$typed and more", paper, plain).whole) typed = "$typed and more"
        return typed
    }

    @Test
    fun newWordsStayInsideTheOlderSilhouetteOfTheirPaper() {
        olderRims.forEach { (paper, rim) ->
            listOf("hi", SHORT, LONG, longestTaken(paper), "x".repeat(60)).forEach { typed ->
                val text = layout.fit(typed, paper, plain).text
                val what = "$paper \"${typed.take(12)}\""
                val ink = inked { drawWords(text, Color.Black, square, pen, stickerSafe(plain)) }
                assertInside(rim, ink, what)
                assertInside(cookie, ink, "$what on the cookie")
            }
        }
    }

    @Test
    fun wordsDraggedOrEnlargedStayInsideTheOlderSilhouetteOfTheirPaper() {
        val far = listOf(-400f, 0f, 400f).flatMap { x -> listOf(-400f, 0f, 400f).map { Offset(500f + x, 500f + it) } }
        val tilts = listOf(0, -35, 90)
        val enlargedAt = listOf(far.first(), far[far.size / 2], far.last())
        olderRims.forEach { (paper, rim) ->
            listOf(SHORT, LONG).forEach { typed ->
                val fit = layout.fit(typed, paper, plain).text
                val dragged = far.flatMap { centre -> tilts.map { Triple(centre, fit.size, it) } }
                val enlarged = if (typed == SHORT) enlargedAt.zip(tilts) { centre, tilt -> Triple(centre, WordsSizes.last, tilt) } else emptyList()
                (dragged + enlarged).forEach { (centre, size, tilt) ->
                    val points = outline(layout.lay(fit.text, centre, size, tilt, paper, plain))
                    val what = "$paper \"${typed.take(12)}\" at $centre size $size tilt $tilt"
                    assertInside(rim, points, what)
                    assertInside(cookie, points, "$what on the cookie")
                }
            }
        }
    }

    @Test
    fun newWordsAreNotMovedAgainWhenTheyAreDrawn() {
        older.keys.forEach { paper ->
            val text = layout.lay(layout.fit(LONG, paper, plain).text.text, Offset(900f, 900f), 200, 20, paper, plain)
            listOf(Density(1f), Density(2.625f), Density(4f)).forEach { screen ->
                listOf(120f, 400f, 1200f).forEach { side ->
                    val there = Rect(0f, 0f, side, side)
                    val placed = screen.placeWords(text, there, pen, stickerSafe(plain))!!
                    assertEquals(Offset(text.x.toFloat(), text.y.toFloat()) * (side / STICKER_GRID), placed.topLeft, "$paper $screen $side")
                }
            }
        }
    }

    @Test
    fun wordsTypedForAnOlderSilhouetteStayReadableInsideTheCookie() {
        val anchors = (100..900 step 200).flatMap { x -> (100..900 step 200).map { y -> x to y } }.filter { (x, y) ->
            val onCanvas = Offset(x.toFloat(), y.toFloat()) / STICKER_GRID.toFloat() * (1f - 2f * STICKER_INSET) + Offset(STICKER_INSET, STICKER_INSET)
            olderRims.values.any { it.surrounds(onCanvas) }
        }
        anchors.forEach { (x, y) ->
            listOf("$SHORT\n", "far\nout\nthere\n", SHORT, LONG).forEach { words ->
                assertInside(cookie, outline(StickerText(words, x, y, 150, -5)), "\"${words.take(12)}\" at $x,$y")
            }
        }
    }
}
