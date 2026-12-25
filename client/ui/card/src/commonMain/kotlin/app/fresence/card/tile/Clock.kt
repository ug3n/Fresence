@file:Suppress("ktlint:compose:modifier-without-default-check", "ktlint:compose:multiple-emitters-check", "ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import app.fresence.card.geometry.GridSize
import app.fresence.card.resources.Res
import app.fresence.card.resources.clock_already
import app.fresence.card.resources.clock_gap_hours
import app.fresence.card.resources.clock_gap_none
import app.fresence.card.resources.clock_still
import app.fresence.card.resources.clock_you
import app.fresence.card.resources.type_clock
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.protocol.SlotFallback
import app.fresence.protocol.TileCondition
import app.fresence.protocol.TileRules
import app.fresence.protocol.WidgetType
import app.fresence.uikit.LocalZone
import app.fresence.uikit.now
import app.fresence.uikit.time.DayShift
import app.fresence.uikit.time.clockAt
import app.fresence.uikit.time.dayShift
import app.fresence.uikit.time.hhmm
import app.fresence.uikit.time.isNight
import app.fresence.uikit.time.offsetGapMinutes
import app.fresence.uikit.time.signedHours
import app.fresence.uikit.time.weekdayAt
import app.fresence.uikit.time.weekdayText
import fresence.content.v1.Form
import fresence.content.v1.Widget
import kotlinx.datetime.LocalTime
import kotlinx.datetime.offsetAt
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Instant
import fresence.content.v1.Color as ColorRole

object ClockFace {
    fun hourTurns(time: LocalTime): Float = (time.hour % 12 + time.minute / 60f) / 12f
    fun minuteTurns(time: LocalTime): Float = time.minute / 60f
}

private const val FULL_TURN = 2 * PI

fun handTip(turns: Float, length: Float): Offset {
    val angle = FULL_TURN * turns - PI / 2
    return Offset(length * cos(angle).toFloat(), length * sin(angle).toFloat())
}

enum class ClockLayout { STACKED, ROW, WIDE, DAY_ROW_SHORT, DAY_ROW_LONG, DAY_CORNER, SIDE_BY_SIDE, TALL, FACE_DIAL, FACE_COLUMN }

fun clockLayout(form: Form?, cols: Int, rows: Int): ClockLayout = when {
    form == Form.FORM_FACE && cols <= 1 -> ClockLayout.FACE_DIAL
    form == Form.FORM_FACE && cols <= rows -> ClockLayout.FACE_COLUMN
    cols <= 1 -> ClockLayout.STACKED
    form == Form.FORM_DAY -> when {
        rows >= TALL_MIN_ROWS -> ClockLayout.TALL
        rows == 2 && cols >= SIDE_MIN_COLS -> ClockLayout.SIDE_BY_SIDE
        rows == 2 -> ClockLayout.DAY_CORNER
        cols >= LONG_ROW_MIN_COLS -> ClockLayout.DAY_ROW_LONG
        else -> ClockLayout.DAY_ROW_SHORT
    }
    rows == 1 -> ClockLayout.ROW
    cols > rows -> ClockLayout.WIDE
    else -> ClockLayout.STACKED
}

private const val TALL_MIN_ROWS = 3
private const val SIDE_MIN_COLS = 3
private const val LONG_ROW_MIN_COLS = 4
private const val WIDE_TALL_MIN_COLS = 3
private const val SIDE_ROW_MIN_WIDTH = 160
private const val NARROW_ROW_DIGITS_WEIGHT = 2f
private const val NARROW_ROW_TEXT_WEIGHT = 3f
internal const val GLYPH_NIGHT = "bedtime"
internal const val GLYPH_DAY = "light_mode"
private const val SEGMENT_THERE_ALPHA = 0.10f
private const val SEGMENT_YOU_ALPHA = 0.05f
private const val DOT = " · "
private const val NO_BREAK_SPACE = '\u00A0'
private val SideSize = 32.sp
private val TallSize = 46.sp
private val TallWideSize = 64.sp
private val DayShortSize = 26.sp
private val DayShortLowSize = 20.sp
private val DayLongSize = 34.sp
private val DayCornerSize = 36.sp
private val DigitsLineHeight = 1.em
internal val ClockGlyphSize = 14.dp
private val SegmentOuter = 12.dp
private val SegmentInner = 4.dp
private val SegmentGap = 2.dp
private val SegmentsPad = 6.dp
private val SegmentPad = 10.dp
private val DayBarShortHeight = 20.dp
private val DayBarLowHeight = 10.dp
private val DayShortMinHeight = 70.dp
private val DayShortGap = 6.dp
private val DayShortLowGap = 4.dp
private val DayShortTrim = 2.dp
private val DayLongGap = 4.dp
private val CityGap = 2.dp
private val DayRowMarkGap = 2.dp
private val DayBarRowHeight = 16.dp
internal val RowGap = 8.dp
private val LongRowGap = 12.dp

private fun String.unbreakable() = replace(' ', NO_BREAK_SPACE)

internal class Moment(
    val time: LocalTime,
    val viewerTime: LocalTime,
    val city: String?,
    val gap: String,
    val gapMinutes: Int,
    val sameTime: Boolean,
    val dayName: String,
    val weekday: String,
) {
    val night = isNight(time)
    val text = time.hhmm()
    val hours = text.substringBefore(':')
    val minutes = text.substringAfter(':')
    val weekdays = listOf(weekday, dayName).distinct()
    val title = city ?: if (sameTime) gap else gap.unbreakable()
    val titleWithGap = listOfNotNull(city, gap).joinToString(DOT)
    val details = if (city == null) weekdays else listOf("$gap$DOT$weekday".unbreakable(), "$gap\n$weekday")
    val compactDetails = if (city ==
        null
    ) {
        weekdays
    } else {
        (listOf("$gap$DOT$weekday".unbreakable(), "$gap$DOT$dayName".unbreakable()) + listOfNotNull(dayName.takeIf { sameTime })).distinct()
    }
}

@Composable
private fun moment(now: Instant, utcOffsetS: Int, city: String?): Moment {
    val viewer = LocalZone.current
    val viewerOffsetS = viewer.offsetAt(now).totalSeconds
    val gap = offsetGapMinutes(utcOffsetS, viewerOffsetS)
    val dayName = weekdayText(weekdayAt(now, utcOffsetS))
    return Moment(
        time = clockAt(now, utcOffsetS),
        viewerTime = clockAt(now, viewerOffsetS),
        city = city?.takeIf { it.isNotBlank() },
        gap = if (gap == 0) stringResource(Res.string.clock_gap_none) else stringResource(Res.string.clock_gap_hours, signedHours(gap)),
        gapMinutes = gap,
        sameTime = gap == 0,
        dayName = dayName,
        weekday = when (dayShift(now, utcOffsetS, viewer)) {
            DayShift.SAME -> dayName
            DayShift.AHEAD -> stringResource(Res.string.clock_already, dayName)
            DayShift.BEHIND -> stringResource(Res.string.clock_still, dayName)
        },
    )
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun BoxWithConstraintsScope.ClockTile(view: WidgetView, fill: Color) {
    val elements = (view.state as? WidgetState.Shown)?.elements
    val utcOffsetS = elements?.get(TIME_ZONE_ELEMENT)?.element?.time_zone?.utc_offset_s
    val widget = view.widget
    val moment = utcOffsetS?.let { moment(now(), it, elements[WEATHER_ELEMENT]?.element?.weather?.place) }
    val conditions = remember(moment?.sameTime, moment == null) {
        setOfNotNull(TileCondition.NO_OFFSET.takeIf { moment == null }, TileCondition.SAME_TIME.takeIf { moment?.sameTime == true })
    }
    val layout = remember(widget, conditions) {
        ClockRule.layoutFor(Target(widget.shownForm, null, GridSize(widget.cols, widget.rows), widget.shownShape), conditions)
    }
    val key = listOf(widget, moment?.text, moment?.titleWithGap, moment?.weekday)
    RuleLayout(layout, conditions, key, Modifier.fillMaxSize()) {
        if (moment == null) ClockAtRest(widget) else ClockBody(widget, moment, fill)
    }
}

private val ClockRule = TileRules.first { it.type == WidgetType.CLOCK }

@Composable
private fun BoxWithConstraintsScope.ClockBody(widget: Widget, moment: Moment, fill: Color) {
    val pad = inset()
    val segmentsPad = max(SegmentsPad, pad - SegmentPad)
    val accent = tileColors(if (widget.color == ColorRole.COLOR_PRIMARY) ColorRole.COLOR_TERTIARY else ColorRole.COLOR_PRIMARY)
    val day = DayInk(fill, accent.first, accent.second)
    when (val layout = clockLayout(widget.shownForm, widget.cols, widget.rows)) {
        ClockLayout.STACKED, ClockLayout.ROW, ClockLayout.WIDE -> DigitClock(moment.text, layout, widget.cols == 1, LocalContentColor.current)
        ClockLayout.DAY_ROW_SHORT -> ShortDayClock(
            moment,
            day,
            roomy = maxHeight >= DayShortMinHeight,
            Modifier.padding(
                horizontal = pad,
                vertical =
                pad - DayShortTrim,
            ),
        )
        ClockLayout.DAY_ROW_LONG -> LongDayClock(moment, day, Modifier.padding(horizontal = pad))
        ClockLayout.DAY_CORNER -> CornerDayClock(moment, day, Modifier.padding(pad))
        ClockLayout.SIDE_BY_SIDE -> SideBySideClock(moment, day, Modifier.padding(segmentsPad))
        ClockLayout.TALL -> TallClock(moment, day, widget.cols >= WIDE_TALL_MIN_COLS, Modifier.padding(segmentsPad))
        ClockLayout.FACE_DIAL -> FaceOnlyClock(moment, accent.first)
        ClockLayout.FACE_COLUMN -> SweepClock(moment, fill)
    }
}

@Composable
private fun BoxWithConstraintsScope.ClockAtRest(widget: Widget) {
    val name = widget.label.takeIf { it.isNotEmpty() } ?: stringResource(Res.string.type_clock)
    val inner = Modifier.fillMaxSize().padding(inset())
    when {
        widget.cols == 1 && widget.rows == 1 -> TileFaceDial(null)
        widget.rows == 1 -> Row(inner, Arrangement.spacedBy(RowGap), Alignment.CenterVertically) {
            val dial = Modifier.fillMaxHeight().aspectRatio(1f)
            if (widget.cols > 2) {
                RestName(name, Modifier.weight(1f))
                FaceDial(null, dial)
            } else {
                FaceDial(null, dial)
                RestName(name, Modifier.weight(1f))
            }
        }
        else -> Column(inner, Arrangement.spacedBy(RowGap)) {
            RestName(name, Modifier.fillMaxWidth())
            FaceDial(null, Modifier.fillMaxWidth().weight(1f))
        }
    }
}

@Composable
private fun RestName(name: String, modifier: Modifier) {
    if (shows("label")) RuleText("label", name, modifier, MaterialTheme.typography.titleSmall, muted())
}

@Composable
private fun Digits(id: String, text: String, maxSize: TextUnit, modifier: Modifier = Modifier) =
    RuleText(id, text, modifier, valueStyle().copy(fontSize = maxSize, lineHeight = DigitsLineHeight))

@Composable
private fun Title(id: String, text: String, modifier: Modifier = Modifier, short: String? = null) {
    if (shows(id)) RuleText(id, text, modifier, MaterialTheme.typography.titleSmall, fallbacks = short?.let { mapOf(SlotFallback.SHORT to it) }.orEmpty())
}

@Composable
private fun Quiet(id: String, text: String, modifier: Modifier = Modifier) = RuleText(id, text, modifier, MaterialTheme.typography.labelMedium, muted())

@Composable
private fun Details(moment: Moment, compact: Boolean = false) {
    if (!shows("details")) return
    val forms = if (compact) moment.compactDetails else moment.details
    RuleText(
        "details",
        forms.first(),
        Modifier,
        MaterialTheme.typography.labelMedium,
        muted(),
        fallbacks = if (compact) {
            mapOf(SlotFallback.COMPACT to forms[1.coerceAtMost(forms.lastIndex)], SlotFallback.SHORT to forms.last())
        } else {
            mapOf(SlotFallback.COMPACT to forms.last())
        },
    )
}

@Composable
private fun ShortDayClock(moment: Moment, day: DayInk, roomy: Boolean, modifier: Modifier) {
    Column(modifier.fillMaxSize(), Arrangement.spacedBy(if (roomy) DayShortGap else DayShortLowGap, Alignment.CenterVertically)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(RowGap)) {
            Digits("time", moment.text, if (roomy) DayShortSize else DayShortLowSize, Modifier.weight(1f))
            Quiet(if (moment.sameTime) "weekday" else "gap", if (moment.sameTime) moment.weekday else moment.gap)
        }
        DayBar(moment, day, if (roomy) DayBarShortHeight else DayBarLowHeight, marked = false, glyphs = roomy)
    }
}

@Composable
private fun LongDayClock(moment: Moment, day: DayInk, modifier: Modifier) {
    val titleHeight = measured(moment.titleWithGap, MaterialTheme.typography.titleSmall).height
    val markHeight = measured(moment.text, dayMarkStyle()).height
    Row(modifier.fillMaxSize(), Arrangement.spacedBy(LongRowGap), Alignment.CenterVertically) {
        Digits("time", moment.text, DayLongSize)
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
            val marked = maxHeight >= titleHeight + DayLongGap + DayBarRowHeight + DayRowMarkGap + markHeight
            Column(verticalArrangement = Arrangement.spacedBy(DayLongGap)) {
                Title("city_gap", moment.titleWithGap, short = moment.gap)
                DayBar(moment, day, DayBarRowHeight, marked = marked, markGap = DayRowMarkGap)
            }
        }
    }
}

@Composable
private fun CornerDayClock(moment: Moment, day: DayInk, modifier: Modifier) {
    val markHeight = measured(moment.text, dayMarkStyle()).height
    Column(modifier.fillMaxSize()) {
        Digits("time", moment.text, DayCornerSize, Modifier.weight(1f, fill = false))
        Title("city", moment.title, Modifier.padding(top = CityGap))
        Details(moment, compact = true)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomStart) {
            DayBar(moment, day, DayBarShortHeight, marked = maxHeight >= DayBarShortHeight + DayRowMarkGap + markHeight, markGap = DayRowMarkGap)
        }
    }
}

@Composable
internal fun measured(text: String, style: TextStyle): DpSize {
    val measurer = tileTextMeasurer()
    val density = LocalDensity.current
    return remember(text, style, density) { with(density) { measurer.measure(text, style, maxLines = 1).size.toSize().toDpSize() } }
}

@Composable
private fun Segment(alpha: Float, shape: RoundedCornerShape, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(shape).background(LocalContentColor.current.copy(alpha = alpha)).padding(horizontal = SegmentPad, vertical = SegmentInner),
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

private val ThereTop = RoundedCornerShape(SegmentOuter, SegmentOuter, SegmentInner, SegmentInner)
private val YouBottom = RoundedCornerShape(SegmentInner, SegmentInner, SegmentOuter, SegmentOuter)
private val ThereStart = RoundedCornerShape(SegmentOuter, SegmentInner, SegmentInner, SegmentOuter)
private val YouEnd = RoundedCornerShape(SegmentInner, SegmentOuter, SegmentOuter, SegmentInner)

@Composable
private fun YouTime(moment: Moment) {
    Digits("viewer_time", moment.viewerTime.hhmm(), MaterialTheme.typography.titleLarge.fontSize)
    Quiet("you", stringResource(Res.string.clock_you))
}

@Composable
private fun ColumnScope.ThereBody(moment: Moment, digitsSize: TextUnit, compact: Boolean = false) {
    Title("city", moment.title)
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) { Digits("time", moment.text, digitsSize) }
    Details(moment, compact)
}

@Composable
private fun stackedThereHeight(moment: Moment): Dp {
    val typography = MaterialTheme.typography
    val digits = valueStyle(typography.titleLarge).copy(lineHeight = DigitsLineHeight)
    return listOf(moment.title to typography.titleSmall, moment.text to digits, moment.compactDetails.first() to typography.labelMedium)
        .fold(0.dp) { sum, (text, style) -> sum + measured(text, style.copy(lineHeight = style.fitLineHeight)).height }
}

@Composable
private fun SideBySideClock(moment: Moment, day: DayInk, modifier: Modifier) {
    Column(modifier.fillMaxSize(), Arrangement.spacedBy(SegmentGap)) {
        Row(Modifier.weight(1f), Arrangement.spacedBy(SegmentGap)) {
            Segment(SEGMENT_THERE_ALPHA, ThereStart, Modifier.weight(2f).fillMaxHeight()) {
                BoxWithConstraints {
                    when {
                        maxWidth - SegmentPad * 2 >= SIDE_ROW_MIN_WIDTH.dp -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(SegmentPad),
                        ) {
                            Digits("time", moment.text, SideSize)
                            Column(Modifier.weight(1f)) {
                                Title("city", moment.title)
                                Details(moment)
                            }
                        }
                        maxHeight >= stackedThereHeight(moment) -> Column(Modifier.height(maxHeight)) { ThereBody(moment, SideSize, compact = true) }
                        else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(SegmentPad)) {
                            Digits("time", moment.text, SideSize, Modifier.weight(NARROW_ROW_DIGITS_WEIGHT))
                            Column(Modifier.weight(NARROW_ROW_TEXT_WEIGHT)) {
                                Title("city", moment.title)
                                Details(moment, compact = true)
                            }
                        }
                    }
                }
            }
            Segment(SEGMENT_YOU_ALPHA, YouEnd, Modifier.weight(1f).fillMaxHeight()) { YouTime(moment) }
        }
        Box(Modifier.padding(horizontal = SegmentInner, vertical = SegmentPad)) { DayBar(moment, day) }
    }
}

@Composable
private fun TallClock(moment: Moment, day: DayInk, wide: Boolean, modifier: Modifier) {
    Column(modifier.fillMaxSize(), Arrangement.spacedBy(SegmentGap)) {
        Segment(SEGMENT_THERE_ALPHA, ThereTop, Modifier.weight(1f).fillMaxWidth()) { ThereBody(moment, if (wide) TallWideSize else TallSize) }
        Segment(SEGMENT_YOU_ALPHA, YouBottom, Modifier.fillMaxWidth()) { YouTime(moment) }
        Box(Modifier.padding(horizontal = SegmentInner, vertical = SegmentPad)) { DayBar(moment, day) }
    }
}
