package app.fresence.client.tiles

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal class WidthTable(val chars: String, val other: Int, val faces: Map<String, List<Int>>, val kerns: Map<String, Map<String, Int>> = emptyMap())

/**
 * Text widths per unit of size for the faces of the card's scene player, from a table of their advances
 * and kerning pairs: the runner has
 * no UI to measure with.
 */
object TileTextWidths {
    private val table by lazy { Json.decodeFromString<WidthTable>(resource("widths.json")) }
    private val index by lazy { table.chars.withIndex().associate { (at, char) -> char.code to at } }

    fun widthOf(text: String, face: String): Float {
        if (face == "icon") return 1f
        val known = if (face in table.faces) face else "strong"
        val widths = table.faces.getValue(known)
        val alone = text.codePoints().mapToObj { code -> index[code]?.let(widths::get) ?: table.other }.mapToInt { it }.sum()
        val kerns = table.kerns[known].orEmpty()
        return (alone + text.windowed(2).sumOf { kerns[it] ?: 0 }) / 1000f
    }
}
