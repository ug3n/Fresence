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
    private val square = Rect(0f, 0f, STICKER_GRID.toFloat(), STICKER_GRID.toFloat())

    private fun StickerText.words() = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

    @Test
    fun typedWordsStandInTheMiddleOfEverySilhouetteAndInsideIt() {
        StickerLooks.forEach { look ->
            listOf("hi", "coffee at eight?", SENTENCE).forEach { typed ->
                val fit = layout.fit(typed, look.paper.orYellow(), look.shape)
                val frame = layout.frame(fit.text)
                assertTrue(fit.whole, "$look has no room for \"$typed\"")
                assertEquals(typed.split(" "), fit.text.words(), "$look")
                assertTrue((frame.center - square.center).getDistance() < 1f, "$look \"$typed\" stands at ${frame.center}")
                val rim = stickerCanvas(square)
                assertTrue(frame.size.width < rim.width && frame.size.height < rim.height, "$look \"$typed\" is ${frame.size}")
            }
        }
    }

    private fun penOf(screen: Density) = MarkPen(TextMeasurer(createFontFamilyResolver(), screen, LayoutDirection.Ltr), FontFamily.Default)

    @Test
    fun aPhoneOfAnotherDensityOrFontScaleLaysTheSameWords() {
        val expected = layout.fit(SENTENCE, Paper.PAPER_BLUE, StickerShape.STICKER_SHAPE_UNSPECIFIED).text
        listOf(Density(2f), Density(2.625f), Density(3f, 1.3f)).forEach { screen ->
            val there = PaperWords(penOf(screen))
            assertEquals(expected, there.fit(SENTENCE, Paper.PAPER_BLUE, StickerShape.STICKER_SHAPE_UNSPECIFIED).text, "$screen")
            assertEquals(layout.frame(expected).size, there.frame(expected).size, "$screen")
        }
    }

    @Test
    fun theLinesOfASentenceAreBalanced() {
        val lines = layout.fit("one two three four", Paper.PAPER_YELLOW, StickerShape.STICKER_SHAPE_UNSPECIFIED).text.text.trim().lines()
        assertEquals(listOf("one two", "three four"), lines)
    }

    @Test
    fun wordsLaidByTheWriterAreDrawnWhereTheWireSaysOnEverySilhouette() {
        val text = StickerText("far\nout\n", 40, 900, 300, 30)
        StickerLooks.forEach { look ->
            val placed = assertNotNull(density.placeWords(text, square, pen, stickerSafe(look.paper.orYellow(), look.shape)))
            assertEquals(Offset(40f, 900f), placed.topLeft, "$look")
            assertEquals(1f, placed.scale, "$look")
            assertEquals(2, placed.lines, "$look")
        }
    }

    @Test
    fun aLongUnbrokenLineIsPouredInsideEverySilhouetteOnEveryTilt() {
        val rim = stickerCanvas(square)
        StickerLooks.forEach { look ->
            listOf("$SENTENCE ".repeat(10).trim(), "x".repeat(400)).forEach { typed ->
                listOf(-2, 0, 45).forEach { tilt ->
                    val text = StickerText(typed, 120, 420, 150, tilt)
                    val frame = assertNotNull(density.placeWords(text, square, pen, stickerSafe(look.paper.orYellow(), look.shape))).frame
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
        val fit = layout.fit(SENTENCE, Paper.PAPER_BLUE, StickerShape.STICKER_SHAPE_UNSPECIFIED).text
        val frame = layout.frame(fit)
        assertEquals(fit, layout.lay(fit.text, frame.center, fit.size, fit.tilt))
    }

    @Test
    fun aWordWiderThanThePaperBreaksAndLosesNoLetter() {
        val typed = "a".repeat(120)
        val fit = layout.fit(typed, Paper.PAPER_YELLOW, StickerShape.STICKER_SHAPE_UNSPECIFIED)
        assertTrue(fit.whole)
        assertEquals(typed, fit.text.words().joinToString(""))
        assertTrue(fit.text.text.trim().lines().size > 1)
    }

    @Test
    fun aTextWithNoRoomEvenAtTheSmallestSizeSaysSo() {
        val fit = layout.fit("word ".repeat(400), Paper.PAPER_YELLOW, StickerShape.STICKER_SHAPE_UNSPECIFIED)
        assertFalse(fit.whole)
        assertEquals(400, fit.text.words().size)
    }

    private fun Paper.orYellow() = if (this == Paper.PAPER_UNSPECIFIED) Paper.PAPER_YELLOW else this
}
