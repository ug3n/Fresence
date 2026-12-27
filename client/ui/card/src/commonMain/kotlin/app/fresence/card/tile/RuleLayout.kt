@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeMeasureScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import app.fresence.card.geometry.GridSize
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.motion.LocalTileMotion
import app.fresence.protocol.SlotCut
import app.fresence.protocol.SlotFallback
import app.fresence.protocol.TileCondition
import app.fresence.protocol.TileRuleLayout
import app.fresence.protocol.TileRuleSlot
import app.fresence.protocol.TileRules
import app.fresence.protocol.WidgetType
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.time.Span
import app.fresence.uikit.time.coarseSpan
import app.fresence.uikit.time.direction
import fresence.content.v1.Form
import fresence.content.v1.Widget
import kotlin.time.Instant

fun TileRuleLayout.candidates(conditions: Set<TileCondition>): List<Set<String>> {
    val active = activeSlots(conditions)
    val ranks = active.mapNotNull { it.drop }.distinct().sorted()
    return listOf(active.map { it.id }.toSet()) + ranks.map { rank -> active.filter { (it.drop ?: Int.MAX_VALUE) > rank }.map { it.id }.toSet() }
}

internal class FitReports {
    private val fits = mutableMapOf<Any, Boolean>()

    fun report(text: Any, fits: Boolean) {
        this.fits[text] = fits
    }

    fun forget(text: Any) {
        fits.remove(text)
    }

    val whole: Boolean get() = fits.values.all { it }
}

internal class RuleSlots(
    private val specs: Map<String, TileRuleSlot>?,
    val shown: Set<String>?,
    internal val reports: FitReports?,
    private val picked: () -> Boolean = { true },
) {
    // False from a new key until the measure picks its candidate: the content recomposes the new data under the old candidate first.
    val settled: Boolean get() = picked()

    val whole: Boolean get() = checkNotNull(reports).whole

    fun shows(id: String): Boolean = shown == null || id in shown

    fun spec(id: String): TileRuleSlot? = specs?.get(id)
}

internal val LocalRuleSlots = staticCompositionLocalOf<RuleSlots?> { null }

private class Chosen(var constraints: Constraints? = null, var index: Int = 0) {
    val picked = mutableStateOf(false)

    // Probe subcompositions stay in the unmerged semantics tree until the next measure pass; bumping this in the placement block runs that pass in the same frame.
    val probed = mutableIntStateOf(0)
    var probesLinger = false
}

private const val KEPT_VERDICTS = 256

internal data class RuleCase(
    val layout: TileRuleLayout?,
    val conditions: Set<TileCondition>,
    val key: Any?,
    val constraints: Constraints,
    val density: Float,
    val fontScale: Float,
    val typography: Typography,
    val style: TextStyle,
)

internal class RuleVerdicts {
    private val known = LinkedHashMap<RuleCase, Int>()

    operator fun get(case: RuleCase): Int? = known.remove(case)?.also { known[case] = it }

    operator fun set(case: RuleCase, candidate: Int) {
        known.remove(case)
        known[case] = candidate
        if (known.size > KEPT_VERDICTS) known.remove(known.keys.first())
    }
}

private enum class ShownSlot { FIRST_TRY, CHOSEN }

private class Mounted(var slot: ShownSlot? = null) {
    fun settle(firstTryStays: Boolean) {
        if (slot == null) slot = if (firstTryStays) ShownSlot.FIRST_TRY else ShownSlot.CHOSEN
    }
}

private inline fun firstWhole(probes: List<RuleSlots>, from: Int, fits: (Int, RuleSlots) -> Boolean): Int =
    (from until probes.lastIndex).firstOrNull { fits(it, probes[it]) } ?: probes.lastIndex

private fun shownSlots(specs: Map<String, TileRuleSlot>?, candidates: List<Set<String>?>, latest: Array<Chosen?>): List<RuleSlots> =
    candidates.mapIndexed { index, it -> RuleSlots(specs, it, if (index == 0) FitReports() else null) { latest[0]?.picked?.value != false } }

@Composable
internal fun shows(id: String): Boolean = LocalRuleSlots.current?.shows(id) ?: true

@Composable
@Suppress("ktlint:compose:content-slot-reused", "ktlint:compose:remember-missing-check", "ktlint:standard:max-line-length")
internal fun RuleLayout(
    layout: TileRuleLayout?,
    conditions: Set<TileCondition>,
    key: Any?,
    modifier: Modifier = Modifier,
    content: @Composable BoxWithConstraintsScope.() -> Unit,
) {
    val density = LocalDensity.current
    val now = LocalNow.current
    val minute = LocalMinute.current
    val specs = remember(layout, conditions) { layout?.activeSlots(conditions)?.associateBy { it.id } }
    val candidates = remember(layout, conditions) { layout?.candidates(conditions) ?: listOf(null) }
    val probes = remember(candidates, key, density) { candidates.map { RuleSlots(specs, it, FitReports()) } }
    val latest = remember { arrayOfNulls<Chosen>(1) }
    val chosen = remember(candidates, key, density) { Chosen().also { latest[0] = it } }
    val shown = remember(candidates) { shownSlots(specs, candidates, latest) }
    val mounted = remember { Mounted() }
    val verdicts = LocalMediaScreen.current?.ruleVerdicts?.takeIf { probes.size > 1 }
    val typography = MaterialTheme.typography
    val style = LocalTextStyle.current
    SubcomposeLayout(modifier) { constraints ->
        chosen.probed.intValue
        var placed: List<Placeable>? = null
        if (chosen.constraints != constraints) {
            val case = RuleCase(layout, conditions, key, constraints, density.density, density.fontScale, typography, style)
            val known = verdicts?.get(case)
            chosen.picked.value = true
            // Most tiles fit whole, so the first mount composes the whole content where it stays instead of a probe and a copy.
            val tries = known == null && mounted.slot == null && probes.size > 1
            if (tries) placed = show(ShownSlot.FIRST_TRY, shown[0], constraints, density, content).takeIf { shown[0].whole }
            mounted.settle(placed != null)
            val probed = known == null && placed == null
            chosen.index = known ?: 0
            if (probed) {
                chosen.index = firstWhole(probes, if (tries) 1 else 0) { index, slots ->
                    probe(index, slots, constraints, density, now, minute, content)
                }
            }
            verdicts?.set(case, chosen.index)
            chosen.constraints = constraints
            chosen.probesLinger = probed && probes.size > 1
        }
        val placeables = placed ?: show(checkNotNull(mounted.slot), shown[chosen.index], constraints, density, content)
        layout(constraints.constrainWidth(placeables.maxOf { it.width }), constraints.constrainHeight(placeables.maxOf { it.height })) {
            placeables.forEach { it.place(0, 0) }
            if (chosen.probesLinger) {
                chosen.probesLinger = false
                Snapshot.withMutableSnapshot { chosen.probed.intValue++ }
            }
        }
    }
}

private fun SubcomposeMeasureScope.show(
    slot: ShownSlot,
    slots: RuleSlots,
    constraints: Constraints,
    density: Density,
    content: @Composable BoxWithConstraintsScope.() -> Unit,
): List<Placeable> = subcompose(slot) {
    Box { CompositionLocalProvider(LocalRuleSlots provides slots) { MeasuredScope(this, constraints, density).content() } }
}.map { it.measure(constraints) }

private fun SubcomposeMeasureScope.probe(
    index: Int,
    slots: RuleSlots,
    constraints: Constraints,
    density: Density,
    now: State<Instant>,
    minute: State<Instant>?,
    content: @Composable BoxWithConstraintsScope.() -> Unit,
): Boolean {
    val frozen = mutableStateOf(Snapshot.withoutReadObservation { now.value })
    subcompose(index) {
        // A subcomposition that is measured but never placed stays in the unmerged semantics tree.
        Box(Modifier.clearAndSetSemantics { hideFromAccessibility() }) {
            CompositionLocalProvider(
                LocalRuleSlots provides slots,
                LocalNow provides frozen,
                LocalMinute provides minute?.let { frozen },
                LocalTileMotion provides false,
            ) {
                MeasuredScope(this, constraints, density).content()
            }
        }
    }.forEach { it.measure(constraints) }
    return slots.whole
}

internal val ValueRule = TileRules.first { it.type == WidgetType.VALUE }

private fun readingConditions(widget: Widget, reading: MeasureReading?, now: Instant): Set<TileCondition> =
    TileCondition.entries.filterTo(mutableSetOf()) { condition ->
        when (condition) {
            TileCondition.LABELED -> widget.label.isNotEmpty() || widget.ownsDate
            TileCondition.ICON -> widget.shownSymbol != null
            TileCondition.READING -> reading != null
            TileCondition.CHARGING -> reading?.charging == true
            TileCondition.PARTS -> reading?.parts.orEmpty().isNotEmpty()
            TileCondition.BYTES -> reading?.hasBytes == true
            TileCondition.AHEAD -> reading?.time?.let { it > now } == true
            TileCondition.DATED -> widget.ownsDate
            TileCondition.DIRECTED -> reading?.time?.let { direction(widget.timeMode, it, now) } != null
            else -> false
        }
    }

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun ValueRuleLayout(form: Form, widget: Widget, value: MeasureReading?, modifier: Modifier, content: @Composable BoxWithConstraintsScope.() -> Unit) {
    val shown = derivedAtMinute(widget to value) { now -> ReadingMinute(widget, value, now) }
    val conditions = shown.conditions
    val layout = remember(widget, conditions) {
        ValueRule.layoutFor(Target(form, widget.source, GridSize(widget.cols, widget.rows), widget.shownShape), conditions)
    }
    RuleLayout(layout, conditions, Triple(widget, value, shown.timeSpan), modifier.fillMaxSize(), content)
}

private data class ReadingMinute(val conditions: Set<TileCondition>, val timeSpan: Span?) {
    constructor(widget: Widget, reading: MeasureReading?, now: Instant) : this(
        readingConditions(widget, reading, now),
        reading?.time?.takeIf { widget.source == UPTIME_SOURCE || direction(widget.timeMode, it, now) != null }?.let { coarseSpan(it - now) },
    )
}

@Composable
private fun reportsFor(slots: RuleSlots?): Any {
    val text = remember { Any() }
    val reports = slots?.reports
    if (reports != null) DisposableEffect(reports) { onDispose { reports.forget(text) } }
    return text
}

@Composable
internal fun RuleText(
    id: String,
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign = TextAlign.Start,
    fallbacks: Map<SlotFallback, String> = emptyMap(),
    unruledLines: Int = 1,
    decorate: (String, TextUnit) -> AnnotatedString = { value, _ -> AnnotatedString(value) },
    shrinkFirst: Boolean = false,
    oneLineFirst: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
) {
    val slots = LocalRuleSlots.current
    val spec = slots?.spec(id)
    val forms = remember(text, fallbacks, spec) { spec.textForms(text, fallbacks) }
    val scale = style.numeralScale()
    val sizes = spec.fitSizes(scale, style.fontSize.value * scale)
    val maxLines = spec?.maxLines ?: unruledLines
    val measurer = tileTextMeasurer()
    val fontScale = LocalDensity.current.fontScale
    val shade = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } }
    val token = reportsFor(slots)
    SubcomposeLayout(modifier.slot(id)) { constraints ->
        val pick = measurer.pick(forms, style, sizes, maxLines, constraints, fontScale, decorate, shrinkFirst, oneLineFirst)
        val iconInstead = !pick.fits && icon != null && spec?.cut == SlotCut.ICON
        slots?.reports?.report(token, pick.fits || iconInstead)
        if (iconInstead) {
            val placeables = subcompose(SlotCut.ICON) { icon() }.map { it.measure(constraints) }
            val width = constraints.constrainWidth(placeables.maxOfOrNull { it.width } ?: 0)
            val height = constraints.constrainHeight(placeables.maxOfOrNull { it.height } ?: 0)
            return@SubcomposeLayout layout(width, height) { placeables.forEach { it.place(0, 0) } }
        }
        val placeable = subcompose(Unit) {
            Text(
                decorate(pick.text, pick.size),
                Modifier.semantics { set(FitFontSize, pick.size) }.then(if (pick.fits) Modifier else Modifier.semantics { set(TextCut, Unit) }),
                color = shade,
                style = style.copy(fontSize = pick.size, lineHeight = style.fitLineHeight),
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                textAlign = textAlign,
            )
        }.single().measure(constraints)
        val baselines = listOf<AlignmentLine>(FirstBaseline, LastBaseline).associateWith { placeable[it] }.filterValues { it != AlignmentLine.Unspecified }
        layout(placeable.width, placeable.height, baselines) { placeable.place(0, 0) }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun RuleTime(
    id: String,
    widest: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign = TextAlign.Start,
    text: @Composable () -> String?,
) {
    val slots = LocalRuleSlots.current
    val measurer = tileTextMeasurer()
    val shade = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } }
    val token = reportsFor(slots)
    SubcomposeLayout(modifier.slot(id)) { constraints ->
        val wide = measurer.measure(widest, style.tabular, maxLines = 1, softWrap = false)
        slots?.reports?.report(token, wide.size.width <= constraints.maxWidth && wide.size.height <= constraints.maxHeight)
        val width = constraints.constrainWidth(wide.size.width)
        val placeables = subcompose(Unit) {
            text()?.let { Text(it, color = shade, style = style.tabular, maxLines = 1, softWrap = false, textAlign = textAlign) }
        }.map { it.measure(Constraints.fixedWidth(width)) }
        layout(width, constraints.constrainHeight(wide.size.height)) { placeables.forEach { it.place(0, 0) } }
    }
}

private val TextStyle.tabular: TextStyle get() = copy(fontFeatureSettings = "tnum")
