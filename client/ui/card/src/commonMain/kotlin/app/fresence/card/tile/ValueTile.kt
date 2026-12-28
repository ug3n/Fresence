@file:Suppress("ktlint:compose:multiple-emitters-check")

package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.fresence.card.motion.tileMotion
import app.fresence.card.resources.Res
import app.fresence.card.resources.flight_today
import app.fresence.card.resources.tile_missing
import app.fresence.card.resources.unit_days_short
import app.fresence.card.resources.unit_hours_short
import app.fresence.card.resources.unit_minutes_short
import app.fresence.card.sky.at
import app.fresence.model.ValueLook
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.holdsDate
import app.fresence.model.look
import app.fresence.model.startsAt
import app.fresence.model.toInstant
import app.fresence.protocol.SlotFallback
import app.fresence.protocol.TileCondition
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Symbol
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.time.Direction
import app.fresence.uikit.time.Span
import app.fresence.uikit.time.agoText
import app.fresence.uikit.time.clockText
import app.fresence.uikit.time.coarseSpan
import app.fresence.uikit.time.dayText
import app.fresence.uikit.time.direction
import app.fresence.uikit.time.elapsedText
import app.fresence.uikit.time.inText
import app.fresence.uikit.time.leftSpan
import app.fresence.uikit.time.localTimeText
import app.fresence.uikit.time.signedHours
import fresence.content.v1.Element
import fresence.content.v1.Form
import fresence.content.v1.Fraction
import fresence.content.v1.TextValue
import fresence.content.v1.TileShape
import fresence.content.v1.TimeMode
import fresence.content.v1.Value
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private const val RING_LABELED_VALUE_FRACTION = 0.6f
private val WideRingMaxSize = 22.sp
private val SentenceMaxSize = 20.sp
private val ShapedSentenceMaxSize = 16.sp
private val SentenceLineHeight = 1.2.em
private const val SENTENCE_LINES = 2

@Composable
private fun sentenceStyle(): TextStyle = LocalTextStyle.current.copy(fontWeight = FontWeight.Medium, lineHeight = SentenceLineHeight)

val Widget.timeMode: TimeMode get() = measure?.time_mode ?: TimeMode.TIME_MODE_UNSPECIFIED

internal val Widget.ownIcon: String? get() = icon.takeIf { it.isNotEmpty() }

internal val Widget.shownSymbol: String? get() = ownIcon ?: source?.let(::builtinSymbol)

private val MeasureReading.shapeForms: List<Form> get() = shape.forms

internal fun Widget.shownForm(reading: MeasureReading?): Form? {
    val form = shownForm
    val forms = reading?.shapeForms ?: return form
    return if (form == Form.FORM_TEXT || form in forms) form else forms.first()
}

@Composable
fun valueText(widget: Widget, reading: MeasureReading?): String {
    val missing = stringResource(Res.string.tile_missing)
    reading ?: return missing
    reading.time?.let { return relativeText(widget, it) ?: missing }
    bytesText(reading)?.let { return it }
    return reading.text ?: percentOf(reading) ?: missing
}

@Composable
private fun relativeText(widget: Widget, time: Instant): String? = when (derivedAtMinute(widget.timeMode to time) { direction(widget.timeMode, time, it) }) {
    Direction.UNTIL -> inText(time)
    Direction.SINCE -> agoText(time)
    null -> null
}

@Composable
private fun Widget.directedTime(reading: MeasureReading?): Instant? =
    reading?.time?.takeIf { time -> derivedAtMinute(timeMode to time) { direction(timeMode, time, it) } != null }

@Composable
private fun valueFallbacks(reading: MeasureReading?, bare: Boolean): Map<SlotFallback, String> {
    val percent = reading?.let(::percentOf)
    return listOfNotNull(
        compactBytesText(reading)?.let { SlotFallback.COMPACT to it },
        percent?.let { SlotFallback.PERCENT to it },
        percent?.takeIf { bare }?.let { SlotFallback.NUMBER to it.removeSuffix(PERCENT_SIGN) },
    ).toMap()
}

internal val MeasureReading?.fraction: Float get() = (this?.fill ?: 0f).coerceIn(0f, 1f)

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun BoxWithConstraintsScope.ValueTile(view: WidgetView, fill: Color, reserve: Dp = 0.dp) {
    val date = view.widget.ownDate(LocalZone.current)
    if (date == null) return HeldValueForms(view, fill, reserve)
    val widget = view.widget.countingBothWays()
    if (widget.drawsDateTile(date)) return DateTile(widget, date)
    if (widget.closeSpan(date) != null) return ValueForms(widget, MeasureReading(time = date), fill, reserve)
    DayClock(date) { day ->
        if (day == null) {
            TimerForm(widget, MeasureReading(text = stringResource(Res.string.flight_today)), Modifier.padding(inset()))
        } else {
            ValueForms(widget, MeasureReading(time = day), fill, reserve)
        }
    }
}

@Composable
private fun BoxWithConstraintsScope.HeldValueForms(view: WidgetView, fill: Color, reserve: Dp) =
    ValueForms(view.widget, heldValue(view.reading()), fill, reserve)

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun BoxWithConstraintsScope.ValueForms(widget: Widget, reading: MeasureReading?, fill: Color, reserve: Dp) {
    val pad = Modifier.padding(inset())
    val charge = if (widget.source == BATTERY_SOURCE) reading.charge() else null
    val form = widget.shownForm(reading)
    when (form) {
        Form.FORM_NUMBER -> NumberForm(widget, reading, charge, pad)
        Form.FORM_FIGURE -> figureOf(widget.source)?.let { figure ->
            val used = reading?.usedBytes
            val total = reading?.totalBytes
            val layout = storageLayout(widget.cols, widget.rows)
            if (used != null && total != null && total > 0 && figure in StorageFigures &&
                layout != StorageLayout.CELL
            ) {
                StorageForm(widget, figure, layout, reading, used, total, pad)
            } else {
                FigureForm(widget, figure, valueText(widget, reading), reading, charge)
            }
        }
            ?: RingForm(Form.FORM_RING, widget, reading, wavy = false)
        Form.FORM_RING -> {
            if (widget.source == STEPS_SOURCE) {
                StepsForm(widget, reading, fill)
            } else if (widget.source == SLEEP_SOURCE) {
                SleepForm(widget, reading)
            } else if (widget.source in LoadSources) {
                LoadForm(widget, reading)
            } else {
                RingForm(Form.FORM_RING, widget, reading, wavy = false, widget.shownSymbol)
            }
        }
        Form.FORM_CHIP -> ChipTile(widget, reading, pad)
        Form.FORM_DIAL -> RingForm(Form.FORM_DIAL, widget, reading, wavy = tileMotion(), color = charge.levelColor())
        Form.FORM_CLOCK -> ClockForm(widget, reading, pad)
        Form.FORM_TIMER -> {
            val start = widget.directedTime(reading)
            if (start != null) {
                UnitCellsForm(widget, start, pad)
            } else if (LocalTileShape.current == TileShape.TILE_SHAPE_HEART) {
                HeartCount(widget, null)
            } else {
                TimerForm(widget, reading, pad)
            }
        }
        else -> when {
            widget.drawsUptimeSign -> UptimeSign(widget, reading)
            widget.drawsAppBoard -> AppBoard(widget, reading)
            else -> TextForm(widget, reading, reserve, pad)
        }
    }
}

@Composable
internal fun uptimeText(since: Instant): String {
    val elapsed = derivedAtMinute(since) { it - since }
    val days = stringResource(Res.string.unit_days_short)
    val hours = stringResource(Res.string.unit_hours_short)
    val minutes = stringResource(Res.string.unit_minutes_short)
    return elapsedText(elapsed, days, hours, minutes)
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun TextForm(widget: Widget, reading: MeasureReading?, reserve: Dp, modifier: Modifier) {
    val text = reading?.time?.takeIf { widget.source == UPTIME_SOURCE }?.let { uptimeText(it) } ?: valueText(widget, reading)
    val subtext = reading?.subtext
    ValueRuleLayout(Form.FORM_TEXT, widget, reading, modifier) { TextLook(widget, text, subtext, reserve) }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun TextLook(widget: Widget, text: String, subtext: String?, reserve: Dp) {
    val sentence = sentenceStyle()
    if (widget.shownShape.polygon != null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            RuleText("value", text, style = sentence.copy(fontSize = ShapedSentenceMaxSize), textAlign = TextAlign.Center, unruledLines = Int.MAX_VALUE)
        }
        return
    }
    val labelStyle = MaterialTheme.typography.labelMedium.copy(fontSize = LabelMaxSize)
    val tint = muted()
    if (widget.label.isEmpty()) {
        Row(Modifier.fillMaxSize().padding(end = reserve), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            widget.ownIcon?.takeIf { shows("icon") }?.let { Box(Modifier.slot("icon")) { IconBadge(it) } }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                if (!subtext.isNullOrEmpty() && shows("subtext")) RuleText("subtext", subtext, style = labelStyle, color = tint)
                RuleText("value", text, style = sentence.copy(fontSize = SentenceMaxSize), unruledLines = SENTENCE_LINES)
            }
        }
        return
    }
    val icon = widget.labelIcon?.takeIf { shows("icon") }
    val source = widget.source?.let { sourceName(it) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (icon != null || shows("label")) {
            Row(Modifier.fillMaxWidth().padding(end = reserve), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                if (icon != null) Symbol(icon, Modifier.slot("icon"), size = LabelIconSize, tint = tint)
                if (shows("label")) {
                    val iconWhenCut = widget.ownIcon?.takeIf { icon == null }?.let { own -> @Composable { Symbol(own, size = LabelIconSize, tint = tint) } }
                    RuleText(
                        "label",
                        widget.label,
                        style = labelStyle,
                        color = tint,
                        fallbacks = source?.let {
                            mapOf(SlotFallback.SHORT to it)
                        }.orEmpty(),
                        icon = iconWhenCut,
                    )
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomStart) {
            RuleText("value", text, style = sentence.copy(fontSize = SentenceMaxSize), unruledLines = SENTENCE_LINES)
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
private fun NumberForm(widget: Widget, reading: MeasureReading?, charge: Charge?, modifier: Modifier) {
    val text = valueText(widget, reading)
    val fallbacks = valueFallbacks(reading, bare = widget.source == BATTERY_SOURCE)
    val color = charge.levelColor()
    ValueRuleLayout(Form.FORM_NUMBER, widget, reading, modifier) {
        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            CenteredLabel(widget)
            Row(verticalAlignment = Alignment.CenterVertically) {
                RuleText(
                    "value",
                    text,
                    Modifier.weight(1f, fill = false),
                    style = valueStyle().copy(fontSize = ValueMaxSize),
                    color = color,
                    textAlign = TextAlign.Center,
                    fallbacks = fallbacks,
                    shrinkFirst = true,
                )
                if (charge?.charging == true && shows("bolt")) Symbol(BOLT_SYMBOL, Modifier.slot("bolt"), size = BatteryGlyphSize)
            }
        }
    }
}

@Composable
internal fun CenteredLabel(widget: Widget) {
    val tint = muted()
    val icon = widget.labelIcon
    val label = widget.label.takeIf { it.isNotEmpty() && shows("label") }
    if (icon == null && label == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Symbol(icon, size = LabelIconSize, tint = tint)
        if (label != null) {
            val iconWhenCut = widget.ownIcon?.takeIf { icon == null }?.let { own -> @Composable { Symbol(own, size = LabelIconSize, tint = tint) } }
            RuleText("label", label, style = MaterialTheme.typography.labelMedium.copy(fontSize = LabelMaxSize), color = tint, icon = iconWhenCut)
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun BoxWithConstraintsScope.RingForm(
    form: Form,
    widget: Widget,
    reading: MeasureReading?,
    wavy: Boolean,
    icon: String? = null,
    color: Color = LocalContentColor.current,
) {
    val text = valueText(widget, reading)
    val fallbacks = valueFallbacks(reading, bare = true)
    TileInner(padding = PaddingValues(inset()), contentAlignment = Alignment.Center) {
        ValueRuleLayout(form, widget, reading, Modifier) { RingLook(widget, text, fallbacks, reading.fraction, wavy, icon.takeIf { shows("icon") }, color) }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun BoxWithConstraintsScope.RingLook(
    widget: Widget,
    text: String,
    fallbacks: Map<SlotFallback, String>,
    fraction: Float,
    wavy: Boolean,
    icon: String?,
    color: Color,
) {
    val label = widget.label.takeIf { it.isNotEmpty() && shows("label") }
    val labelStyle = MaterialTheme.typography.labelMedium.copy(fontSize = LabelMaxSize)
    val height = maxHeight
    val diameter = min(maxWidth, height)
    if (maxWidth > height * WIDE_RING_RATIO) {
        Row(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Ring(fraction, wavy, height, icon, color)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (label != null) {
                    val tint = muted()
                    RuleText("label", label, style = labelStyle, color = tint, icon = widget.ownIcon?.let { { Symbol(it, size = LabelIconSize, tint = tint) } })
                }
                RuleText("value", text, style = valueStyle().copy(fontSize = WideRingMaxSize), fallbacks = fallbacks, shrinkFirst = true)
            }
        }
        return
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Ring(fraction, wavy, diameter, icon, color) { inner ->
            val shownLabel = label?.takeIf { inner >= MinRingLabelBox }
            val valueModifier = if (shownLabel != null) Modifier.weight(1f, fill = false).heightIn(max = inner * RING_LABELED_VALUE_FRACTION) else Modifier
            RuleText(
                "value",
                text,
                valueModifier,
                style = valueStyle().copy(fontSize = ValueMaxSize),
                textAlign = TextAlign.Center,
                fallbacks = fallbacks,
                shrinkFirst = true,
            )
            if (shownLabel != null) RuleText("label", shownLabel, style = labelStyle, color = muted())
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun Ring(
    fraction: Float,
    wavy: Boolean,
    diameter: Dp,
    icon: String?,
    color: Color = LocalContentColor.current,
    center: (@Composable ColumnScope.(inner: Dp) -> Unit)? = null,
) {
    val stroke = max(MinRingStroke, diameter * RING_STROKE_FRACTION)
    val inner = (diameter - stroke * 2) * 0.72f
    Box(contentAlignment = Alignment.Center) {
        RingMeter({ fraction }, wavy, diameter, stroke, color = color)
        Column(Modifier.size(inner), Arrangement.Center, Alignment.CenterHorizontally) {
            if (icon != null && center == null) Symbol(icon, Modifier.slot("icon"), size = inner * RING_ICON_FRACTION)
            if (icon != null && center != null && inner >= MinRingCaptionBox) Symbol(icon, Modifier.slot("icon"), size = inner * RING_ICON_FRACTION / 2)
            center?.invoke(this, inner)
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun IconBadge(icon: String) {
    Box(Modifier.size(BadgeSize).background(LocalContentColor.current.copy(alpha = BADGE_ALPHA), CircleShape), contentAlignment = Alignment.Center) {
        Symbol(icon, size = BadgeIconSize)
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun BoxWithConstraintsScope.ClockForm(widget: Widget, reading: MeasureReading?, modifier: Modifier) {
    widget.directedTime(reading)?.let { return UnitCellsForm(widget, it, modifier) }
    ClockReading(widget, reading, modifier)
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
private fun ClockReading(widget: Widget, reading: MeasureReading?, modifier: Modifier) {
    val time = reading?.time
    val labeled = widget.label.isNotEmpty()
    val tall = widget.rows > 1
    val wide = widget.cols > 1
    val missing = stringResource(Res.string.tile_missing)
    val valueStyle = valueStyle().copy(fontSize = ValueMaxSize)
    ValueRuleLayout(Form.FORM_CLOCK, widget, reading, modifier) {
        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            if (labeled || tall || time == null) CenteredLabel(widget)
            if (time == null) {
                RuleText("value", reading?.text ?: missing, style = valueStyle, textAlign = TextAlign.Center, unruledLines = 2)
                return@Column
            }
            val clock = localTimeText(time)
            val text = if (tall || wide) clockText(time) else clock
            RuleText(
                "value",
                text,
                Modifier.weight(1f, fill = false),
                style = valueStyle,
                textAlign = TextAlign.Center,
                fallbacks = mapOf(SlotFallback.SHORT to clock),
                shrinkFirst = true,
            )
            if (labeled && !tall) return@Column
            val span = relativeText(widget, time)
            val caption = if (tall || wide) span else dayText(time) ?: span
            if (caption != null && shows("caption")) RuleText("caption", caption, style = MaterialTheme.typography.labelSmall, color = muted())
        }
    }
}

private val TimerTextLayout = ValueRule.layouts.single { it.form?.wire == "timer" && it.sizes == null }

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun TimerForm(widget: Widget, reading: MeasureReading?, modifier: Modifier) {
    val text = reading?.text ?: stringResource(Res.string.tile_missing)
    val conditions = setOfNotNull(TileCondition.LABELED.takeIf { widget.label.isNotEmpty() })
    RuleLayout(TimerTextLayout, conditions, widget to text, modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            CenteredLabel(widget)
            RuleText("value", text, style = valueStyle().copy(fontSize = ValueMaxSize), textAlign = TextAlign.Center)
        }
    }
}

data class MeasureReading(
    val text: String? = null,
    val subtext: String? = null,
    val estimate: Boolean = false,
    val fill: Float? = null,
    val parts: List<Float> = emptyList(),
    val time: Instant? = null,
    val usedBytes: Long? = null,
    val totalBytes: Long? = null,
    val charging: Boolean = false,
    val count: Long? = null,
    val minutes: Int? = null,
    val pastMinutes: List<Int> = emptyList(),
    // Set for a script's or a command's value only.
    val look: ValueLook? = null,
) {
    val hasBytes: Boolean get() = usedBytes != null && (totalBytes ?: 0) > 0

    val shape: ValueShape
        get() = when {
            time != null -> ValueShape.TIME
            fill != null -> ValueShape.FILL
            else -> ValueShape.TEXT
        }
}

private const val STEPS_DAY_HOURS = 24
private const val SECONDS_PER_MINUTE = 60

internal val Widget.ownsDate: Boolean get() = measure?.let { it.ref?.element.isNullOrEmpty() && it.holdsDate } == true

internal val Widget.picksTime: Boolean get() = ownsDate && measure?.at != null

internal fun Widget.ownDate(zone: TimeZone): Instant? = measure?.takeIf { ownsDate }?.startsAt(zone)

@Composable
private fun Widget.drawsDateTile(date: Instant): Boolean =
    LocalTileShape.current == TileShape.TILE_SHAPE_ROUNDED && cols > 1 && rows <= 2 && shownForm(MeasureReading(time = date)) == Form.FORM_TIMER

private fun Widget.countingBothWays(): Widget = copy(measure = measure?.copy(time_mode = TimeMode.TIME_MODE_UNSPECIFIED))

internal data class CloseSpan(val span: Span, val ahead: Boolean)

@Composable
internal fun Widget.closeSpan(date: Instant): CloseSpan? {
    val timed = picksTime
    return derivedAtMinute(date to timed) { now ->
        val left = date - now
        when {
            !timed || left.absoluteValue >= 1.days -> null
            left.isPositive() -> CloseSpan(leftSpan(left), ahead = true)
            else -> CloseSpan(coarseSpan(left), ahead = false)
        }
    }
}

// Whole calendar days in every form: the date and today become UTC midnights under a clock held at today.
@Composable
private fun DayClock(date: Instant, content: @Composable (Instant?) -> Unit) {
    val zone = LocalZone.current
    val today = derivedAtMinute(zone) { it.toLocalDateTime(zone).date }
    val day = date.toLocalDateTime(zone).date
    val dayNow = remember(today) { mutableStateOf(today.atStartOfDayIn(TimeZone.UTC)) }
    CompositionLocalProvider(LocalNow provides dayNow, LocalMinute provides dayNow, LocalZone provides TimeZone.UTC) {
        content(day.takeIf { it != today }?.atStartOfDayIn(TimeZone.UTC))
    }
}

internal fun WidgetView.reading(): MeasureReading? {
    widget.ownDate(TimeZone.UTC)?.let { return MeasureReading(time = it) }
    val elements = (state as? WidgetState.Shown)?.elements.orEmpty()
    return widget.source?.let { elements[it]?.element?.reading() }
}

internal fun Element.reading(): MeasureReading? = (battery ?: accessory?.battery)?.let { MeasureReading(fill = it.level, charging = it.charging) }
    ?: load?.let { MeasureReading(fill = it.fraction, parts = it.per_core) }
    ?: storage?.let { bytesReading(it.used_bytes, it.total_bytes) }
    ?: uptime?.let { MeasureReading(time = it.since?.toInstant()) }
    ?: steps?.let { stepsReading(it.count, it.goal, it.per_hour) }
    ?: sleep?.let { sleepReading((it.duration?.getSeconds() ?: 0L) / SECONDS_PER_MINUTE, it.past_minutes) }
    ?: app?.let { MeasureReading(text = it.name.takeIf(String::isNotEmpty)) }
    ?: time_zone?.let { MeasureReading(text = "UTC" + signedHours(it.utc_offset_s / SECONDS_PER_MINUTE)) }
    ?: dnd?.let { MeasureReading(time = it.until?.toInstant()) }
    ?: value_?.let(::valueReading)

private fun bytesReading(used: Long, total: Long, base: MeasureReading = MeasureReading()): MeasureReading =
    if (total > 0) base.copy(fill = base.fill?.takeIf { it > 0f } ?: (used.toFloat() / total), usedBytes = used, totalBytes = total) else base

private fun stepsReading(count: Int, goal: Int, perHour: List<Int>): MeasureReading {
    val peak = perHour.maxOrNull()?.takeIf { it > 0 }
    return MeasureReading(
        text = count.toString(),
        fill = if (goal > 0) count.toFloat() / goal else null,
        parts = perHour.take(STEPS_DAY_HOURS).map { if (peak == null) 0f else it.toFloat() / peak },
        count = count.toLong(),
    )
}

private fun sleepReading(minutes: Long, past: List<Int>) = MeasureReading(
    text = minutes.toString(),
    fill = (minutes.toFloat() / SLEEP_GOAL_MINUTES).coerceAtMost(1f),
    minutes = minutes.toInt(),
    pastMinutes = past,
)

private fun valueReading(value: Value): MeasureReading? = bodyReading(value)?.copy(look = value.look())

private fun bodyReading(value: Value): MeasureReading? = value.text?.let { labelReading(it, null) }
    ?: value.fraction?.let(::fractionReading)
    ?: value.bytes?.let { bytesReading(it.used_bytes, it.total_bytes, it.fraction?.let(::fractionReading) ?: MeasureReading()) }
    ?: value.time?.let { MeasureReading(time = it.time?.toInstant()) }

private fun fractionReading(fraction: Fraction) = labelReading(fraction.label ?: TextValue(), fraction)

private fun labelReading(label: TextValue, fraction: Fraction?) = MeasureReading(
    text = label.text.takeIf(String::isNotEmpty),
    subtext = label.subtext.takeIf(String::isNotEmpty),
    estimate = label.estimate,
    fill = fraction?.fill,
    parts = fraction?.parts.orEmpty(),
    charging = label.subtext.isNotEmpty(),
)
