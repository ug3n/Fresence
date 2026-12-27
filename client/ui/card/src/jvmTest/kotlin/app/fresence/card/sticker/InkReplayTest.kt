package app.fresence.card.sticker

import app.fresence.model.GridPoint
import app.fresence.model.Stroke
import fresence.content.v1.Ink
import fresence.content.v1.StickerText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InkReplayTest {
    private val words = StickerMark.Words(Ink.INK_BLACK, StickerText("hi", 100, 100, 100, 0))
    private fun lines(count: Int) = StickerMark.Lines(Ink.INK_RED, List(count) { Stroke(10, listOf(GridPoint(0, it), GridPoint(900, it))) })

    @Test
    fun theTextIsWrittenBeforeTheLinesWhereverItLies() {
        val replay = InkReplay(listOf(lines(1), words))

        assertEquals(0f, replay.share(0, 0.1f))
        assertTrue(replay.share(1, 0.1f) > 0f)
        assertEquals(1f, replay.share(1, 0.7f))
        assertTrue(replay.share(0, 0.7f) in 0.1f..0.9f)
    }

    @Test
    fun aShortTextBesideABigDrawingStillTakesItsTime() {
        val replay = InkReplay(listOf(words, lines(60)))

        assertTrue(replay.share(0, 0.2f) < 1f)
        assertEquals(2_000, replay.millis)
    }

    @Test
    fun onlyWhatWasDrawnOverTheOwnersMarksIsReplayed() {
        val replay = InkReplay(listOf(words, lines(60), lines(1)), standing = 2)

        assertEquals(listOf(1f, 1f, 0f), List(3) { replay.share(it, 0f) })
        assertTrue(replay.share(2, 0.5f) in 0.4f..0.6f)
        assertEquals(InkReplay(listOf(lines(1))).millis, replay.millis)
    }

    @Test
    fun everythingIsWholeAtTheEnd() {
        val marks = listOf(words, lines(3), words, lines(7))
        val replay = InkReplay(marks)

        assertEquals(List(marks.size) { 1f }, marks.indices.map { replay.share(it, 1f) })
        assertEquals(700, InkReplay(emptyList()).millis)
    }
}
