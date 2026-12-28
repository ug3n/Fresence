package app.fresence.client.tiles

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal class WidthTable(
    val chars: String,
    val other: Int,
    val tabular: Map<String, Map<String, Int>>,
    val faces: Map<String, List<Int>>,
    val kerns: Map<String, Map<String, Int>> = emptyMap(),
) {
    private val index by lazy { chars.withIndex().associate { (at, char) -> char.code to at } }

    fun widthOf(text: String, face: String): Float {
        val known = if (face in faces) face else "strong"
        val widths = faces.getValue(known)
        val shown = shownText(text)
        val equal = if (shown == text) emptyMap() else tabular.getValue(known).mapKeys { it.key.single().code }
        val alone = shown.codePoints().map { equal[it] ?: index[it]?.let(widths::get) ?: other }.sum()
        val pairs = kerns[known].orEmpty()
        return (alone + shown.windowed(2).sumOf { pair -> if (pair.any { it.code in equal }) 0 else pairs[pair] ?: 0 }) / 1000f
    }
}

@Serializable
internal class WidthTables(val latin: WidthTable, val cyrillic: WidthTable)

private val Cyrillic = '\u0400'..'\u04FF'

/**
 * Text widths per unit of size for the faces of the card's scene player, from tables of their advances
 * and kerning pairs: the runner has no UI to measure with. The player draws a text with a Cyrillic letter
 * in another font as a whole, digits and Latin included, so such a text has a table of its own.
 */
object TileTextWidths {
    private val tables by lazy { Json.decodeFromString<WidthTables>(resource("widths.json")) }

    /** [text] may carry running-time placeholders: it is then drawn with equal digits, so its digits and marks have their tabular widths. */
    fun widthOf(text: String, face: String): Float = when {
        face == "icon" -> 1f
        text.any { it in Cyrillic } -> tables.cyrillic.widthOf(text, face)
        else -> tables.latin.widthOf(text, face)
    }
}
