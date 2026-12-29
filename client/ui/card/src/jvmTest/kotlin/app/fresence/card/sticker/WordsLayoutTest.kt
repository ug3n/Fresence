package app.fresence.card.sticker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.model.STICKER_GRID
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import fresence.content.v1.StickerText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val SENTENCE = "are you coming to the lake on Sunday or not"

class WordsLayoutTest {
    private val density = Density(4f)
    private val pen = penOf(density)
    private val layout = PaperWords(pen)
    private val plain = StickerShape.STICKER_SHAPE_UNSPECIFIED
    private val square = Rect(0f, 0f, STICKER_GRID.toFloat(), STICKER_GRID.toFloat())

    private fun StickerText.words() = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

    @Test
    fun typedWordsStandInTheMiddleOfEverySilhouetteAndInsideIt() {
        StickerLooks.forEach { look ->
            listOf("hi", "coffee at eight?", SENTENCE).forEach { typed ->
                val fit = layout.fit(typed, Paper.PAPER_YELLOW, look.shape)
                val frame = layout.frame(fit.text)
                assertTrue(fit.whole, "$look has no room for \"$typed\"")
                assertEquals(typed.split(" "), fit.text.words(), "$look")
                assertTrue((frame.center - square.center).getDistance() < STICKER_GRID * 0.02f, "$look \"$typed\" stands at ${frame.center}")
                val rim = stickerCanvas(square)
                assertTrue(frame.size.width < rim.width && frame.size.height < rim.height, "$look \"$typed\" is ${frame.size}")
            }
        }
    }

    private fun penOf(screen: Density) = MarkPen(TextMeasurer(createFontFamilyResolver(), screen, LayoutDirection.Ltr), FontFamily.Default)

    @Test
    fun aPhoneOfAnotherDensityOrFontScaleLaysTheSameWords() {
        val expected = layout.fit(SENTENCE, Paper.PAPER_BLUE, plain).text
        listOf(Density(2f), Density(2.625f), Density(3f, 1.3f)).forEach { screen ->
            val there = PaperWords(penOf(screen))
            assertEquals(expected, there.fit(SENTENCE, Paper.PAPER_BLUE, plain).text, "$screen")
            assertEquals(layout.frame(expected).size, there.frame(expected).size, "$screen")
        }
    }

    @Test
    fun theLinesOfASentenceAreBalanced() {
        val lines = layout.fit("one two three four", Paper.PAPER_YELLOW, plain).text.text.trim().lines()
        assertEquals(listOf("one two", "three four"), lines)
    }

    @Test
    fun wordsLaidByTheWriterInsideASilhouetteAreDrawnWhereTheWireSays() {
        val text = StickerText("far\nout\n", 420, 420, 100, 30)
        StickerLooks.forEach { look ->
            val placed = assertNotNull(density.placeWords(text, square, pen, stickerSafe(look.shape)))
            assertEquals(Offset(420f, 420f), placed.topLeft, "$look")
            assertEquals(1f, placed.scale, "$look")
            assertEquals(2, placed.lines, "$look")
        }
    }

    @Test
    fun theLinesSentApartAreDrawnWhereTheWriterLaidThem() {
        fun letters(text: StickerText, look: StickerShape): List<Offset> {
            val placed = assertNotNull(density.placeWords(text, square, pen, stickerSafe(look)))
            val shown = placed.layout.layoutInput.text.text
            return shown.indices.filterNot { shown[it].isWhitespace() }
                .map { placed.topLeft + placed.layout.getBoundingBox(it).center.turned(placed.tilt) }
        }
        StickerLooks.forEach { look ->
            listOf(-30, -5, 0, 45).forEach { tilt ->
                val fit = layout.fit(SENTENCE, Paper.PAPER_YELLOW, look.shape).text
                val block = layout.lay(fit.text, Offset(420f, 560f), fit.size, tilt, Paper.PAPER_YELLOW, look.shape)
                val lines = layout.split(block, Paper.PAPER_YELLOW, look.shape)
                assertEquals(block.text.trim().lines(), lines.map { it.text.trim() }, "$look")
                val expected = letters(block, look.shape)
                val drawn = lines.flatMap { letters(it, look.shape) }
                assertEquals(expected.size, drawn.size, "$look")
                expected.zip(drawn).forEach { (there, here) ->
                    assertTrue((there - here).getDistance() < 1.5f, "$look tilt $tilt: a letter at $there is drawn at $here")
                }
            }
        }
    }

    @Test
    fun aLongUnbrokenLineIsPouredInsideEverySilhouetteOnEveryTilt() {
        val rim = stickerCanvas(square)
        StickerLooks.forEach { look ->
            listOf("$SENTENCE ".repeat(10).trim(), "x".repeat(400)).forEach { typed ->
                listOf(-2, 0, 45).forEach { tilt ->
                    val text = StickerText(typed, 120, 420, 150, tilt)
                    val frame = assertNotNull(density.placeWords(text, square, pen, stickerSafe(look.shape))).frame
                    val half = Offset(frame.size.width / 2, frame.size.height / 2)
                    listOf(half, Offset(half.x, -half.y), -half, Offset(-half.x, half.y)).forEach { corner ->
                        val at = frame.center + corner.turned(frame.tilt)
                        assertTrue(rim.contains(at), "$look tilt $tilt: ${typed.take(12)}... reaches $at")
                    }
                }
            }
        }
    }

    @Test
    fun wordsLaidAgainAtTheirOwnFrameStayWhereTheyAre() {
        val fit = layout.fit(SENTENCE, Paper.PAPER_BLUE, plain).text
        val frame = layout.frame(fit)
        assertEquals(fit, layout.lay(fit.text, frame.center, fit.size, fit.tilt, Paper.PAPER_BLUE, plain))
    }

    @Test
    fun aWordWiderThanThePaperBreaksAndLosesNoLetter() {
        val typed = "a".repeat(120)
        val fit = layout.fit(typed, Paper.PAPER_YELLOW, plain)
        assertTrue(fit.whole)
        assertEquals(typed, fit.text.words().joinToString(""))
        assertTrue(fit.text.text.trim().lines().size > 1)
    }

    @Test
    fun aTextWithNoRoomEvenAtTheSmallestSizeSaysSo() {
        val fit = layout.fit("word ".repeat(400), Paper.PAPER_YELLOW, plain)
        assertFalse(fit.whole)
        assertEquals(400, fit.text.words().size)
    }
}
