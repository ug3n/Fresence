package app.fresence.client.tiles.check

import fresence.content.v1.Date
import fresence.content.v1.FieldValue

private const val ANYWHERE_FROM_CHARS = 4
private const val HOUR = 60

/** The first setting the person filled whose value a comment or a string literal of [programs] holds. */
internal fun writtenSetting(stored: Map<String, FieldValue>, programs: List<String>): String? {
    val texts = programs.flatMap(::writtenTexts)
    return stored.entries.firstOrNull { (_, value) ->
        val words = value.written()?.trim().orEmpty()
        words.isNotEmpty() && texts.any { if (words.length >= ANYWHERE_FROM_CHARS) words in it else words == it.trim() }
    }?.key
}

// A number, a choice and a switch are values of the program itself.
private fun FieldValue.written(): String? = text ?: key ?: place?.name ?: date?.iso() ?: time?.let { "${two(it / HOUR)}:${two(it % HOUR)}" }

private fun Date.iso() = "$year-${two(month)}-${two(day)}"

private fun two(number: Int) = number.toString().padStart(2, '0')
