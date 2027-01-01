package app.fresence.ui.factory

import app.fresence.model.scene.TileSettingField
import app.fresence.model.tiles.JournalSetup
import fresence.content.v1.FieldValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun field(type: String, min: Double? = null, max: Double? = null) =
    TileSettingField(name = "n", type = type, label = "N", value = null, min = min, max = max)

class TypedSettingTest {
    private fun TileSettingField.kept(text: String) = typed(text)?.let { it.text to it.value }

    @Test
    fun anUnsetTapAmountSaysTheTileDecides() {
        fun hint(own: Double?) = tapAddsField(JournalSetup(null, own, dayStarts = 0, min = null, max = null), "A", "unset", "ml").hint

        assertEquals("unset", hint(own = null))
        assertEquals("250", hint(own = 250.0))
    }

    @Test
    fun theUnitShowsWhileTypingIntoAFieldWithAWordedHint() {
        fun shows(hint: String, focused: Boolean, typed: String) =
            TileSettingField("n", "number", "N", value = null, hint = hint, unit = "ml").showsUnit(focused, typed)

        assertFalse(shows("unset", focused = false, typed = ""))
        assertTrue(shows("unset", focused = true, typed = ""))
        assertTrue(shows("unset", focused = false, typed = "300"))
        assertTrue(shows("250", focused = false, typed = ""))
        assertTrue(shows("", focused = false, typed = ""))
    }

    @Test
    fun anEmptiedFieldTakesTheSettingBack() {
        listOf("text", "number", "key").forEach { assertEquals("" to null, field(it).kept("   ")) }
    }

    @Test
    fun textAndAKeyAreKeptWithoutTheSpacesAround() {
        assertEquals("bob" to FieldValue(text = "bob"), field("text").kept(" bob "))
        assertEquals("s3cret" to FieldValue(key = "s3cret"), field("key").kept(" s3cret\n"))
    }

    @Test
    fun aNumberIsKeptBetweenTheBoundsOfTheProgram() {
        val goal = field("number", min = 1.0, max = 20.0)
        assertEquals("7.5" to FieldValue(number = 7.5), goal.kept("7,5"))
        assertEquals("20" to FieldValue(number = 20.0), goal.kept("99"))
        assertEquals("1" to FieldValue(number = 1.0), goal.kept("-3"))
        assertEquals("1.0E20" to FieldValue(number = 1e20), field("number").kept("100000000000000000000"))
    }

    @Test
    fun whatIsNoNumberIsNotKept() {
        listOf("seven", "1.2.3", "NaN", "1e999").forEach { assertNull(field("number").typed(it), it) }
    }

    @Test
    fun aLongTextStopsAtAWholeCharacter() {
        assertEquals(200, field("text").capped("a".repeat(5_000)).length)
        assertEquals("a".repeat(199), field("text").capped("a".repeat(199) + "😀"))
    }

    @Test
    fun whatIsTypedWhileANewerValueArrivesIsStillStored() {
        val draft = SettingDraft("anna")
        draft.text = ""
        draft.arrived("xxx")
        assertEquals("", draft.text)
        assertEquals("", draft.leave(field("text"))?.text)
    }

    @Test
    fun aFieldNobodyTouchedShowsTheValueThatArrives() {
        val draft = SettingDraft("anna")
        draft.arrived("xxx")
        assertEquals("xxx", draft.text)
        assertNull(draft.leave(field("text")))
    }

    @Test
    fun aKeyStaysUnderItsBytes() {
        assertEquals(799, field("key").capped("a".repeat(5_000)).length)
        assertEquals("я".repeat(399), field("key").capped("я".repeat(500)))
        assertEquals("😀".repeat(199), field("key").capped("😀".repeat(500)))
    }
}
