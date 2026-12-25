package app.fresence.model

import fresence.content.v1.Value
import fresence.content.v1.ValueColor
import fresence.content.v1.ValueMood
import fresence.content.v1.ValueView

private const val MAX_SLOTS = 1000

sealed interface ScriptView {
    // One part per day, the text is today.
    data object Days : ScriptView

    data class Slots(val count: Int, val max: Int) : ScriptView

    data class Agent(val mood: ValueMood) : ScriptView

    data object Level : ScriptView

    data object Bars : ScriptView

    data object Plain : ScriptView
}

// color is a role of the viewer's theme, null when the script picked none.
data class ValueLook(val view: ScriptView, val color: ValueColor? = null)

// A view the data cannot fill comes only from another device, and gives way to the one the data does fill.
fun Value.look(): ValueLook = ValueLook(
    view = drawn(view) ?: drawn(derivedView()) ?: ScriptView.Plain,
    color = color.takeIf { it != ValueColor.VALUE_COLOR_UNSPECIFIED },
)

// Why a script's value is refused, in the names of its JSON fields.
fun Value.lookViolation(): String? {
    val asked = view.takeIf { it != ValueView.VALUE_VIEW_UNSPECIFIED } ?: derivedView()
    return when {
        max !in 0..MAX_SLOTS -> "max is from 1 to $MAX_SLOTS"
        count !in 0..max -> "count is from 0 to max"
        max > 0 && asked != ValueView.VALUE_VIEW_SLOTS -> "count and max are only for view slots"
        mood != ValueMood.VALUE_MOOD_UNSPECIFIED && asked != ValueView.VALUE_VIEW_AGENT -> "mood is only for view agent"
        drawn(asked) != null -> null
        asked == ValueView.VALUE_VIEW_SLOTS -> "view slots needs count and max"
        asked == ValueView.VALUE_VIEW_AGENT -> "view agent needs mood"
        asked == ValueView.VALUE_VIEW_LEVEL -> "view level needs fill"
        asked == ValueView.VALUE_VIEW_DAYS -> "view days needs parts"
        else -> "view bars needs parts"
    }
}

private val Value.anyFraction get() = fraction ?: bytes?.fraction

private fun Value.derivedView(): ValueView = when {
    max > 0 -> ValueView.VALUE_VIEW_SLOTS
    mood != ValueMood.VALUE_MOOD_UNSPECIFIED -> ValueView.VALUE_VIEW_AGENT
    anyFraction?.parts?.isNotEmpty() == true -> ValueView.VALUE_VIEW_BARS
    anyFraction != null -> ValueView.VALUE_VIEW_LEVEL
    else -> ValueView.VALUE_VIEW_PLAIN
}

private fun Value.drawn(asked: ValueView): ScriptView? {
    val hasParts = anyFraction?.parts?.isNotEmpty() == true
    return when (asked) {
        ValueView.VALUE_VIEW_UNSPECIFIED -> null
        ValueView.VALUE_VIEW_DAYS -> ScriptView.Days.takeIf { hasParts }
        ValueView.VALUE_VIEW_SLOTS -> ScriptView.Slots(count, max).takeIf { max in 1..MAX_SLOTS && count in 0..max }
        ValueView.VALUE_VIEW_AGENT -> ScriptView.Agent(mood).takeIf { mood != ValueMood.VALUE_MOOD_UNSPECIFIED }
        ValueView.VALUE_VIEW_LEVEL -> ScriptView.Level.takeIf { anyFraction != null }
        ValueView.VALUE_VIEW_BARS -> ScriptView.Bars.takeIf { hasParts }
        ValueView.VALUE_VIEW_PLAIN -> ScriptView.Plain
    }
}
