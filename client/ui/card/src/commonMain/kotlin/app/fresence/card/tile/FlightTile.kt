package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import app.fresence.card.resources.Res
import app.fresence.card.resources.flight_arrives
import app.fresence.card.resources.flight_days
import app.fresence.card.resources.flight_departs
import app.fresence.card.resources.flight_departs_in
import app.fresence.card.resources.flight_departs_on
import app.fresence.card.resources.flight_departs_today
import app.fresence.card.resources.flight_departs_tomorrow
import app.fresence.card.resources.flight_departure
import app.fresence.card.resources.flight_eta
import app.fresence.card.resources.flight_in_air
import app.fresence.card.resources.flight_landed
import app.fresence.card.resources.flight_landed_ago
import app.fresence.card.resources.flight_landing
import app.fresence.card.resources.flight_landing_short
import app.fresence.card.resources.flight_lands_in
import app.fresence.card.resources.flight_lands_in_label
import app.fresence.card.resources.flight_lost
import app.fresence.card.resources.flight_lost_ago
import app.fresence.card.resources.flight_scheduled
import app.fresence.card.resources.flight_today
import app.fresence.card.sky.at
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.WidgetView
import app.fresence.protocol.SlotFallback
import app.fresence.protocol.TileCondition
import app.fresence.protocol.TileRules
import app.fresence.protocol.WidgetType
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Symbol
import app.fresence.uikit.now
import app.fresence.uikit.theme.MonoFamily
import app.fresence.uikit.time.DayMark
import app.fresence.uikit.time.agoText
import app.fresence.uikit.time.dayMark
import app.fresence.uikit.time.shortDateText
import app.fresence.uikit.time.shortDurationText
import app.fresence.uikit.time.timeOfDay
import app.fresence.uikit.time.weekdayDateText
import app.fresence.uikit.time.weekdayText
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.atTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import fresence.content.v1.FlightTile as FlightConfig

private val Scheduled = FlightView(FlightPhase.Scheduled, eta = null, lastSeen = null, progress = 0f)

internal fun WidgetView.flightView(liveValues: LiveValues?): FlightView = widget.flight?.ref?.element?.let { liveValues?.flights?.get(it) } ?: Scheduled

fun FlightConfig.isNamed(): Boolean = origin.length > MAX_CODE_LENGTH || destination.length > MAX_CODE_LENGTH

internal fun FlightView.markerAt(): Float = when (phase) {
    FlightPhase.Scheduled -> 0f
    FlightPhase.Landed -> 1f
    FlightPhase.Landing -> progress.coerceIn(MARKER_MIN, LANDING_MARKER_MAX)
    else -> progress.coerceIn(MARKER_MIN, MARKER_MAX)
}

internal val FlightPhase.glyph: String
    get() = when (this) {
        FlightPhase.Scheduled -> "flight_takeoff"
        FlightPhase.Landing -> "flight_land"
        FlightPhase.Landed -> "check"
        else -> "flight"
    }

internal fun FlightView.arrivesAt(now: Instant): Instant? = when (phase) {
    FlightPhase.InAir, FlightPhase.Landing -> eta?.let { (lastSeen ?: now) + it }
    else -> null
}

private data class FlightCopy(val headline: List<String>, val time: List<String>)

private class FlightLook(val flight: FlightView, val fill: Color, val scale: Float) {
    val lost = flight.phase == FlightPhase.LostSignal

    fun sp(reference: Float): TextUnit = (reference * scale).coerceAtLeast(MinFitSize.value).sp

    fun dp(reference: Int, min: Dp): Dp = (reference * scale).dp.coerceAtLeast(min)
}

@Composable
internal fun BoxWithConstraintsScope.FlightTile(view: WidgetView, flight: FlightView, fill: Color) {
    val tile = view.widget.flight ?: return
    val number = tile.flight_number.ifEmpty { tile.callsign }
    val date = tile.date?.let { runCatching { LocalDate(it.year, it.month, it.day) }.getOrNull() }
    val copy = flightCopy(flight, date)
    val conditions = if (tile.isNamed()) setOf(TileCondition.NAMED) else emptySet()
    val layout = remember(view.widget, conditions) { FlightRule.layoutFor(view.widget.ruleTarget(), conditions) }
    val cols = view.widget.cols
    val rows = view.widget.rows
    RuleLayout(layout, conditions, Triple(view.widget, flight, copy), Modifier.fillMaxSize()) {
        val padding = inset()
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val named = TileCondition.NAMED in conditions
            val route = "${tile.origin} → ${tile.destination}"
            when {
                cols >= 4 -> FlightWide(FlightLook(flight, fill, scaleOf(WIDE_WIDTH, WIDE_HEIGHT)), copy, tile, number, route, named)
                rows >= 2 && cols >= 2 -> {
                    FlightSquare(FlightLook(flight, fill, scaleOf(SQUARE_SIDE, SQUARE_SIDE)), copy, tile, number, route, named, date, padding)
                }
                cols >= 2 -> FlightCompact(FlightLook(flight, fill, scaleOf(COMPACT_WIDTH, COMPACT_HEIGHT)), copy, tile, route, named)
                else -> FlightCell(FlightLook(flight, fill, 1f), copy)
            }
        }
    }
}

private val FlightRule = TileRules.first { it.type == WidgetType.FLIGHT }

@Composable
private fun BoxWithConstraintsScope.scaleOf(width: Dp, height: Dp): Float = minOf(maxWidth / width, maxHeight / height).coerceIn(MIN_SCALE, 1f)

@Composable
private fun BoxWithConstraintsScope.FlightWide(look: FlightLook, copy: FlightCopy, tile: FlightConfig, number: String, route: String, named: Boolean) {
    val headline = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium, fontSize = look.sp(HEADLINE_SP))
    val bar = look.dp(WIDE_BAR, MIN_BAR)
    val knob = look.dp(WIDE_KNOB, MIN_KNOB)
    if (named) {
        Column(Modifier.fillMaxSize(), Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Headline(copy.headline, headline, Modifier.weight(1f))
                Sub(copy.time, "time")
            }
            FlightBar(look, bar, knob)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Route(route, MaterialTheme.typography.titleLarge.copy(fontSize = look.sp(ROUTE_WIDE_SP)), 1, Modifier.weight(1f))
                Sub(listOf(number), "number")
            }
        }
    } else {
        val blockWidth = (maxWidth * CODE_BLOCK_SHARE).coerceAtMost(CODE_BLOCK_MAX)
        val size = sharedCodeSize(listOf(tile.origin, tile.destination), blockWidth, look.sp(CODE_WIDE_SP))
        val reserve = number.isNotEmpty() || copy.time.isNotEmpty()
        Row(Modifier.fillMaxSize(), Arrangement.spacedBy(WIDE_GAP), Alignment.CenterVertically) {
            CodeBlock(tile.origin, listOf(number), "origin", "number", size, false, reserve, Modifier.width(blockWidth))
            Column(Modifier.weight(1f), Arrangement.spacedBy(MIDDLE_GAP)) {
                Headline(copy.headline, headline, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                FlightBar(look, bar, knob)
            }
            CodeBlock(tile.destination, copy.time, "destination", "time", size, true, reserve, Modifier.width(blockWidth))
        }
    }
}

@Composable
private fun BoxWithConstraintsScope.FlightSquare(
    look: FlightLook,
    copy: FlightCopy,
    tile: FlightConfig,
    number: String,
    route: String,
    named: Boolean,
    date: LocalDate?,
    padding: Dp,
) {
    val (label, value) = flightStub(look.flight, date)
    val sub = MaterialTheme.typography.labelLarge.copy(fontSize = look.sp(SQUARE_SUB_SP))
    val mono = MonoFamily
    val width = maxWidth
    val numeric = value.any { it.isDigit() }
    val unitFloor = MinFitSize.value / maxOf(LocalDensity.current.fontScale, 1f)
    val hero = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Medium, fontSize = look.sp(if (numeric) HERO_SP else HERO_WORD_SP))
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().weight(1f)) {
            if (named) {
                val routeStyle = MaterialTheme.typography.headlineSmall.copy(fontSize = look.sp(ROUTE_SQUARE_SP), fontWeight = FontWeight.Medium)
                RuleText("route", route, Modifier.fillMaxWidth().weight(1f, fill = false), routeStyle)
            } else {
                val codeSize = sharedCodeSize(listOf(tile.origin, tile.destination), (width - CODE_GAP) / 2, look.sp(CODE_SQUARE_SP))
                Row(Modifier.fillMaxWidth().weight(1f, fill = false), Arrangement.spacedBy(CODE_GAP)) {
                    RuleText("origin", tile.origin, Modifier.weight(1f), CodeStyle.copy(fontSize = codeSize))
                    RuleText("destination", tile.destination, Modifier.weight(1f), CodeStyle.copy(fontSize = codeSize), textAlign = TextAlign.End)
                }
            }
            if (shows("number") || shows("time") && copy.time.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(CODE_GAP)) {
                    if (shows("number")) RuleText("number", number, Modifier.weight(1f), sub, muted()) else Spacer(Modifier.weight(1f))
                    if (shows("time") && copy.time.isNotEmpty()) {
                        val short = mapOf(SlotFallback.SHORT to copy.time.lastOrNull().orEmpty())
                        RuleText("time", copy.time.firstOrNull().orEmpty(), Modifier.weight(1f), sub, muted(), TextAlign.End, short)
                    }
                }
            }
        }
        Perforation(look, padding)
        Column(Modifier.fillMaxWidth().weight(1f), Arrangement.Bottom) {
            if (shows("label")) RuleText("label", label, Modifier.fillMaxWidth(), sub, muted())
            RuleText("hero", value, Modifier.fillMaxWidth().weight(1f, fill = false), hero, decorate = { text, size ->
                buildAnnotatedString {
                    HeroParts.findAll(text).forEach { part ->
                        val digits = part.value.first().isDigit()
                        val span = when {
                            digits -> SpanStyle(fontFamily = mono)
                            numeric -> SpanStyle(fontSize = maxOf(unitFloor, size.value * HERO_UNIT_SHARE).sp)
                            else -> SpanStyle()
                        }
                        withStyle(span) { append(part.value) }
                    }
                }
            })
            Spacer(Modifier.height(look.dp(STUB_GAP, MIN_STUB_GAP)))
            FlightBar(look, look.dp(SQUARE_BAR, MIN_BAR), look.dp(SQUARE_KNOB, MIN_KNOB))
        }
    }
}

@Composable
private fun Perforation(look: FlightLook, padding: Dp) {
    val ink = LocalContentColor.current
    val surface = MaterialTheme.colorScheme.surface
    val height = look.dp(PERFORATION_HEIGHT, MIN_PERFORATION_HEIGHT)
    Canvas(Modifier.fillMaxWidth().height(height).slot("perforation")) {
        val y = size.height / 2
        val edge = padding.toPx()
        val dash = look.dp(PERFORATION_DASH, MIN_PERFORATION_DASH).toPx()
        val stroke = look.dp(PERFORATION_STROKE, MIN_PERFORATION_STROKE).toPx()
        val dashes = PathEffect.dashPathEffect(floatArrayOf(dash, dash))
        drawLine(ink.copy(alpha = PERFORATION_ALPHA), Offset(-edge, y), Offset(size.width + edge, y), stroke, pathEffect = dashes)
        drawCircle(surface, y, Offset(-edge, y))
        drawCircle(surface, y, Offset(size.width + edge, y))
    }
}

@Composable
private fun flightStub(flight: FlightView, date: LocalDate?): Pair<String, String> = when (flight.phase) {
    FlightPhase.Scheduled -> {
        val days = date?.let { now().toLocalDateTime(LocalZone.current).date.daysUntil(it) }
        val label = when {
            days == null -> Res.string.flight_departure
            days > 0 -> Res.string.flight_departs_in
            else -> Res.string.flight_departs
        }
        val value = when {
            days == null -> stringResource(Res.string.flight_scheduled)
            days > 0 -> "$days ${pluralStringResource(Res.plurals.flight_days, days)}"
            days == 0 -> stringResource(Res.string.flight_today)
            else -> stringResource(Res.string.flight_scheduled)
        }
        stringResource(label) to value
    }
    FlightPhase.InAir, FlightPhase.Landing -> {
        stringResource(Res.string.flight_lands_in_label) to (remaining(flight) ?: stringResource(Res.string.flight_in_air))
    }
    FlightPhase.Landed -> stringResource(Res.string.flight_landed) to (flight.lastSeen?.let { agoText(it) } ?: stringResource(Res.string.flight_landed))
    FlightPhase.LostSignal -> stringResource(Res.string.flight_lost) to (flight.lastSeen?.let { agoText(it) } ?: stringResource(Res.string.flight_lost))
    FlightPhase.Hidden -> "" to ""
}

@Composable
private fun FlightCompact(look: FlightLook, copy: FlightCopy, tile: FlightConfig, route: String, named: Boolean) {
    val headline = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium, fontSize = look.sp(HEADLINE_SP))
    Column(Modifier.fillMaxSize(), Arrangement.SpaceBetween) {
        Headline(copy.headline, headline, Modifier.fillMaxWidth())
        FlightBar(look, look.dp(COMPACT_BAR, MIN_BAR), look.dp(COMPACT_KNOB, MIN_KNOB))
        if (named) {
            Route(route, MaterialTheme.typography.titleSmall.copy(fontSize = look.sp(ROUTE_COMPACT_SP)), 2, Modifier.fillMaxWidth())
        } else {
            CodeRow(tile.origin, tile.destination, "", emptyList(), look.sp(CODE_COMPACT_SP))
        }
    }
}

@Composable
private fun FlightCell(look: FlightLook, copy: FlightCopy) {
    Column(Modifier.fillMaxSize()) {
        FlightBar(look, MIN_BAR, MIN_KNOB)
        Spacer(Modifier.weight(1f))
        FitText(copy.headline.takeLast(1), Modifier.slot("headline"), style = valueStyle())
    }
}

@Composable
private fun Headline(texts: List<String>, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = 1, textAlign: TextAlign? = null) =
    FitText(texts, modifier.slot("headline"), style, maxLines = maxLines, textAlign = textAlign)

@Composable
private fun Route(route: String, style: TextStyle, lines: Int, modifier: Modifier = Modifier) =
    FitText(route, modifier.slot("route"), style.copy(fontWeight = FontWeight.Medium), maxLines = lines)

@Composable
private fun Sub(texts: List<String>, slot: String, modifier: Modifier = Modifier, textAlign: TextAlign? = null, size: TextUnit = TextUnit.Unspecified) {
    val style = MaterialTheme.typography.labelLarge.let { if (size.isSpecified) it.copy(fontSize = size) else it }
    if (texts.any { it.isNotEmpty() }) FitText(texts, modifier.slot(slot), style, color = muted(), textAlign = textAlign)
}

@Composable
private fun SubSpace() {
    val style = MaterialTheme.typography.labelLarge
    Text(" ", Modifier.clearAndSetSemantics { }, style = style.copy(lineHeight = style.fitLineHeight))
}

private val CodeStyle: TextStyle
    @Composable get() = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.02.em, lineHeight = 1.1.em)

@Composable
private fun Code(text: String, size: TextUnit, slot: String, modifier: Modifier = Modifier, textAlign: TextAlign? = null) =
    FitText(text, modifier.slot(slot), CodeStyle.copy(fontSize = size), textAlign = textAlign)

@Composable
private fun sharedCodeSize(texts: List<String>, width: Dp, maxSize: TextUnit): TextUnit {
    val measurer = tileTextMeasurer()
    val style = CodeStyle
    val density = LocalDensity.current
    val bounds = Constraints(maxWidth = with(density) { width.roundToPx() }.coerceAtLeast(0))
    val wider = texts.maxBy { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width }
    val fitted = fitFontSize(MinFitSize, maxSize, density.fontScale) { measurer.measure(wider, style.copy(fontSize = it), maxLines = 1, constraints = bounds) }
    return fitted.atLeastFit()
}

@Composable
private fun CodeBlock(
    code: String,
    sub: List<String>,
    codeSlot: String,
    subSlot: String,
    size: TextUnit,
    end: Boolean,
    reserve: Boolean,
    modifier: Modifier = Modifier,
) {
    val align = if (end) TextAlign.End else TextAlign.Start
    Column(modifier) {
        Code(code, size, codeSlot, Modifier.fillMaxWidth(), align)
        if (sub.any { it.isNotEmpty() }) {
            Sub(sub, subSlot, Modifier.fillMaxWidth(), align)
        } else if (reserve) {
            SubSpace()
        }
    }
}

@Composable
private fun CodeRow(origin: String, destination: String, number: String, time: List<String>, maxSize: TextUnit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val size = sharedCodeSize(listOf(origin, destination), (maxWidth - CODE_GAP) / 2, maxSize)
        Column {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(CODE_GAP)) {
                Code(origin, size, "origin", Modifier.weight(1f))
                Code(destination, size, "destination", Modifier.weight(1f), TextAlign.End)
            }
            SubPair(number, time)
        }
    }
}

@Composable
private fun SubPair(number: String, time: List<String>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = tileTextMeasurer()
        val style = MaterialTheme.typography.labelLarge
        val density = LocalDensity.current
        val bounds = Constraints(maxWidth = with(density) { maxWidth.roundToPx() }.coerceAtLeast(0))
        fun sizeWith(form: String?) = fitFontSize(MinFitSize, style.fontSize, density.fontScale) {
            measurer.measure(listOfNotNull(number.ifEmpty { null }, form).joinToString(PAIR_GAP), style.copy(fontSize = it), maxLines = 1, constraints = bounds)
        }
        val form = time.firstOrNull { sizeWith(it).value >= SUB_COMFORT_SP } ?: time.lastOrNull()
        val size = sizeWith(form).atLeastFit()
        val timeWidth = form?.let {
            val shown = measurer.measure(it, style.copy(fontSize = size), maxLines = 1, softWrap = false)
            with(density) { shown.size.width.toDp() } + CODE_GAP
        } ?: 0.dp
        Row(Modifier.fillMaxWidth()) {
            if (number.isEmpty()) Spacer(Modifier.weight(1f)) else Sub(listOf(number), "number", Modifier.weight(1f), size = size)
            Sub(listOfNotNull(form), "time", Modifier.width(timeWidth).padding(start = CODE_GAP), TextAlign.End, size)
        }
    }
}

@Composable
private fun FlightBar(look: FlightLook, thickness: Dp, knob: Dp, modifier: Modifier = Modifier) {
    val on = LocalContentColor.current
    val density = LocalDensity.current
    val marker = look.flight.markerAt()
    BoxWithConstraints(modifier.fillMaxWidth().height(knob).slot("bar")) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val diameter = with(density) { knob.toPx() }
        val stroke = with(density) { thickness.toPx() }
        val x = diameter / 2 + marker * (width - diameter)
        Canvas(Modifier.fillMaxSize()) {
            drawLine(on.copy(alpha = BAR_TRACK_ALPHA), Offset(stroke / 2, height / 2), Offset(width - stroke / 2, height / 2), stroke, StrokeCap.Round)
            if (x > stroke / 2) {
                val filled = on.copy(alpha = if (look.lost) LOST_FILLED_ALPHA else 1f)
                drawLine(filled, Offset(stroke / 2, height / 2), Offset(x, height / 2), stroke, StrokeCap.Round)
            }
        }
        FlightKnob(look, Offset(x, height / 2), knob, on)
    }
}

@Composable
private fun FlightKnob(look: FlightLook, at: Offset, diameter: Dp, on: Color) {
    val px = with(LocalDensity.current) { diameter.toPx() }
    val phase = look.flight.phase
    val body = if (look.lost) look.fill else on
    val ring = if (look.lost) Modifier.background(lerp(look.fill, on, LOST_RING_ALPHA)).padding(RING_WIDTH).background(look.fill, CircleShape) else Modifier
    Box(
        Modifier.offset { IntOffset((at.x - px / 2).roundToInt(), (at.y - px / 2).roundToInt()) }.size(diameter).clip(CircleShape).background(body).then(ring),
        contentAlignment = Alignment.Center,
    ) {
        Symbol(
            phase.glyph,
            Modifier.graphicsLayer { rotationZ = if (phase == FlightPhase.InAir || look.lost) PLANE_TURN else 0f },
            size = diameter * GLYPH_SHARE,
            tint = if (look.lost) on.copy(alpha = LOST_GLYPH_ALPHA) else look.fill,
        )
    }
}

@Composable
private fun flightCopy(flight: FlightView, date: LocalDate?): FlightCopy {
    val headline = when (flight.phase) {
        FlightPhase.Scheduled -> listOf(date?.let { departsText(it) } ?: stringResource(Res.string.flight_scheduled))
        FlightPhase.InAir -> remaining(flight)?.let { listOf(stringResource(Res.string.flight_lands_in, it), stringResource(Res.string.flight_eta, it)) }
            ?: listOf(stringResource(Res.string.flight_in_air))
        FlightPhase.Landing -> listOf(stringResource(Res.string.flight_landing), stringResource(Res.string.flight_landing_short))
        FlightPhase.Landed ->
            listOfNotNull(flight.lastSeen?.let { stringResource(Res.string.flight_landed_ago, agoText(it)) }, stringResource(Res.string.flight_landed))
        FlightPhase.LostSignal ->
            listOfNotNull(flight.lastSeen?.let { stringResource(Res.string.flight_lost_ago, agoText(it)) }, stringResource(Res.string.flight_lost))
        FlightPhase.Hidden -> emptyList()
    }.ifEmpty { listOf("") }
    val zone = LocalZone.current
    val arrival = flight.arrivesAt(now())?.let { timeOfDay(it, zone) }?.let { listOf(stringResource(Res.string.flight_arrives, it), it) }
    val flightDay = date?.takeIf { flight.phase == FlightPhase.Scheduled }?.let { listOf(weekdayDateText(it)) }
    return FlightCopy(headline, arrival ?: flightDay ?: emptyList())
}

@Composable
private fun remaining(flight: FlightView): String? {
    val eta = flight.eta ?: return null
    val left = eta - (flight.lastSeen?.let { now() - it } ?: Duration.ZERO)
    return shortDurationText(roundedEta(left))
}

internal fun roundedEta(left: Duration): Duration {
    val minutes = left.coerceAtLeast(Duration.ZERO).inWholeMinutes.toDouble()
    return ((minutes / ETA_STEP_MIN).roundToInt() * ETA_STEP_MIN).coerceAtLeast(ETA_STEP_MIN).minutes
}

@Composable
private fun departsText(date: LocalDate): String {
    val zone = LocalZone.current
    val now = now()
    return when (now.toLocalDateTime(zone).date.daysUntil(date)) {
        0 -> stringResource(Res.string.flight_departs_today)
        1 -> stringResource(Res.string.flight_departs_tomorrow)
        else -> when (val mark = dayMark(date.atTime(Noon).toInstant(zone), now, zone)) {
            is DayMark.Weekday -> stringResource(Res.string.flight_departs_on, weekdayText(mark.day))
            is DayMark.Date -> stringResource(Res.string.flight_departs_on, shortDateText(mark.date, mark.withYear))
            null -> stringResource(Res.string.flight_departs_today)
        }
    }
}

private val Noon = LocalTime(12, 0)

private const val MAX_CODE_LENGTH = 4
private const val ETA_STEP_MIN = 5
private const val MARKER_MIN = 0.04f
private const val MARKER_MAX = 0.96f
private const val LANDING_MARKER_MAX = 0.9f
private const val MIN_SCALE = 0.4f
private const val BAR_TRACK_ALPHA = 0.22f
private const val LOST_FILLED_ALPHA = 0.75f
private const val LOST_RING_ALPHA = 0.5f
private const val LOST_GLYPH_ALPHA = 0.6f
private const val GLYPH_SHARE = 0.64f
private const val PLANE_TURN = 90f
private const val CODE_BLOCK_SHARE = 0.28f
private const val SUB_COMFORT_SP = 12f
private const val PAIR_GAP = "  "
private const val HEADLINE_SP = 16f
private const val SQUARE_SUB_SP = 14f
private const val HERO_SP = 52f
private const val HERO_WORD_SP = 44f
private const val HERO_UNIT_SHARE = 0.36f
private const val CODE_WIDE_SP = 52f
private const val CODE_SQUARE_SP = 64f
private const val CODE_COMPACT_SP = 26f
private const val ROUTE_WIDE_SP = 22f
private const val ROUTE_SQUARE_SP = 24f
private const val ROUTE_COMPACT_SP = 14f
private const val COMPACT_BAR = 8
private const val COMPACT_KNOB = 28
private const val SQUARE_BAR = 8
private const val SQUARE_KNOB = 28
private const val STUB_GAP = 10
private const val PERFORATION_HEIGHT = 24
private const val PERFORATION_DASH = 6
private const val PERFORATION_STROKE = 2
private const val PERFORATION_ALPHA = 0.4f
private val MIN_STUB_GAP = 4.dp
private val MIN_PERFORATION_HEIGHT = 10.dp
private val MIN_PERFORATION_DASH = 3.dp
private val MIN_PERFORATION_STROKE = 1.dp
private val HeroParts = Regex("[0-9]+|[^0-9]+")
private const val WIDE_BAR = 10
private const val WIDE_KNOB = 32
private val CODE_BLOCK_MAX = 120.dp
private val CODE_GAP = 8.dp
private val WIDE_GAP = 16.dp
private val MIDDLE_GAP = 8.dp
private val RING_WIDTH = 2.dp
private val MIN_BAR = 4.dp
private val MIN_KNOB = 16.dp
private val COMPACT_WIDTH = 300.dp
private val COMPACT_HEIGHT = 128.dp
private val SQUARE_SIDE = 300.dp
private val WIDE_WIDTH = 640.dp
private val WIDE_HEIGHT = 128.dp

private fun TextUnit.atLeastFit(): TextUnit = maxOf(value, MinFitSize.value).sp
