package app.fresence.client.tiles

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal class WidthTable(
    val chars: String,
    val other: Int,
    val tabular: Map<String, Map<String, Int>>,
    val cyrillicTabular: Map<String, Map<String, Int>>,
    val faces: Map<String, List<Int>>,
    val kerns: Map<String, Map<String, Int>> = emptyMap(),
)

/**
 * Text widths per unit of size for the faces of the card's scene player, from a table of their advances
 * and kerning pairs: the runner has
 * no UI to measure with.
 */
object TileTextWidths {
    private val table by lazy { Json.decodeFromString<WidthTable>(resource("widths.json")) }
    private val index by lazy { table.chars.withIndex().associate { (at, char) -> char.code to at } }

    /** [text] may carry running-time placeholders: it is then drawn with equal digits, so its digits and marks have their tabular widths. */
    fun widthOf(text: String, face: String): Float {
        if (face == "icon") return 1f
        val known = if (face in table.faces) face else "strong"
        val widths = table.faces.getValue(known)
        val shown = shownText(text)
        val tabular = if (shown == text) {
            emptyMap()
        } else {
            val tables = if (shown.any { it in '\u0400'..'\u04FF' }) table.cyrillicTabular else table.tabular
            tables.getValue(known).mapKeys { it.key.single().code }
        }
        val alone = shown.codePoints().map { tabular[it] ?: index[it]?.let(widths::get) ?: table.other }.sum()
        val kerns = table.kerns[known].orEmpty()
        return (alone + shown.windowed(2).sumOf { pair -> if (pair.any { it.code in tabular }) 0 else kerns[pair] ?: 0 }) / 1000f
    }
}
