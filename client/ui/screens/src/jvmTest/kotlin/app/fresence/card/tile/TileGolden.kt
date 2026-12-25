package app.fresence.card.tile

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.LoadedFontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.platform.FontLoadResult
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.Typeface
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.abs

private const val GOLDEN_FORMAT = 4
private const val GOLDEN_DIR = "src/jvmTest/golden/tilefit"
private const val RECORD_VARIABLE = "FRESENCE_RECORD_TILEFIT"
private const val CHANGED_TILES_SHOWN = 10
private const val ROUNDING_PX = 1f
private const val FONT_DIR = "../../ui/design/src/commonMain/composeResources/font"
private val BundledWeights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

private val KeyedTrees = listOf(
    "../../ui/card/src/commonMain",
    "../../ui/card/src/jvmMain",
    "../../ui/design/src/commonMain",
    "../../ui/design/src/jvmMain",
    "../../engine/model/src/commonMain",
    "../../engine/model/src/jvmMain",
    "../../ui/media/src/commonMain",
    "src/commonMain/kotlin/app/fresence/ui/editor/Variants.kt",
    "src/jvmTest/kotlin/app/fresence/ui/app/TestContent.kt",
    "src/jvmTest/kotlin/app/fresence/card/tile/TileRules.kt",
    "src/jvmTest/kotlin/app/fresence/card/tile/CardFixtures.kt",
    "src/jvmTest/kotlin/app/fresence/card/tile/WireFixtures.kt",
)

internal data class MeasureFact(
    val fits: Boolean,
    val lines: Int,
    val sizeSp: Float,
    val weight: Int,
    val letterSpacing: TextUnit,
    val features: String?,
    val lineHeight: TextUnit,
    val align: Int,
    val maxLines: Int,
    val softWrap: Boolean,
    val constraints: Constraints,
    val plainText: Boolean,
    val shape: StyleShape,
    val flex: FlexAxes?,
)

internal data class FlexAxes(val width: Float, val weight: Float, val round: Float) {
    fun cell() = "$width:$weight:$round"

    fun settings() = FontVariation.Settings(FontVariation.width(width), FontVariation.weight(weight.toInt()), FontVariation.Setting(ROUND_AXIS, round))

    companion object {
        private const val ROUND_AXIS = "ROND"

        fun of(family: FontFamily?): FlexAxes? {
            if (family !is LoadedFontFamily) return null
            val axes = (Resolver.resolve(family).value as FontLoadResult).typeface?.variations.orEmpty().associate { it.tag to it.value }
            return FlexAxes(axes["wdth"] ?: return null, axes["wght"] ?: return null, axes[ROUND_AXIS] ?: return null)
        }

        fun parse(cell: String): FlexAxes = cell.split(':').map(String::toFloat).let { FlexAxes(it[0], it[1], it[2]) }
    }
}

internal data class StyleShape(val lhAlign: Int, val lhTrim: Int, val lineBreak: Int, val hyphens: Int) {
    fun cell() = "$lhAlign:$lhTrim:$lineBreak:$hyphens"

    fun lineHeightStyle(): LineHeightStyle? = if (lhAlign < 0 || lhTrim < 0) null else LineHeightStyle(Aligns[lhAlign], Trims[lhTrim])

    fun lineBreak(): LineBreak = Breaks.getOrElse(lineBreak) { LineBreak.Unspecified }

    fun hyphens(): Hyphens = Hyphenations.getOrElse(hyphens) { Hyphens.Unspecified }

    companion object {
        private val Aligns = listOf(
            LineHeightStyle.Alignment.Top,
            LineHeightStyle.Alignment.Center,
            LineHeightStyle.Alignment.Bottom,
            LineHeightStyle.Alignment.Proportional,
        )
        private val Trims = listOf(LineHeightStyle.Trim.FirstLineTop, LineHeightStyle.Trim.LastLineBottom, LineHeightStyle.Trim.Both, LineHeightStyle.Trim.None)
        private val Breaks = listOf(LineBreak.Simple, LineBreak.Heading, LineBreak.Paragraph)
        private val Hyphenations = listOf(Hyphens.None, Hyphens.Auto)

        fun of(style: TextStyle) = StyleShape(
            style.lineHeightStyle?.let { Aligns.indexOf(it.alignment) } ?: -1,
            style.lineHeightStyle?.let { Trims.indexOf(it.trim) } ?: -1,
            Breaks.indexOf(style.lineBreak),
            Hyphenations.indexOf(style.hyphens),
        )

        fun parse(cell: String) = cell.split(':').map(String::toInt).let { StyleShape(it[0], it[1], it[2], it[3]) }
    }
}

internal data class TextFact(
    val slot: String?,
    val text: String,
    val bounds: Rect,
    val box: Rect,
    val sp: Float,
    val cutTag: Boolean,
    val numeral: Boolean,
    val measure: MeasureFact?,
)

internal class TileFact(val name: String, val bounds: Rect, val box: Rect, val shown: Set<String>, val texts: List<TextFact>)

internal class Golden(val key: String, val tiles: List<TileFact>)

internal sealed interface GoldenVerdict {
    object Keep : GoldenVerdict

    object Record : GoldenVerdict

    class Reject(val message: String) : GoldenVerdict
}

internal object TileGolden {
    val key: String by lazy {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("format $GOLDEN_FORMAT\n".toByteArray())
        KeyedTrees.flatMap { File(it).walkTopDown().filter(File::isFile).toList() }
            .sortedBy { it.path }
            .forEach { file ->
                digest.update("${file.path}\n".toByteArray())
                digest.update(file.readBytes())
            }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun names(): List<String> = File(GOLDEN_DIR).list().orEmpty().map { it.removeSuffix(".tsv.gz") }.sorted()

    fun read(name: String): Golden? {
        val file = File("$GOLDEN_DIR/$name.tsv.gz").takeIf(File::isFile) ?: return null
        return runCatching { parse(GZIPInputStream(file.inputStream()).bufferedReader().use { it.readLines() }) }.getOrNull()
    }

    fun write(name: String, tiles: List<TileFact>) {
        val file = File("$GOLDEN_DIR/$name.tsv.gz")
        file.parentFile.mkdirs()
        GZIPOutputStream(file.outputStream()).bufferedWriter().use { it.write(render(key, tiles)) }
    }

    fun restamp(name: String, stored: Golden?) {
        if (recording && stored != null && stored.key != key) write(name, stored.tiles)
    }

    val recording: Boolean get() = System.getenv(RECORD_VARIABLE) == "1"

    fun verdict(name: String, stored: List<TileFact>?, fresh: List<TileFact>, record: Boolean): GoldenVerdict {
        if (stored == null) return if (record) GoldenVerdict.Record else GoldenVerdict.Reject("no golden for $name: ${recordHint(name)}")
        val changed = changedTiles(stored, fresh)
        if (changed.isEmpty()) return GoldenVerdict.Keep
        if (record) return GoldenVerdict.Record
        val shown = changed.take(CHANGED_TILES_SHOWN).joinToString("\n") { "  $it" }
        val more = changed.size - CHANGED_TILES_SHOWN
        return GoldenVerdict.Reject(
            "the golden of $name differs in ${changed.size} tiles:\n$shown" + (if (more > 0) "\n  and $more more" else "") +
                "\n${firstDifference(stored, fresh, changed.first())}\n${recordHint(name)}",
        )
    }

    private fun recordHint(name: String) =
        "if the change is meant, record it with $RECORD_VARIABLE=1 FRESENCE_OFFLOAD_OFF=1 tools/build/gradle :screens:jvmTest --tests '*$name' and commit $GOLDEN_DIR/$name.tsv.gz"

    private fun firstDifference(stored: List<TileFact>, fresh: List<TileFact>, name: String): String {
        val before = stored.firstOrNull { it.name == name }
        val after = fresh.firstOrNull { it.name == name }
        val index = firstDifferentLine(before, after) ?: 0
        val beforeLines = before?.let(::renderTile)?.lines().orEmpty()
        val afterLines = after?.let(::renderTile)?.lines().orEmpty()
        return "first difference in $name:\n  golden: ${beforeLines.getOrNull(index)}\n  fresh:  ${afterLines.getOrNull(index)}"
    }

    internal fun changedTiles(stored: List<TileFact>, fresh: List<TileFact>): List<String> {
        val before = stored.associateBy { it.name }
        val after = fresh.associateBy { it.name }
        return (fresh.map { it.name } + stored.map { it.name }.filter { it !in after }).distinct().filter {
            firstDifferentLine(before[it], after[it]) != null
        }
    }

    private fun firstDifferentLine(old: TileFact?, new: TileFact?): Int? {
        if (old == null || new == null) return 0
        if (inHostFont(old) || inHostFont(new)) return null
        val sameFrame = old.shown == new.shown && old.texts.size == new.texts.size &&
            near(old.bounds.atOrigin(), new.bounds.atOrigin()) && near(old.box.atOrigin(), new.box.atOrigin())
        if (!sameFrame) return 0
        return old.texts.indices.firstOrNull { !sameText(old, new, it) }?.plus(1)
    }

    private fun inHostFont(tile: TileFact) = tile.texts.any { !coveredByBundledFont(it.text, it.numeral) }

    private fun sameText(oldTile: TileFact, newTile: TileFact, index: Int): Boolean {
        val old = oldTile.texts[index]
        val new = newTile.texts[index]
        return old.slot == new.slot && old.text == new.text && old.sp == new.sp && old.cutTag == new.cutTag && old.numeral == new.numeral &&
            near(old.bounds.translate(-oldTile.bounds.topLeft), new.bounds.translate(-newTile.bounds.topLeft)) &&
            near(old.box.translate(-oldTile.box.topLeft), new.box.translate(-newTile.box.topLeft)) && old.measure == new.measure
    }

    private fun Rect.atOrigin() = translate(-topLeft)

    private fun near(old: Rect, new: Rect) = abs(old.left - new.left) <= ROUNDING_PX && abs(old.top - new.top) <= ROUNDING_PX &&
        abs(old.right - new.right) <= ROUNDING_PX && abs(old.bottom - new.bottom) <= ROUNDING_PX

    internal fun render(key: String, tiles: List<TileFact>): String = "key\t$key\n" + tiles.joinToString("") { renderTile(it) }

    private fun renderTile(tile: TileFact): String = buildString {
        append("T\t${escape(tile.name)}\t${rect(tile.bounds)}\t${rect(tile.box)}\t${tile.shown.sorted().joinToString(",")}\n")
        tile.texts.forEach { text ->
            val cells = listOf(
                "X",
                text.slot ?: "-",
                escape(text.text),
                rect(text.bounds),
                rect(text.box),
                text.sp.toString(),
                flag(text.cutTag),
                flag(text.numeral),
                text.measure?.let(::measure) ?: "-",
            )
            append(cells.joinToString("\t")).append('\n')
        }
    }

    internal fun parse(lines: List<String>): Golden {
        val key = lines.first().split('\t')[1]
        val tiles = mutableListOf<TileFact>()
        var header: List<String>? = null
        var texts = mutableListOf<TextFact>()
        fun close() {
            header?.let { tiles += TileFact(unescape(it[1]), rect(it[2]), rect(it[3]), it[4].split(',').filter(String::isNotEmpty).toSet(), texts) }
            texts = mutableListOf()
        }
        lines.drop(1).forEach { line ->
            val cells = line.split('\t')
            if (cells[0] == "T") {
                close()
                header = cells
            } else {
                texts += TextFact(
                    slot = cells[1].takeIf { it != "-" },
                    text = unescape(cells[2]),
                    bounds = rect(cells[3]),
                    box = rect(cells[4]),
                    sp = cells[5].toFloat(),
                    cutTag = cells[6] == "1",
                    numeral = cells[7] == "1",
                    measure = cells[8].takeIf { it != "-" }?.let(::measure),
                )
            }
        }
        close()
        return Golden(key, tiles)
    }

    private fun flag(value: Boolean) = if (value) "1" else "0"

    private fun rect(rect: Rect) = "${rect.left},${rect.top},${rect.right},${rect.bottom}"

    private fun rect(cell: String): Rect = cell.split(',').map(String::toFloat).let { Rect(it[0], it[1], it[2], it[3]) }

    private fun unit(unit: TextUnit) = when {
        unit.isSp -> "sp${unit.value}"
        unit.isEm -> "em${unit.value}"
        else -> "-"
    }

    private fun unit(cell: String): TextUnit = when {
        cell.startsWith("sp") -> cell.drop(2).toFloat().sp
        cell.startsWith("em") -> cell.drop(2).toFloat().em
        else -> TextUnit.Unspecified
    }

    private fun measure(fact: MeasureFact): String = with(fact) {
        listOf(
            flag(fits), lines, sizeSp, weight, unit(letterSpacing), features ?: "-", unit(lineHeight), align, maxLines, flag(softWrap),
            constraints.minWidth, constraints.maxWidth, constraints.minHeight, constraints.maxHeight, flag(plainText), shape.cell(), flex?.cell() ?: "-",
        ).joinToString(";")
    }

    private fun measure(cell: String): MeasureFact = cell.split(';').let {
        MeasureFact(
            it[0] == "1", it[1].toInt(), it[2].toFloat(), it[3].toInt(), unit(it[4]), it[5].takeIf { value -> value != "-" }, unit(it[6]), it[7].toInt(),
            it[8].toInt(), it[9] == "1", Constraints(it[10].toInt(), it[11].toInt(), it[12].toInt(), it[13].toInt()), it[14] == "1", StyleShape.parse(it[15]),
            it[16].takeIf { value -> value != "-" }?.let(FlexAxes::parse),
        )
    }

    private fun escape(text: String) = text.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

    private fun unescape(text: String) = buildString {
        var index = 0
        while (index < text.length) {
            val char = text[index]
            if (char == '\\' && index + 1 < text.length) {
                append(
                    when (text[index + 1]) {
                        't' -> '\t'
                        'n' -> '\n'
                        else -> text[index + 1]
                    },
                )
                index += 2
            } else {
                append(char)
                index++
            }
        }
    }
}

private fun bundledFamily(file: String): FontFamily {
    val bytes = File("$FONT_DIR/$file").readBytes()
    return FontFamily(BundledWeights.map { Font("$file-${it.weight}", bytes, it, FontStyle.Normal, FontVariation.Settings(it, FontStyle.Normal)) })
}

private val SansFamily: FontFamily by lazy { bundledFamily("google_sans.ttf") }

private val FlexBytes by lazy { File("$FONT_DIR/google_sans_flex.ttf").readBytes() }

private val FlexFamilies = ConcurrentHashMap<FlexAxes, FontFamily>()

private fun flexFamilyOf(axes: FlexAxes): FontFamily = FlexFamilies.computeIfAbsent(axes) {
    FontFamily(Font("flex-${it.cell()}", FlexBytes, FontWeight(it.weight.toInt()), variationSettings = it.settings()))
}

private val Resolver by lazy { createFontFamilyResolver() }

private fun bundledTypeface(file: String): Typeface = checkNotNull(FontMgr.default.makeFromData(Data.makeFromBytes(File("$FONT_DIR/$file").readBytes())))

private val SansTypeface by lazy { bundledTypeface("google_sans.ttf") }

private val FlexTypeface by lazy { bundledTypeface("google_sans_flex.ttf") }

private fun coveredByBundledFont(text: String, flex: Boolean): Boolean =
    (if (flex) FlexTypeface else SansTypeface).getStringGlyphs(text.filterNot(Char::isISOControl)).all { it != 0.toShort() }

internal inline fun withLocale(locale: Locale, block: () -> Unit) {
    val previous = Locale.getDefault()
    Locale.setDefault(locale)
    try {
        block()
    } finally {
        Locale.setDefault(previous)
    }
}

internal class Remeasured(val tile: TileFact, private val notes: List<String>) {
    fun disagreements(): List<String> = notes
}

internal fun TileFact.remeasured(density: Density): Remeasured {
    val notes = mutableListOf<String>()
    val measured = texts.map { text ->
        val recorded = text.measure
        if (recorded == null || !recorded.plainText || !coveredByBundledFont(text.text, recorded.flex != null)) return@map text
        val result = measureFact(recorded, text.text, density)
        val fits = result.fits()
        if (fits != recorded.fits || result.lineCount != recorded.lines) {
            notes += "$name: \"${text.text}\" measures fits=$fits lines=${result.lineCount}, the golden has fits=${recorded.fits} lines=${recorded.lines}"
        }
        text.copy(measure = recorded.copy(fits = fits, lines = result.lineCount))
    }
    return Remeasured(TileFact(name, bounds, box, shown, measured), notes)
}

internal fun measureAs(fact: MeasureFact, text: String, sizeSp: Float, density: Density, narrowerPx: Int = 0) = measureFact(
    fact.copy(sizeSp = sizeSp, constraints = fact.constraints.copy(maxWidth = fact.constraints.maxWidth - narrowerPx, minWidth = 0)),
    text,
    density,
)

internal fun fitsBundledFont(fact: MeasureFact, text: String) = coveredByBundledFont(text, fact.flex != null)

private fun measureFact(fact: MeasureFact, text: String, density: Density): androidx.compose.ui.text.TextLayoutResult {
    val style = TextStyle(
        fontFamily = fact.flex?.let(::flexFamilyOf) ?: SansFamily,
        fontSize = fact.sizeSp.sp,
        fontWeight = FontWeight(fact.weight),
        letterSpacing = fact.letterSpacing,
        fontFeatureSettings = fact.features,
        lineHeight = fact.lineHeight,
        textAlign = TextAlign.values().getOrElse(fact.align) { TextAlign.Unspecified },
        lineHeightStyle = fact.shape.lineHeightStyle(),
        lineBreak = fact.shape.lineBreak(),
        hyphens = fact.shape.hyphens(),
    )
    return TextMeasurer(Resolver, density, LayoutDirection.Ltr).measure(
        AnnotatedString(text),
        style,
        TextOverflow.Ellipsis,
        fact.softWrap,
        fact.maxLines,
        constraints = fact.constraints,
    )
}
