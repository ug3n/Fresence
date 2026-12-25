@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.tile

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.fresence.protocol.SlotFallback
import app.fresence.protocol.TileRuleSlot
import kotlin.jvm.JvmName
import kotlin.math.ceil

val MinFitSize = 11.sp
internal const val TILE_FLOOR_SP = 8.5f
internal val FitLineHeight = 1.2.em
val TextCut = SemanticsPropertyKey<Unit>("TextCut")
val FitFontSize = SemanticsPropertyKey<TextUnit>("FitFontSize")
val TileSlot = SemanticsPropertyKey<String>("TileSlot")

fun Modifier.slot(id: String): Modifier = semantics { set(TileSlot, id) }

internal class SharedTextMeasurer(val measurer: TextMeasurer, val fonts: FontFamily.Resolver, val density: Density, val direction: LayoutDirection) {
    fun serves(fonts: FontFamily.Resolver, density: Density, direction: LayoutDirection): Boolean =
        fonts == this.fonts && density == this.density && direction == this.direction
}

internal val LocalTileTextMeasurer = staticCompositionLocalOf<SharedTextMeasurer?> { null }

private const val GRID_TEXT_CACHE_SIZE = 32

@Composable
internal fun rememberSharedTextMeasurer(): SharedTextMeasurer {
    val fonts = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return remember(fonts, density, direction) { SharedTextMeasurer(TextMeasurer(fonts, density, direction, GRID_TEXT_CACHE_SIZE), fonts, density, direction) }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun tileTextMeasurer(): TextMeasurer {
    val shared = LocalTileTextMeasurer.current
    return if (shared?.serves(LocalFontFamilyResolver.current, LocalDensity.current, LocalLayoutDirection.current) ==
        true
    ) {
        shared.measurer
    } else {
        rememberTextMeasurer()
    }
}

internal val TextStyle.fitLineHeight: TextUnit get() = if (lineHeight.isEm) lineHeight else FitLineHeight

@Composable
fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = 1,
    textAlign: TextAlign? = null,
    minSize: TextUnit = MinFitSize,
    maxSize: TextUnit = style.fontSize,
    onFit: (Boolean) -> Unit = {},
) = FitText(AnnotatedString(text), modifier, style, color, maxLines, textAlign, minSize, maxSize, onFit)

@Composable
fun FitText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = 1,
    textAlign: TextAlign? = null,
    minSize: TextUnit = MinFitSize,
    maxSize: TextUnit = style.fontSize,
    onFit: (Boolean) -> Unit = {},
) {
    var cut by remember { mutableStateOf(false) }
    var overflowed by remember { mutableStateOf(false) }
    val largest = maxSize * style.numeralScale()
    val autoSize = remember(minSize, largest) { FitSize(if (minSize.value < largest.value) minSize else largest, largest) }
    var fontSize by remember(autoSize) { mutableStateOf(largest) }
    val shown = fontSize
    val pass = remember { LookaheadPass() }
    Text(
        text,
        modifier.layout { measurable, constraints ->
            pass.enter(isLookingAhead)
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }.then(if (cut || overflowed) Modifier.semantics { set(TextCut, Unit) } else Modifier).semantics { set(FitFontSize, shown) },
        color = color,
        style = style.copy(lineHeight = style.fitLineHeight),
        autoSize = autoSize,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        textAlign = textAlign,
        onTextLayout = {
            if (pass.settles) {
                cut = !it.fits()
                overflowed = it.hasVisualOverflow
                fontSize = autoSize.chosen
                onFit(!cut)
            }
        },
    )
}

private class LookaheadPass {
    private var lookedAhead = false
    private var current = true
    val settles get() = current

    fun enter(lookingAhead: Boolean) {
        lookedAhead = lookedAhead || lookingAhead
        current = lookingAhead || !lookedAhead
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
fun FitText(
    texts: List<String>,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = 1,
    textAlign: TextAlign? = null,
    minSize: TextUnit = MinFitSize,
    maxSize: TextUnit = style.fontSize,
    dropWhenNoneFits: Boolean = false,
    onFit: (Boolean) -> Unit = {},
) = FitText(texts.map(::AnnotatedString), modifier, style, color, maxLines, textAlign, minSize, maxSize, dropWhenNoneFits, onFit)

@Composable
@JvmName("FitAnnotatedText")
@Suppress("ktlint:standard:max-line-length")
fun FitText(
    texts: List<AnnotatedString>,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = 1,
    textAlign: TextAlign? = null,
    minSize: TextUnit = MinFitSize,
    maxSize: TextUnit = style.fontSize,
    dropWhenNoneFits: Boolean = false,
    onFit: (Boolean) -> Unit = {},
) {
    val fits = remember(texts) { BooleanArray(texts.size) }
    var shown by remember(texts) { mutableIntStateOf(0) }
    if (shown == NONE_FITS) return
    // onTextLayout runs inside measure, so the first fitting candidate is placed in the frame it is laid out in; semantics follow a frame later.
    Layout({
        texts.forEachIndexed { index, text ->
            FitText(
                text,
                if (index ==
                    shown
                ) {
                    Modifier
                } else {
                    Modifier.clearAndSetSemantics {}
                },
                style = style, color = color, maxLines = maxLines, textAlign = textAlign, minSize = minSize, maxSize = maxSize, onFit = {
                    fits[index] =
                        it
                },
            )
        }
    }, modifier) { measurables, constraints ->
        val picked = measurables.withIndex().firstNotNullOfOrNull { (index, measurable) ->
            measurable.measure(constraints).takeIf { fits[index] || !dropWhenNoneFits && index == measurables.lastIndex }?.let { index to it }
        }
        shown = picked?.first ?: NONE_FITS
        onFit(picked != null && fits[picked.first])
        val placeable = picked?.second
        layout(placeable?.width ?: 0, placeable?.height ?: 0) { placeable?.place(0, 0) }
    }
}

private const val NONE_FITS = -1

private data class FitSize(val min: TextUnit, val max: TextUnit) : TextAutoSize {
    var chosen: TextUnit = max
        private set

    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit =
        fitFontSize(min, max, fontScale) { performLayout(constraints, text, it) }.also { chosen = it }
}

internal fun fitFontSize(min: TextUnit, max: TextUnit, fontScale: Float = 1f, layout: (TextUnit) -> TextLayoutResult): TextUnit {
    val atMax = layout(max)
    if (atMax.fits()) return max
    val min = smallestFit(min.value, fontScale).sp
    val steps = (max.value - min.value).toInt().coerceAtLeast(0)
    // Wrapped lines break at words, so the size of several lines does not follow the font size closely enough to guess from.
    val guess = if (atMax.layoutInput.maxLines == 1) atMax.fillingStep(max) - 1 else null
    val step = firstFitting(1, steps + 1, guess) { layout((max.value - it).sp).fits() }
    return if (step <= steps) (max.value - step).sp else min
}

internal fun smallestFit(min: Float, fontScale: Float): Float = if (fontScale > 1f) maxOf(min / fontScale, TILE_FLOOR_SP) else min

internal class TextPick(val text: String, val size: TextUnit, val fits: Boolean)

internal fun TileRuleSlot?.textForms(text: String, fallbacks: Map<SlotFallback, String>): List<String> =
    (listOf(text) + this?.fallbacks.orEmpty().mapNotNull(fallbacks::get).filter { it.isNotBlank() }).distinct()

internal fun TileRuleSlot?.fitSizes(numeralScale: Float, largest: Float): ClosedRange<Float> {
    if (this == null) return MinFitSize.value..largest
    val (min, max) = fit ?: return largest..largest
    return min..minOf(max * numeralScale, largest).coerceAtLeast(min)
}

internal fun TextMeasurer.pick(
    forms: List<String>,
    style: TextStyle,
    sizes: ClosedRange<Float>,
    maxLines: Int,
    constraints: Constraints,
    fontScale: Float,
    decorate: (String, TextUnit) -> AnnotatedString,
    shrinkFirst: Boolean,
    oneLineFirst: Boolean,
): TextPick {
    val bounds = Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)
    fun layout(text: String, size: TextUnit, lines: Int = maxLines): TextLayoutResult {
        val sized = style.copy(fontSize = size, lineHeight = style.fitLineHeight)
        return measure(decorate(text, size), sized, TextOverflow.Ellipsis, maxLines = lines, constraints = bounds)
    }
    val max = sizes.endInclusive.sp
    if (oneLineFirst && maxLines > 1) {
        forms.forEach { form ->
            val size = fitFontSize(sizes.start.sp, max, fontScale) { layout(form, it, lines = 1) }
            if (layout(form, size, lines = 1).fits()) return TextPick(form, size, fits = true)
        }
    }
    if (shrinkFirst) {
        forms.dropLast(1).forEach { form ->
            val size = fitFontSize(sizes.start.sp, max, fontScale) { layout(form, it) }
            if (layout(form, size).fits()) return TextPick(form, size, fits = true)
        }
    }
    forms.dropLast(1).firstOrNull { layout(it, max).fits() }?.let { return TextPick(it, max, fits = true) }
    val last = forms.last()
    var lastFitting: TextUnit? = null
    val size = fitFontSize(sizes.start.sp, max, fontScale) { size -> layout(last, size).also { if (it.fits()) lastFitting = size } }
    return TextPick(last, size, fits = size == lastFitting || layout(last, size).fits())
}

// A line's width and height scale with its font size: the step at which the line laid out at max would just fill the box.
private fun TextLayoutResult.fillingStep(max: TextUnit): Int {
    val constraints = layoutInput.constraints
    val widthRatio = if (constraints.hasBoundedWidth) constraints.maxWidth / multiParagraph.intrinsics.maxIntrinsicWidth else Float.POSITIVE_INFINITY
    val heightRatio = if (constraints.hasBoundedHeight) constraints.maxHeight / multiParagraph.height else Float.POSITIVE_INFINITY
    return ceil(max.value * (1 - minOf(widthRatio, heightRatio, 1f))).toInt()
}

// Smallest step in [low, high) that fits, or high when none does; fits grows with the step.
// Gallops from the guess until a probe flips, then bisects; without a guess bisects from the start.
private inline fun firstFitting(low: Int, high: Int, guess: Int?, fits: (Int) -> Boolean): Int {
    var low = low
    var high = high
    var next = guess ?: low
    var reach = 1
    var lastFit: Boolean? = null
    var bracketed = guess == null
    while (low < high) {
        val step = if (bracketed) (low + high) / 2 else next.coerceIn(low, high - 1)
        val fit = fits(step)
        if (fit) high = step else low = step + 1
        next = if (fit) step - reach else step + reach
        reach *= 2
        bracketed = bracketed || (lastFit != null && lastFit != fit)
        lastFit = fit
    }
    return high
}

fun TextLayoutResult.fits(): Boolean =
    !didOverflowHeight && !isLineEllipsized(lineCount - 1) && !splitsWord() && (0 until lineCount).all { getLineRight(it) - getLineLeft(it) <= size.width + 1 }

private fun TextLayoutResult.splitsWord(): Boolean {
    val text = layoutInput.text
    return (0 until lineCount - 1).any { line ->
        val end = getLineEnd(line)
        end in 1 until text.length && text[end - 1].isWordPart() && text[end].isWordPart()
    }
}

private fun Char.isWordPart(): Boolean = isLetterOrDigit() || this in NumberSeparators

private const val NumberSeparators = ":.,"
