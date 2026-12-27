package app.fresence.card.sticker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.fresence.card.sky.at
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LINE_HEIGHT = 0.122f
private const val CHAR_WIDTH = 0.054f
private const val MARGIN = 0.03f
private const val SEE_YOU_WIDTH = 0.64f
private const val EDGE_SAMPLES = 12

private const val EDITOR_MARGIN = 0.0224f
private const val SEE_YOU_INK = 0.607f
private const val INK_TOP = 0.02f
private const val INK_BASELINE = 0.097f
private const val INK_DESCENDER = 0.118f

class StickerFitTest {
    private val Looks = StickerPapers.flatMap { paper -> StickerShape.entries.map { paper to it } }

    private fun line(width: Float) = listOf(Rect(0f, 0f, width, LINE_HEIGHT))

    @Test
    fun aStickerWithoutAShapeKeepsItsPaperSilhouette() {
        StickerPapers.forEach { paper ->
            val bare = stickerRim(paper)
            assertEquals(bare, stickerRim(paper, StickerShape.STICKER_SHAPE_UNSPECIFIED), "$paper")
            assertEquals(bare, stickerRim(paper, StickerShape.fromValue(99) ?: StickerShape.STICKER_SHAPE_UNSPECIFIED), "$paper unknown")
            assertTrue(stickerSafe(paper) === stickerSafe(paper, StickerShape.STICKER_SHAPE_UNSPECIFIED), "$paper")
        }
    }

    @Test
    fun aShapeReplacesThePaperSilhouetteAndAnyPaperCarriesIt() {
        StickerShape.entries.filter { it != StickerShape.STICKER_SHAPE_UNSPECIFIED }.forEach { shape ->
            val rims = StickerPapers.map { stickerRim(it, shape) }
            assertEquals(1, rims.distinct().size, "$shape differs by paper")
            StickerPapers.forEach { paper -> assertTrue(rims.first() != stickerRim(paper), "$shape equals the silhouette of $paper") }
        }
        val rims = StickerShape.entries.filter { it != StickerShape.STICKER_SHAPE_UNSPECIFIED }.map { stickerRim(Paper.PAPER_YELLOW, it) }
        assertEquals(rims.size, rims.distinct().size, "shapes share a silhouette")
    }

    @Test
    fun theRoomInsideASilhouetteWalksItsRimOnce() {
        val rim = stickerRim(Paper.PAPER_BLUE, perCubic = 24)
        var reads = 0
        val counted = object : AbstractList<Offset>() {
            override val size = rim.size

            override fun get(index: Int): Offset = rim[index].also { reads++ }
        }
        StickerSafe(counted)
        assertTrue(reads <= rim.size + 1, "$reads reads of ${rim.size} rim points")
    }

    private fun inside(rim: List<Offset>, p: Offset): Boolean {
        var crossings = 0
        rim.indices.forEach { k ->
            val a = rim[k]
            val b = rim[(k + 1) % rim.size]
            if ((a.y <= p.y) != (b.y <= p.y) && p.x < a.x + (p.y - a.y) / (b.y - a.y) * (b.x - a.x)) crossings++
        }
        return crossings % 2 == 1
    }

    private fun box(at: Offset, width: Float, height: Float, tilt: Float): List<Offset> {
        val a = tilt * PI / 180.0
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        fun turned(dx: Float, dy: Float) = at + Offset(dx * c - dy * s, dx * s + dy * c)
        return (0..EDGE_SAMPLES).flatMap { i ->
            val t = i / EDGE_SAMPLES.toFloat()
            listOf(turned(width * t, 0f), turned(width * t, height), turned(0f, height * t), turned(width, height * t))
        }
    }

    @Test
    fun theLongestLinesFitInsideEverySilhouetteWhereverTheyAreTyped() {
        Looks.forEach { (paper, shape) ->
            val rim = stickerRim(paper, shape, 24)
            val safe = stickerSafe(paper, shape)!!
            listOf("see you at 8?", "running late, sorry").forEach { text ->
                val width = text.length * CHAR_WIDTH
                for (x in listOf(0.13f, 0.3f, 0.5f)) {
                    for (y in listOf(0.13f, 0.45f, 0.75f)) {
                        for (tilt in listOf(-2f, 0f, 2f)) {
                            val fit = safe.fit(Offset(x, y), line(width), tilt, MARGIN)
                            val outside = box(fit.topLeft, width * fit.scale, LINE_HEIGHT * fit.scale, tilt).filterNot { inside(rim, it) }
                            assertTrue(outside.isEmpty(), "$paper $shape \"$text\" at $x,$y tilt $tilt: $outside outside, fit ${fit.topLeft} x${fit.scale}")
                        }
                    }
                }
            }
        }
    }

    @Test
    fun aLineMovesUpOrDownOnlyAfterShrinkingAtItsOwnHeight() {
        Looks.forEach { (paper, shape) ->
            val safe = stickerSafe(paper, shape)!!
            listOf("see you at 8?", "running late, sorry").forEach { text ->
                for (x in listOf(0.13f, 0.3f, 0.5f)) {
                    for (y in listOf(0.13f, 0.45f, 0.75f)) {
                        for (tilt in listOf(-4f, 0f, 4f)) {
                            val fit = safe.fit(Offset(x, y), line(text.length * CHAR_WIDTH), tilt, MARGIN)
                            if (fit.topLeft.y != y) {
                                assertTrue(fit.scale <= FIT_SHRINK + 1e-4f, "$paper $shape \"$text\" at $x,$y moved to ${fit.topLeft} at x${fit.scale}")
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun aSentenceTooLongForOneLineFitsEverySilhouetteInThreeLines() {
        val sentence = listOf("see you at eight", "by the corner cafe,", "bring the book")
        val wide = sentence.maxOf { it.length } * CHAR_WIDTH
        val block = sentence.mapIndexed { i, text ->
            val width = text.length * CHAR_WIDTH
            Rect((wide - width) / 2, i * LINE_HEIGHT, (wide + width) / 2, (i + 1) * LINE_HEIGHT)
        }
        Looks.forEach { (paper, shape) ->
            val rim = stickerRim(paper, shape, 24)
            val safe = stickerSafe(paper, shape)!!
            for (x in listOf(0.13f, 0.5f)) {
                for (y in listOf(0.13f, 0.45f, 0.75f)) {
                    val at = Offset(x, y)
                    assertEquals(
                        null,
                        safe.moved(at, line(sentence.joinToString(" ").length * CHAR_WIDTH), 0f, MARGIN, FIT_SHRINK, 24),
                        "$paper $shape one line",
                    )
                    val fit = safe.moved(at, block, 0f, MARGIN, 1f, 80)
                    assertTrue(fit != null && fit.scale >= 0.5f, "$paper $shape at $x,$y: x${fit?.scale}")
                    val outside = block
                        .flatMap { box(fit.topLeft + it.topLeft * fit.scale, it.width * fit.scale, it.height * fit.scale, 0f) }
                        .filterNot { inside(rim, it) }
                    assertTrue(outside.isEmpty(), "$paper $shape at $x,$y: $outside outside")
                }
            }
        }
    }

    @Test
    fun theBurstShrinksAClippedLineInPlace() {
        val at = Offset(0.24f, 0.64f)
        val fit = stickerSafe(Paper.PAPER_BLUE)!!.fit(at, line(SEE_YOU_WIDTH), 0f, MARGIN)
        assertEquals(at.y, fit.topLeft.y, "${fit.topLeft} x${fit.scale}")
        assertTrue(fit.scale < 1f && fit.scale >= FIT_SHRINK - 1e-4f, "x${fit.scale}")
    }

    @Test
    fun aLineWhoseLettersClearTheCookieRimKeepsItsSpotAndSize() {
        val at = Offset(0.241f, 0.648f)
        val glyph = SEE_YOU_INK / 13
        val ink = (0 until 13).map { i -> Rect(i * glyph, INK_TOP, (i + 1) * glyph, if (i == 4) INK_DESCENDER else INK_BASELINE) }
        val fit = stickerSafe(Paper.PAPER_YELLOW)!!.fit(at, ink, 2f, EDITOR_MARGIN)
        assertEquals(1f, fit.scale)
        assertEquals(at, fit.topLeft)
    }

    @Test
    fun aShortLineInTheMiddleKeepsItsSpotAndSize() {
        Looks.forEach { (paper, shape) ->
            val at = Offset(0.35f, 0.44f)
            val fit = stickerSafe(paper, shape)!!.fit(at, line(4 * CHAR_WIDTH), 0f, MARGIN)
            assertEquals(1f, fit.scale, "$paper $shape")
            assertEquals(at, fit.topLeft, "$paper $shape")
        }
    }

    @Test
    fun aLineRunningPastTheEdgeMovesInBeforeItShrinks() {
        Looks.forEach { (paper, shape) ->
            val fit = stickerSafe(paper, shape)!!.fit(Offset(0.7f, 0.44f), line(5 * CHAR_WIDTH), 0f, MARGIN)
            assertEquals(1f, fit.scale, "$paper $shape")
            assertTrue(fit.topLeft.x < 0.7f, "$paper $shape ${fit.topLeft}")
        }
    }
}
