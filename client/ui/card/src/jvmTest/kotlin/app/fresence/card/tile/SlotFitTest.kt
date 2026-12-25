package app.fresence.card.tile

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.fresence.protocol.SlotFallback
import app.fresence.protocol.TileRuleSlot
import app.fresence.protocol.TileRules
import java.io.File
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

private const val PHONE_DENSITY = 2.75f
private const val SIZE_SLACK_SP = 0.01f
private const val NUMERAL_SCALE = 0.72f
private const val STYLE_SIZE_SP = 80f

private class FontCase(val name: String, val family: FontFamily, val numerals: Boolean)

private class Text(val forms: List<String>)

private class Box(val widthDp: Int, val heightDp: Int)

private fun fontFamily(file: String): FontFamily {
    val bytes = File("../../ui/design/src/commonMain/composeResources/font/$file").readBytes()
    return FontFamily(androidx.compose.ui.text.platform.Font(file, bytes, FontWeight.Medium))
}

private val Fonts = listOf(
    FontCase("sans", fontFamily("google_sans.ttf"), numerals = false),
    FontCase("flex numerals", fontFamily("google_sans_flex.ttf"), numerals = true),
)

private val Texts = listOf(
    Text(listOf("42%")),
    Text(listOf("23:59")),
    Text(listOf("Диск")),
    Text(listOf("Оперативная память")),
    Text(listOf("Работает над презентацией к пятнице")),
    Text(listOf("Llanfairpwllgwyngyll")),
    Text(listOf("19.5 of 32 GB", "19.5 GB", "61%")),
    Text(listOf("Рабочий созвон с командой разработки", "Созвон")),
)

private val Boxes = listOf(24, 96, 304).flatMap { width -> listOf(16, 28, 52).map { Box(width, it) } }
private val FontScales = listOf(1f, 2f)

private val RuleSlots: List<TileRuleSlot> = TileRules.flatMap { rule -> rule.layouts.flatMap { it.slots } }
    .filter { it.fit != null && !it.graphic }
    .distinctBy { it.fit to it.maxLines }

private fun style(font: FontCase) = TextStyle(
    fontFamily = font.family,
    fontSize = STYLE_SIZE_SP.sp,
    letterSpacing = if (font.numerals) (-0.02).em else 0.em,
    fontFeatureSettings = if (font.numerals) "tnum" else null,
)

private class Outcome(val pick: TextPick, val sizes: ClosedRange<Float>, val floor: Float)

internal enum class Property { SIZE_RANGE, CUT_AT_FLOOR, LARGEST_FITTING, EARLIER_FORM, WIDER_BOX }

internal class Sweep(val count: Int, val problems: Map<Property, List<String>>)

private val Swept: Sweep by lazy { SlotFitTest().sweep() }

class SlotFitTest {
    private val resolver = createFontFamilyResolver()

    private fun measurer(fontScale: Float) = TextMeasurer(resolver, Density(PHONE_DENSITY, fontScale), LayoutDirection.Ltr)

    private fun fit(slot: TileRuleSlot, text: Text, font: FontCase, box: Box, fontScale: Float, width: Int = (box.widthDp * PHONE_DENSITY).toInt()): Outcome {
        val style = style(font)
        val scale = if (font.numerals) NUMERAL_SCALE else 1f
        val sizes = slot.fitSizes(scale, style.fontSize.value * scale)
        val constraints = Constraints(maxWidth = width, maxHeight = (box.heightDp * PHONE_DENSITY).toInt())
        val pick = measurer(fontScale).pick(
            text.forms,
            style,
            sizes,
            slot.maxLines,
            constraints,
            fontScale,
            { value, _ -> androidx.compose.ui.text.AnnotatedString(value) },
            shrinkFirst = false,
            oneLineFirst = false,
        )
        return Outcome(pick, sizes, if (fontScale > 1f) maxOf(sizes.start / fontScale, TILE_FLOOR_SP) else sizes.start)
    }

    internal fun sweep(): Sweep {
        val problems = Property.entries.associateWith { mutableListOf<String>() }
        var count = 0
        RuleSlots.forEach { slot ->
            Texts.forEach { text ->
                Fonts.forEach { font ->
                    Boxes.forEach { box ->
                        FontScales.forEach { fontScale ->
                            count++
                            val where = "fit ${slot.fit} lines ${slot.maxLines} ${text.forms} ${font.name} ${box.widthDp}x${box.heightDp}dp x$fontScale"
                            checks(slot, text, font, box, fontScale).forEach { (property, problem) -> problems.getValue(property) += "$where: $problem" }
                        }
                    }
                }
            }
        }
        return Sweep(count, problems)
    }

    private fun checks(slot: TileRuleSlot, text: Text, font: FontCase, box: Box, fontScale: Float): List<Pair<Property, String>> {
        val outcome = fit(slot, text, font, box, fontScale)
        val pick = outcome.pick
        val size = pick.size.value
        val found = mutableListOf<Pair<Property, String>>()
        if (size > outcome.sizes.endInclusive + SIZE_SLACK_SP || size < outcome.floor - SIZE_SLACK_SP) {
            found += Property.SIZE_RANGE to "is ${size}sp outside ${outcome.floor}..${outcome.sizes.endInclusive}"
        }
        if (!pick.fits) {
            if (pick.text != text.forms.last()) found += Property.CUT_AT_FLOOR to "cut text is \"${pick.text}\", not the last form"
            if (size > outcome.floor + SIZE_SLACK_SP) found += Property.CUT_AT_FLOOR to "cut at ${size}sp above the floor ${outcome.floor}"
        }
        val larger = (size + 1f).coerceAtMost(outcome.sizes.endInclusive)
        if (pick.fits && larger > size + SIZE_SLACK_SP && pick.text == text.forms.last() && layoutFits(slot, pick.text, font, box, fontScale, larger)) {
            found += Property.LARGEST_FITTING to "fits at ${larger}sp but ${size}sp was chosen"
        }
        val earlier = text.forms.dropLast(1).firstOrNull { layoutFits(slot, it, font, box, fontScale, outcome.sizes.endInclusive) }
        if (earlier != null && pick.text != earlier) found += Property.EARLIER_FORM to "\"$earlier\" fits at the largest size, \"${pick.text}\" is shown"
        val last = Text(listOf(text.forms.last()))
        val narrow = fit(slot, last, font, box, fontScale).pick.size.value
        val wide = fit(slot, last, font, box, fontScale, width = (box.widthDp * 2 * PHONE_DENSITY).toInt()).pick.size.value
        if (wide + SIZE_SLACK_SP < narrow) found += Property.WIDER_BOX to "${narrow}sp in ${box.widthDp}dp, ${wide}sp in twice the width"
        return found
    }

    private fun assertNoProblems(property: Property) {
        val sweep = Swept
        assertTrue(sweep.count >= 1_000, "only ${sweep.count} combinations")
        val problems = sweep.problems.getValue(property)
        if (problems.isNotEmpty()) fail("${problems.size} of ${sweep.count} slot fits are wrong:\n" + problems.take(30).joinToString("\n"))
    }

    @Test
    fun theChosenSizeStaysBetweenTheRuleFloorAndItsLargestSize() = assertNoProblems(Property.SIZE_RANGE)

    @Test
    fun aTextThatDoesNotFitIsTheLastFormAtTheFloor() = assertNoProblems(Property.CUT_AT_FLOOR)

    @Test
    fun aFittingTextIsShownAtTheLargestSizeThatFits() = assertNoProblems(Property.LARGEST_FITTING)

    @Test
    fun anEarlierFormThatFitsTheLargestSizeIsPreferredToALaterOne() = assertNoProblems(Property.EARLIER_FORM)

    @Test
    fun aWiderBoxNeverShrinksTheText() = assertNoProblems(Property.WIDER_BOX)

    @Test
    fun theFallbackFormsFollowTheRuleOrderAndSkipBlankOnes() {
        val slot = TileRuleSlot(
            id = "reading",
            role = app.fresence.protocol.SlotRole.VALUE,
            fit = listOf(11f, 20f),
            fallbacks = listOf(SlotFallback.PERCENT, SlotFallback.SHORT, SlotFallback.COMPACT),
        )
        val offered = mapOf(SlotFallback.PERCENT to "61%", SlotFallback.SHORT to " ", SlotFallback.COMPACT to "19.5 GB")
        assertEquals(listOf("19.5 of 32 GB", "61%", "19.5 GB"), slot.textForms("19.5 of 32 GB", offered))
        assertEquals(listOf("61%"), slot.textForms("61%", offered + (SlotFallback.COMPACT to "61%")))
        assertEquals(listOf("x"), null.textForms("x", offered))
    }

    private fun layoutFits(slot: TileRuleSlot, text: String, font: FontCase, box: Box, fontScale: Float, size: Float): Boolean {
        val style = style(font).copy(fontSize = size.sp, lineHeight = 1.2.em)
        val constraints = Constraints(maxWidth = (box.widthDp * PHONE_DENSITY).toInt(), maxHeight = (box.heightDp * PHONE_DENSITY).toInt())
        return measurer(fontScale).measure(text, style, TextOverflow.Ellipsis, maxLines = max(slot.maxLines, 1), constraints = constraints).fits()
    }
}
