package app.fresence.ui.room.sticker

import androidx.compose.ui.geometry.Offset
import app.fresence.model.GridPoint
import app.fresence.ui.onboarding.sample.Sample
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeptStickerTest {
    private fun draft(kept: KeptSticker? = null, inPlace: Boolean = false) =
        StickerDraft(Sample.friends, Sample.theo, "Theo", inPlace = inPlace, kept = kept, tool = StickerTool.TEXT)

    private val line = listOf(GridPoint(100, 500), GridPoint(900, 500))

    @Test
    fun aClosedPhoneDraftComesBackAsItWas() {
        val place = WordsPlace(Offset(420f, 610f), 210f, 17f)
        val first = draft()
        first.words.write("coffee", place)
        first.addStroke(line)
        first.paper = Paper.PAPER_BLUE
        first.shape = StickerShape.STICKER_SHAPE_STAR
        val marks = first.items.toList()

        first.keep()
        val again = draft(first.kept)

        assertEquals("coffee", again.words.typed)
        assertEquals(place, again.words.place)
        assertEquals(marks, again.items.toList())
        assertEquals(Paper.PAPER_BLUE, again.paper)
        assertEquals(StickerShape.STICKER_SHAPE_STAR, again.shape)
        assertNull(again.kept)
    }

    @Test
    fun anEmptiedDraftLeavesNothingBehind() {
        val first = draft()
        first.words.write("coffee", null)
        first.keep()
        val again = draft(first.kept)
        again.removeWords()

        again.keep()

        assertNull(again.kept)
    }

    @Test
    fun aDesktopDraftStillWaitsForTheRestoreButton() {
        val first = draft(inPlace = true)
        first.addStroke(line)
        first.keep()
        val again = draft(first.kept, inPlace = true)
        assertTrue(again.empty)
        assertNotNull(again.kept)

        again.restoreKept()

        assertEquals(1, again.items.size)
    }

    @Test
    fun aTextThatDidNotFitDoesNotBlockThePen() {
        val draft = draft()
        while (draft.addStroke(List(24) { GridPoint(it * 40, it * it % 1000) })) Unit
        assertTrue(draft.full)
        draft.undo()
        draft.undo()

        draft.pickTool(StickerTool.PEN)

        assertTrue(draft.addStroke(line))
    }

    @Test
    fun theWidthSliderCoversSixToSixty() {
        assertEquals(6, widthAt(0f))
        assertEquals(60, widthAt(1f))
        assertEquals(14, widthAt(shareOf(14)))
    }
}
