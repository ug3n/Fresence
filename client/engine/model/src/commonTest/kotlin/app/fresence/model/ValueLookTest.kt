package app.fresence.model

import fresence.content.v1.Fraction
import fresence.content.v1.TextValue
import fresence.content.v1.Value
import fresence.content.v1.ValueColor
import fresence.content.v1.ValueMood
import fresence.content.v1.ValueView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ValueLookTest {
    private val text = Value(text = TextValue("x"))
    private val level = Value(fraction = Fraction(fill = 0.5f))
    private val bars = Value(fraction = Fraction(fill = 0.5f, parts = listOf(0.1f, 0.9f)))

    @Test
    fun anUnaskedViewFollowsTheData() {
        assertEquals(ScriptView.Plain, text.look().view)
        assertEquals(ScriptView.Level, level.look().view)
        assertEquals(ScriptView.Bars, bars.look().view)
        assertEquals(ScriptView.Slots(3, 20), text.copy(count = 3, max = 20).look().view)
        assertEquals(ScriptView.Agent(ValueMood.VALUE_MOOD_WAITING), text.copy(mood = ValueMood.VALUE_MOOD_WAITING).look().view)
    }

    @Test
    fun anAskedViewWinsAndCarriesTheColor() {
        val days = bars.copy(view = ValueView.VALUE_VIEW_DAYS, color = ValueColor.VALUE_COLOR_TERTIARY)
        assertEquals(ValueLook(ScriptView.Days, ValueColor.VALUE_COLOR_TERTIARY), days.look())
        assertNull(days.lookViolation())
    }

    @Test
    fun aViewWithoutItsDataIsRefusedAndDrawnFromTheData() {
        for (view in listOf(ValueView.VALUE_VIEW_DAYS, ValueView.VALUE_VIEW_SLOTS, ValueView.VALUE_VIEW_AGENT, ValueView.VALUE_VIEW_BARS)) {
            assertNotNull(level.copy(view = view).lookViolation(), view.name)
            assertEquals(ScriptView.Level, level.copy(view = view).look().view, view.name)
        }
        assertNotNull(text.copy(view = ValueView.VALUE_VIEW_LEVEL).lookViolation())
    }

    @Test
    fun countAndMoodBelongToTheirViewsOnly() {
        assertNotNull(text.copy(view = ValueView.VALUE_VIEW_PLAIN, count = 1, max = 2).lookViolation())
        assertNotNull(text.copy(view = ValueView.VALUE_VIEW_PLAIN, mood = ValueMood.VALUE_MOOD_DONE).lookViolation())
        assertNotNull(text.copy(mood = ValueMood.VALUE_MOOD_DONE, count = 1, max = 2).lookViolation())
        assertNotNull(text.copy(count = 3, max = 2).lookViolation())
        assertNotNull(text.copy(count = 1).lookViolation())
    }
}
