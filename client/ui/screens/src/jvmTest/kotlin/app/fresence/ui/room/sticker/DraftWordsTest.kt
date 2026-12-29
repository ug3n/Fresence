package app.fresence.ui.room.sticker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.card.sticker.FittedWords
import app.fresence.card.sticker.MarkFrame
import app.fresence.card.sticker.MarkPen
import app.fresence.card.sticker.PaperWords
import app.fresence.card.sticker.WordsCaret
import app.fresence.card.sticker.WordsLayout
import app.fresence.card.sticker.turned
import app.fresence.model.GridPoint
import app.fresence.ui.onboarding.sample.Sample
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import fresence.content.v1.StickerText
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val AUTO_TILT = -5
private const val ROOM = 200
private const val SENTENCE = "are you coming to the lake on Sunday or not"

internal class EvenLayout : WordsLayout {
    override fun fit(typed: String, paper: Paper, shape: StickerShape) = FittedWords(
        lay(typed.trim() + "\n", Offset(500f, 500f), if (paper == Paper.PAPER_BLUE) 90 else 150, AUTO_TILT, paper, shape),
        typed.length <= ROOM,
    )
    override fun lay(lines: String, centre: Offset, size: Int, tilt: Int, paper: Paper, shape: StickerShape): StickerText {
        val box = box(lines, size)
        val corner = centre - Offset(box.width / 2, box.height / 2).turned(tilt.toFloat())
        return StickerText(lines, corner.x.roundToInt().coerceIn(0, 1000), corner.y.roundToInt().coerceIn(0, 1000), size, tilt)
    }

    override fun frame(text: StickerText): MarkFrame {
        val box = box(text.text, text.size)
        val tilt = text.tilt.toFloat()
        val corner = Offset(text.x.toFloat(), text.y.toFloat())
        return MarkFrame(corner + Offset(box.width / 2, box.height / 2).turned(tilt), box, tilt)
    }

    override fun caret(text: StickerText?, letters: Int, spaced: Boolean): WordsCaret = WordsCaret(Offset.Zero, Offset.Zero)

    override fun split(text: StickerText, paper: Paper, shape: StickerShape): List<StickerText> = listOf(text)

    private fun box(lines: String, size: Int) = Size(lines.trim().length * size / 2f, size * 1.1f)
}

class DraftWordsTest {
    private val draft = StickerDraft(Sample.friends, Sample.theo, "Theo").apply { words.layout = EvenLayout() }

    private fun laid() = assertNotNull(draft.words.laid)

    private fun move(by: Offset, cancelled: Boolean = false) = assertNotNull(draft.carryWords()).run {
        to(start.moved(by))
        end(cancelled)
    }

    private fun transform(turn: Float = 0f, zoom: Float = 1f) = assertNotNull(draft.carryWords()).run {
        to(start.transformed(start.centre, Offset.Zero, turn, zoom))
        end(cancelled = false)
    }

    @Test
    fun aDragStartsFromWhereTheTextStands() {
        draft.write("hi")
        val before = laid()
        val carry = assertNotNull(draft.carryWords())
        carry.to(carry.start)
        assertEquals(before, laid())
        carry.to(carry.start.moved(Offset(30f, -20f)))
        assertEquals(before.x + 30, laid().x)
        assertEquals(before.y - 20, laid().y)
    }

    @Test
    fun oneGestureIsOneUndoStepHoweverManyMovesItHad() {
        draft.write("hi")
        val before = laid()
        val carry = assertNotNull(draft.carryWords())
        repeat(20) { carry.to(carry.start.moved(Offset(it * 5f, 0f))) }
        carry.end(cancelled = false)
        draft.undo()
        assertEquals(before, laid())
        assertFalse(draft.canUndo)
    }

    @Test
    fun redoPutsTheMovedTextWhereTheGestureLeftItAndANewMoveDropsIt() {
        draft.write("hi")
        move(Offset(80f, 0f))
        val placed = laid()
        draft.undo()
        draft.redo()
        assertEquals(placed, laid())
        assertFalse(draft.canRedo)
        draft.undo()
        move(Offset(0f, 40f))
        assertFalse(draft.canRedo)
    }

    @Test
    fun undoAndRedoOfRemovedWordsBringThemBackAndTakeThemAway() {
        draft.write("hi")
        draft.removeWords()
        draft.undo()
        assertEquals("hi", draft.words.typed)
        draft.redo()
        assertEquals("", draft.words.typed)
    }

    @Test
    fun aCancelledGesturePutsTheTextBackAndLeavesNoUndoStep() {
        draft.write("hi")
        move(Offset(80f, 0f))
        val placed = laid()
        move(Offset(0f, 90f), cancelled = true)
        assertEquals(placed, laid())
        draft.undo()
        assertFalse(draft.canUndo)
    }

    @Test
    fun aGestureThatWasCancelledNoLongerMovesTheText() {
        draft.write("hi")
        val before = laid()
        val carry = assertNotNull(draft.carryWords())
        carry.end(cancelled = true)
        carry.to(carry.start.moved(Offset(100f, 0f)))
        assertEquals(before, laid())
    }

    @Test
    fun theMiddleOfTheTextNeverLeavesThePaper() {
        draft.write("hi")
        listOf(Offset(5000f, 0f), Offset(-9000f, 400f), Offset(0f, 9000f), Offset(-700f, -8000f)).forEach { by ->
            move(by)
            val centre = EvenLayout().frame(laid()).center
            assertTrue((centre - Offset(500f, 500f)).getDistance() <= 401f, "$by left it at $centre")
        }
    }

    @Test
    fun theSizeStaysWithinItsLimits() {
        draft.write("hi")
        transform(zoom = 100f)
        assertEquals(600, laid().size)
        transform(zoom = 0.001f)
        assertEquals(60, laid().size)
    }

    @Test
    fun aTurnSnapsUprightWithinFourDegreesAndKeepsAnyOther() {
        draft.write("hi")
        transform(turn = 2f)
        assertEquals(0, laid().tilt)
        transform(turn = 5f)
        assertEquals(5, laid().tilt)
        transform(turn = 353f)
        assertEquals(0, laid().tilt)
        transform(turn = 190f)
        assertEquals(-170, laid().tilt)
    }

    @Test
    fun aTurnAroundAnotherPointCarriesTheTextAroundIt() {
        val start = WordsPlace(Offset(600f, 500f), 100f, 0f)
        val turned = start.transformed(Offset(500f, 500f), Offset(10f, 0f), 90f, 2f)
        assertTrue(abs(turned.centre.x - 510f) < 0.1f && abs(turned.centre.y - 700f) < 0.1f, "$turned")
        assertEquals(200f, turned.size)
        assertEquals(90f, turned.tilt)
    }

    @Test
    fun aSizeAtItsLimitDoesNotPushTheTextAwayFromTheFingers() {
        val start = WordsPlace(Offset(600f, 500f), 600f, 0f)
        assertEquals(start.centre, start.transformed(Offset(500f, 500f), Offset.Zero, 0f, 3f).centre)
    }

    @Test
    fun anotherPaperLaysUntouchedTextAgainAndLeavesPlacedText() {
        draft.write("hi")
        draft.paper = Paper.PAPER_BLUE
        assertEquals(90, laid().size)
        draft.paper = Paper.PAPER_YELLOW
        move(Offset(50f, 0f))
        val placed = laid()
        draft.paper = Paper.PAPER_BLUE
        assertEquals(placed, laid())
    }

    @Test
    fun typingOnKeepsThePlaceAndClearingTheTextForgetsIt() {
        draft.write("hi")
        move(Offset(50f, 60f))
        val centre = EvenLayout().frame(laid()).center
        draft.write("hi there")
        assertTrue((EvenLayout().frame(laid()).center - centre).getDistance() < 1.5f)
        draft.write("")
        assertNull(draft.words.laid)
        draft.write("yo")
        assertEquals(AUTO_TILT, laid().tilt)
        assertNull(draft.words.place)
    }

    @Test
    fun undoOfAStrokeKeepsTheTextTypedSince() {
        draft.addStroke(listOf(GridPoint(1, 1), GridPoint(50, 50)))
        draft.write("later")
        draft.undo()
        assertTrue(draft.items.isEmpty())
        assertEquals("later", draft.words.typed)
    }

    @Test
    fun aRemovedTextComesBackWithItsPlaceByUndo() {
        draft.write("hi")
        move(Offset(50f, 60f))
        val placed = laid()
        draft.removeWords()
        assertTrue(draft.empty)
        assertFalse(draft.hasContent)
        draft.undo()
        assertEquals(placed, laid())
    }

    @Test
    fun blankTextIsNoSticker() {
        draft.write("   ")
        assertNull(draft.words.laid)
        assertNull(draft.carryWords())
        assertFalse(draft.hasContent)
    }

    @Test
    fun aTextWithNoRoomIsRefusedAndCanBeShortened() {
        draft.write("a".repeat(ROOM))
        assertFalse(draft.write("a".repeat(ROOM + 1)))
        assertEquals(ROOM, draft.words.typed.length)
        assertTrue(draft.full)
        assertTrue(draft.write("a".repeat(ROOM - 1)))
        assertFalse(draft.full)
    }

    @Test
    fun theStickerCarriesTheStrokesAndTheTextWhereItStands() {
        draft.addStroke(listOf(GridPoint(1, 1), GridPoint(50, 50)))
        draft.write("hi")
        move(Offset(50f, 0f))
        val sticker = draft.sticker()
        assertEquals(2, sticker.items.size)
        assertEquals(laid(), sticker.items.last().text)
    }

    // Releases up to v0.30.2 draw a text of a sticker as one line.
    @Test
    fun aReaderThatDrawsOneLineOfATextStillShowsEveryWord() {
        val measurer = TextMeasurer(createFontFamilyResolver(), Density(4f), LayoutDirection.Ltr)
        draft.words.layout = PaperWords(MarkPen(measurer, FontFamily.Default))
        draft.write(SENTENCE)

        val shown = draft.sticker().items.flatMap { item ->
            val line = measurer.measure(assertNotNull(item.text).text, softWrap = false, maxLines = 1)
            line.layoutInput.text.text.substring(0, line.getLineEnd(0, visibleEnd = true)).split(" ")
        }

        assertEquals(SENTENCE.split(" "), shown)
    }
}
