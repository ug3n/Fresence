package app.fresence.ui.room.sticker

import app.fresence.model.GridPoint
import app.fresence.model.STICKER_MAX_BYTES
import app.fresence.model.isValid
import app.fresence.model.rgb
import app.fresence.ui.onboarding.sample.Sample
import fresence.content.v1.Ink
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DraftColorTest {
    private val draft = StickerDraft(Sample.friends, Sample.theo, "Theo").apply { words.layout = EvenLayout() }
    private val line = listOf(GridPoint(100, 500), GridPoint(900, 500))

    @Test
    fun eachColourKeepsItsOwnStrokesAndAnInkTakesThePenBack() {
        draft.useColor(0xFF8800)
        draft.addStroke(line)
        draft.useColor(0xEE2244)
        draft.addStroke(line)
        draft.pickInk(Ink.INK_RED)
        draft.addStroke(line)

        assertEquals(listOf(0xFF8800, 0xEE2244, null), draft.items.map { it.rgb })
        assertEquals(List(3) { Ink.INK_RED }, draft.items.map { it.ink })
        assertNull(draft.color)
    }

    @Test
    fun theTypedWordsTakeTheirOwnColour() {
        draft.write("lunch?")
        draft.useColor(0x8833FF)

        assertNull(draft.words.items.single().rgb)
        assertTrue(draft.useWordsColor(0x00BBDD))
        assertEquals(0x00BBDD, draft.sticker().items.single().rgb)
        assertEquals(Ink.INK_BLUE, draft.sticker().items.single().ink)

        draft.useWordsColor(null)
        assertNull(draft.sticker().items.single().rgb)
        assertEquals(Ink.INK_BLACK, draft.sticker().items.single().ink)
    }

    @Test
    fun aDraftFullOfColouredStrokesStaysWithinTheStickerLimit() {
        draft.write("lunch?")
        draft.useWordsColor(0xFFFFFF)
        val random = Random(7)
        var colour = 0xFFFFFF
        do {
            draft.useColor(colour--)
        } while (draft.addStroke(List(6) { GridPoint(random.nextInt(0, 1001), random.nextInt(0, 1001)) }))

        assertTrue(draft.full)
        assertTrue(draft.size <= STICKER_MAX_BYTES)
        assertTrue(draft.toStick().isValid())
    }
}
