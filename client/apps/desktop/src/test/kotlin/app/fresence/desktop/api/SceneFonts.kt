package app.fresence.desktop.api

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import app.fresence.card.scene.SceneTexts
import app.fresence.card.scene.rememberSceneTexts
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.Typeface
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.roundToInt

private const val FONT_DIR = "../../ui/design/src/commonMain/composeResources/font"
private const val SIZE = 100f
private const val UNITS_PER_PX = 1000
private const val PAIRS_PER_LINE = 32
private const val SHORTEST_KERN = 25
private const val LIGATURE_LOOKUP = 4
private const val TABULAR = "0123456789 .,:;#$%+-=<>\u00a2\u00a3\u00a4\u00a7\u00ac\u00b1\u00d7\u00f7\u20ac\u20b9\u2212\u2248\u2260\u2264\u2265"
private const val EXTENSION_LOOKUP = 7
private const val LIGATING = "ftT"

private val ascii = (' '..'~').toList()
private val latin = ('\u00a0'..'\u017f').toList()
private val punctuation = ('\u2010'..'\u2027') + ('\u2030'..'\u203a') + "\u20ac\u20bd\u2116\u2122\u2190\u2191\u2192\u2193\u2212".toList()
private val symbols = (latin + punctuation).filterNot { it.isLetter() }
private val russian = ('\u0410'..'\u044f') + "\u0401\u0451".toList()
private val cyrillicBlock = ('\u0400'..'\u045f') + "\u0490\u0491".toList()
private val iconNameChars = ('a'..'z') + ('0'..'9') + '_'

private val layoutOf = SceneTexts::class.java.declaredMethods.single { it.name == "layout" }.apply { isAccessible = true }

private fun SceneTexts.laid(text: String, face: String, tabular: Boolean = false) = layoutOf.invoke(this, text, face, SIZE, null, tabular) as TextLayoutResult

internal fun <T> SceneTexts.part(name: String): T {
    @Suppress("UNCHECKED_CAST")
    return SceneTexts::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
}

private fun TextLayoutResult.between(from: Int, to: Int) = getHorizontalPosition(to, true) - getHorizontalPosition(from, true)

private fun units(px: Float) = (px * UNITS_PER_PX).roundToInt()

internal fun appTexts(): SceneTexts {
    var texts: SceneTexts? = null
    val scene = ImageComposeScene(1, 1, Density(1f)) { texts = rememberSceneTexts() }
    try {
        scene.render()
    } finally {
        scene.close()
    }
    return checkNotNull(texts)
}

private fun fontBytes(file: String) = File(FONT_DIR, "$file.ttf").readBytes()

private fun typeface(file: String): Typeface = checkNotNull(FontMgr.default.makeFromData(Data.makeFromBytes(fontBytes(file))))

private fun Typeface.has(char: Char) = getUTF32Glyph(char.code) != 0.toShort()

private fun js(text: String) = text.map {
    when {
        it == '"' || it == '\\' -> "\\$it"
        it in ' '..'~' -> it.toString()
        else -> "\\u%04x".format(it.code)
    }
}.joinToString("", "\"", "\"")

private fun SceneTexts.advance(char: Char, face: String) = laid(char.toString(), face).between(0, 1)

/** Whether the pair is one cluster, whose inner position is the middle of it. */
private fun SceneTexts.joins(pair: String, face: String): Boolean {
    val laid = laid(pair, face)
    return units(laid.between(0, 1)) == units(laid.between(1, 2))
}

private fun SceneTexts.kerns(face: String, chars: List<Char>, advances: Map<Char, Float>): List<String> = chars.flatMap { first ->
    val kerned = if (first in LIGATING) {
        chars.map { second ->
            second to laid("$first$second ", face).between(0, 2) - advances.getValue(first) - advances.getValue(second)
        }
    } else {
        chars.chunked(PAIRS_PER_LINE).flatMap { seconds ->
            val line = laid(seconds.joinToString("") { "$first$it " }, face)
            seconds.mapIndexed { i, second -> second to line.between(3 * i, 3 * i + 1) - advances.getValue(first) }
        }
    }
    kerned.map { (second, px) -> "$first$second" to units(px) }
        .filter { (_, kern) -> kern <= -SHORTEST_KERN || kern >= SHORTEST_KERN }
        .map { (pair, kern) -> "${js(pair)}:$kern" }
}

private fun SceneTexts.table(face: String, font: Typeface, advanced: List<Char>, paired: List<Char>): String {
    val chars = advanced.filter(font::has)
    val advances = chars.associateWith { advance(it, face) }
    val widths = chars.map { units(advances.getValue(it)) }.chunked(16).joinToString("") { "        ${it.joinToString(",")},\n" }
    val kern = kerns(face, paired.filter(font::has), advances).chunked(8).joinToString("") { "        ${it.joinToString(",")},\n" }
    val tab = chars.filter { it in TABULAR }.joinToString(",") { "${js("$it")}:${units(laid("$it", face, tabular = true).between(0, 1))}" }
    val letters = paired.filter { font.has(it) && it.isLetter() }
    val joined = chars.filter { it in LIGATING }
        .flatMap { first -> letters.map { "$first$it" } }
        .filter { joins(it, face) }
        .joinToString(" ", postfix = " ")
    return "{\n    chars: ${js(chars.joinToString(""))},\n    tab: {$tab},\n    joined: ${js(joined)},\n" +
        "    adv: [\n$widths    ],\n    kern: {\n$kern    },\n}"
}

private fun SceneTexts.monoTable(font: Typeface): String {
    val widths = (ascii + latin + punctuation).filter(font::has).map { units(advance(it, "mono")) }
    val every = widths.first()
    check(widths.all { it == every }) { "mono is not monospaced: ${widths.distinct()}" }
    return "{ every: $every }"
}

private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 0xffff

private fun ByteBuffer.list(at: Int, base: Int = at) = List(u16(at)) { base + u16(at + 2 + 2 * it) }

private fun ByteBuffer.covered(at: Int): List<Int> = if (u16(at) == 1) {
    List(u16(at + 2)) { u16(at + 4 + 2 * it) }
} else {
    List(u16(at + 2)) { at + 4 + 6 * it }.flatMap { u16(it)..u16(it + 2) }
}

private fun ByteBuffer.ligatures(): List<List<Int>> {
    val gsub = List(u16(4)) { 12 + 16 * it }.single { getInt(it) == 0x47535542 }.let { getInt(it + 8) }
    val lookups = gsub + u16(gsub + 8)
    return list(lookups).flatMap { lookup ->
        val type = u16(lookup)
        list(lookup + 4, lookup).flatMap { sub ->
            val extended = type == EXTENSION_LOOKUP
            val table = if (extended) sub + getInt(sub + 4) else sub
            if ((if (extended) u16(sub + 2) else type) != LIGATURE_LOOKUP) return@flatMap emptyList()
            covered(table + u16(table + 2)).zip(list(table + 4, table)).flatMap { (first, set) ->
                list(set).map { ligature -> listOf(first) + List(u16(ligature + 2) - 1) { u16(ligature + 4 + 2 * it) } }
            }
        }
    }
}

private fun iconNames(): List<String> {
    val font = typeface("material_symbols_rounded")
    val chars = iconNameChars.associateBy { font.getUTF32Glyph(it.code).toInt() and 0xffff }
    return ByteBuffer.wrap(fontBytes("material_symbols_rounded")).ligatures()
        .filter { glyphs -> glyphs.all(chars::containsKey) }
        .map { glyphs -> glyphs.map(chars::getValue).joinToString("") }
        .distinct()
        .sorted()
}

private fun SceneTexts.iconTable(): String {
    val names = iconNames()
    val icon = laid("home", "icon")
    val width = units(icon.getLineRight(0) - icon.getLineLeft(0))
    val lines = names.chunked(10).joinToString(" +\n") { "        ${js(it.joinToString(" ", postfix = " "))}" }
    return "{\n    baseline: ${units(icon.firstBaseline)},\n    width: $width,\n    height: ${units(icon.multiParagraph.height)},\n" +
        "    names:\n$lines,\n}"
}

private fun fontTables(): Map<String, String> {
    val texts = appTexts()
    val measurer = texts.part<TextMeasurer>("measurer")
    val cyrillic = texts.part<FontFamily>("cyrillic")
    val faces = texts.part<Map<String, FontFamily>>("faces").keys
    val flex = typeface("google_sans_flex")
    val sans = typeface("google_sans")
    val tables = LinkedHashMap<String, String>()
    for (face in faces) {
        when (face) {
            "icon" -> tables[face] = texts.iconTable()
            "mono" -> tables[face] = texts.monoTable(typeface("google_sans_code"))
            else -> {
                tables[face] = texts.table(face, flex, ascii + latin + punctuation, ascii + symbols)
                val fallback = SceneTexts(measurer, mapOf(face to cyrillic, "strong" to cyrillic), null)
                tables["$face-cyrillic"] = fallback.table(face, sans, ascii + latin + punctuation + cyrillicBlock, ascii + russian + symbols)
            }
        }
    }
    return tables
}

internal fun fonts(record: String): String {
    val written = HashMap<String, String>()
    val tables = fontTables().entries.joinToString("\n") { (name, table) ->
        val same = written.putIfAbsent(table, name)
        "FONTS[${js(name)}] = ${same?.let { "FONTS[${js(it)}]" } ?: table};\n"
    }
    return """// Generated from SceneText.kt and its fonts, record with: $record

// Widths are in 1/100000 of the text size: adv follows chars, kern adds to a pair.
export var FONTS = {};

""" + tables
}
