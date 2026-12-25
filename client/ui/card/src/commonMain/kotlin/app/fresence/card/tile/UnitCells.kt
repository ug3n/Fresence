package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_missing
import app.fresence.card.resources.unit_days
import app.fresence.card.resources.unit_days_short
import app.fresence.card.resources.unit_hours
import app.fresence.card.resources.unit_hours_short
import app.fresence.card.resources.unit_minutes
import app.fresence.card.resources.unit_minutes_short
import app.fresence.card.resources.unit_seconds
import app.fresence.card.resources.unit_seconds_short
import app.fresence.card.resources.unit_years
import app.fresence.card.resources.unit_years_short
import app.fresence.media.LocalMediaHost
import app.fresence.protocol.SlotFallback
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Symbol
import app.fresence.uikit.now
import app.fresence.uikit.time.agoText
import app.fresence.uikit.time.allUnitValues
import app.fresence.uikit.time.clockText
import app.fresence.uikit.time.dayText
import app.fresence.uikit.time.inText
import app.fresence.uikit.time.localTimeText
import app.fresence.uikit.time.unitValues
import app.fresence.uikit.time.yearsAndDays
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Instant
import fresence.content.v1.Color as ColorRole

internal enum class UnitName(val full: PluralStringResource, val short: StringResource) {
    YEARS(Res.plurals.unit_years, Res.string.unit_years_short),
    DAYS(Res.plurals.unit_days, Res.string.unit_days_short),
    HOURS(Res.plurals.unit_hours, Res.string.unit_hours_short),
    MINUTES(Res.plurals.unit_minutes, Res.string.unit_minutes_short),
    SECONDS(Res.plurals.unit_seconds, Res.string.unit_seconds_short),
}

internal data class UnitCell(val value: Long, val name: UnitName)

@Composable
internal fun UnitCell.fullName(): String = pluralStringResource(name.full, value.toInt())

private val UnitNames = UnitName.entries - UnitName.YEARS

@Composable
internal fun showsSeconds(): Boolean = LocalMediaHost.current?.still == null

@Composable
private fun rememberUnitCells(time: Instant, capacity: Int): State<List<UnitCell>> {
    val ticker = LocalNow.current
    val seconds = showsSeconds()
    return remember(time, ticker, capacity, seconds) { derivedStateOf { unitCells((time - ticker.value).absoluteValue, seconds).take(capacity) } }
}

internal fun unitCells(span: Duration, seconds: Boolean): List<UnitCell> {
    val values = unitValues(span)
    val cells = values.zip(UnitNames.takeLast(values.size), ::UnitCell)
    if (seconds) return cells
    return cells.filter { it.name != UnitName.SECONDS }.ifEmpty { listOf(UnitCell(0, UnitName.MINUTES)) }
}

private fun cellCapacity(cols: Int, rows: Int, single: Boolean): Int = when {
    single -> 1
    cols == 2 && rows == 1 -> 2
    else -> UNIT_CELLS
}

private const val UNIT_CELLS = 4
private const val SINGLE_LABEL_LINES_PER_ROW = 2
private const val NUMBER_LINE_EM = 1.2f
private const val SINGLE_VALUE_WEIGHT = 2f
private const val CELL_ALPHA = 0.08f
private val UnitCellGap = 6.dp
private val UnitCellRadius = 10.dp
private val CellNumberSize = 24.sp
private val SingleCellNumberSize = 28.sp
private val TallCellNumberSize = 40.sp

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
fun BoxWithConstraintsScope.UnitCellsForm(widget: Widget, time: Instant, modifier: Modifier) {
    val cols = widget.cols
    val rows = widget.rows
    val ticker = LocalNow.current
    if (LocalTileShape.current == TileShape.TILE_SHAPE_HEART) return HeartCount(widget, time)
    if (LocalTileShape.current == TileShape.TILE_SHAPE_ROUNDED && !(cols == 1 && rows > 1)) return TimerSheet(widget, time)
    if (showsSeconds() && cols == rows && cols > 1 && time <= ticker.value) return QuarterCells(widget, time)
    if (cols == 1 && rows == 1) return SingleUnitCell(widget, time, modifier, SingleCellNumberSize)
    if (cols == 2 && rows == 2) return SingleUnitCell(widget, time, modifier, TallCellNumberSize)
    val single = cols == 1 || LocalTileShape.current != TileShape.TILE_SHAPE_ROUNDED && cols < WIDE_COLS
    val capacity = cellCapacity(cols, rows, single)
    val cells by rememberUnitCells(time, capacity)
    val label = widget.label.takeIf { it.isNotEmpty() }
    val numberSize = when {
        rows > 1 && (single || cols >= WIDE_COLS) -> TallCellNumberSize
        single -> SingleCellNumberSize
        else -> CellNumberSize
    }
    val lines = if (cols == 2 && rows > 1) cells.chunked(2) else listOf(cells)
    var shortNames by remember(cols, rows) { mutableStateOf(false) }
    val grid: @Composable (Modifier) -> Unit = { gridModifier ->
        Column(gridModifier, Arrangement.spacedBy(UnitCellGap)) {
            lines.forEach { line ->
                Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(UnitCellGap)) {
                    line.forEach { UnitCellBox(it, numberSize, shortNames, { shortNames = true }, Modifier.weight(1f).fillMaxHeight()) }
                }
            }
        }
    }
    when {
        single -> Column(modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            val labelLines = if (rows > 1) rows * SINGLE_LABEL_LINES_PER_ROW else 1
            TileLabel(null, label, Modifier.fillMaxWidth().slot("label"), center = true, iconWhenCut = widget.ownIcon, maxLines = labelLines)
            cells.firstOrNull()?.let {
                Row(Modifier.weight(1f, fill = false), Arrangement.spacedBy(3.dp), Alignment.Bottom) {
                    FitText(it.value.toString(), Modifier.weight(SINGLE_VALUE_WEIGHT, fill = false).slot("value"), style = valueStyle(), maxSize = numberSize)
                    FitText(
                        listOf(it.fullName(), stringResource(it.name.short)),
                        Modifier.weight(1f, fill = false).padding(bottom = 4.dp).slot("unit"),
                        style = MaterialTheme.typography.labelSmall,
                        color = muted(),
                    )
                }
            }
        }
        cols >= WIDE_COLS && rows == 1 -> Row(modifier.fillMaxSize(), Arrangement.spacedBy(UnitCellGap), Alignment.CenterVertically) {
            Column(Modifier.width(WideCaptionWidth), Arrangement.spacedBy(2.dp)) {
                label?.let { FitText(it, Modifier.slot("label"), style = MaterialTheme.typography.labelLarge, color = muted(), maxLines = 2) }
                FitText(dayText(time) ?: localTimeText(time), Modifier.slot("start"), style = MaterialTheme.typography.labelMedium, color = muted())
            }
            grid(Modifier.weight(1f).fillMaxHeight())
        }
        cols >= WIDE_COLS -> Column(modifier.fillMaxSize(), Arrangement.spacedBy(UnitCellGap)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.spacedBy(UnitCellGap)) {
                label?.let { FitText(it, Modifier.weight(1f).slot("label"), style = MaterialTheme.typography.labelLarge, color = muted()) }
                FitText(clockText(time), Modifier.slot("start"), style = MaterialTheme.typography.labelLarge, color = muted(), textAlign = TextAlign.End)
            }
            grid(Modifier.weight(1f).fillMaxWidth())
        }
        cols == 2 && rows > 1 -> Column(modifier.fillMaxSize(), Arrangement.spacedBy(UnitCellGap)) {
            label?.let { FitText(it, Modifier.padding(horizontal = 4.dp).slot("label"), style = MaterialTheme.typography.labelLarge, color = muted()) }
            grid(Modifier.weight(1f).fillMaxWidth())
        }
        else -> grid(modifier.fillMaxSize())
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
private fun SingleUnitCell(widget: Widget, time: Instant, modifier: Modifier, numberSize: TextUnit) {
    val cells by rememberUnitCells(time, capacity = 1)
    val cell = cells.firstOrNull()
    ValueRuleLayout(Form.FORM_CLOCK, widget, MeasureReading(time = time), modifier) {
        val unitWidth = maxWidth / (SINGLE_VALUE_WEIGHT + 1)
        Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            if (widget.label.isNotEmpty()) CenteredLabel(widget)
            cell?.let {
                Row(Modifier.weight(1f, fill = false), Arrangement.spacedBy(3.dp), Alignment.Bottom) {
                    RuleText("value", it.value.toString(), Modifier.weight(1f, fill = false), style = valueStyle().copy(fontSize = numberSize))
                    RuleText(
                        "unit",
                        it.fullName(),
                        Modifier.widthIn(max = unitWidth).padding(bottom = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = muted(),
                        fallbacks = mapOf(SlotFallback.SHORT to stringResource(it.name.short)),
                    )
                }
            }
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun BoxWithConstraintsScope.QuarterCells(widget: Widget, time: Instant) {
    val ticker = LocalNow.current
    val values by remember(time, ticker) { derivedStateOf { allUnitValues((time - ticker.value).absoluteValue) } }
    val tint = LocalContentColor.current.copy(alpha = CELL_ALPHA)
    val shape = LocalTileShape.current.outline()
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val rim = rimOf(shape)
            val gap = QuarterGap.toPx()
            val hole = QuarterHole.toPx()
            val pieces = QuarterTurns.indices.map { quarter(rim, it, gap, hole) }
            onDrawBehind { pieces.forEach { drawPath(it, tint) } }
        },
    )
    TileInner {
        ValueRuleLayout(Form.FORM_CLOCK, widget, MeasureReading(time = time), Modifier) {
            val shift = maxWidth * QUARTER_SHIFT
            val cell = maxWidth * QUARTER_CELL
            val longest = values.maxOf { it.toString().length }
            val numberSize = with(LocalDensity.current) { (cell / (longest * DIGIT_EM)).toSp().let { if (it < CellNumberSize) it else CellNumberSize } }
            values.zip(UnitNames, ::UnitCell).forEachIndexed { index, unit ->
                val (dx, dy) = QuarterCorners[index]
                Column(Modifier.align(Alignment.Center).offset(shift * dx, shift * dy).size(cell), Arrangement.Center, Alignment.CenterHorizontally) {
                    RuleText(
                        "value",
                        unit.value.toString(),
                        Modifier.weight(1f, fill = false),
                        style = valueStyle().copy(fontSize = numberSize),
                        textAlign = TextAlign.Center,
                    )
                    RuleText(
                        "unit",
                        unit.fullName(),
                        style = MaterialTheme.typography.labelSmall,
                        color = muted(),
                        textAlign = TextAlign.Center,
                        fallbacks = mapOf(SlotFallback.SHORT to stringResource(unit.name.short)),
                    )
                }
            }
            widget.ownIcon?.let { Symbol(it, Modifier.align(Alignment.Center), size = QuarterIconSize, tint = muted()) }
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun BoxWithConstraintsScope.HeartCount(widget: Widget, time: Instant?) {
    val ticker = LocalNow.current
    val zone = LocalZone.current
    val seconds = showsSeconds()
    val halves by remember(time, ticker, zone) { derivedStateOf { time?.let { heartHalves(it, ticker.value, zone, seconds) } ?: EmptyHalves } }
    val (partnerFill, partnerContent) = tileColors(widget.color.partner())
    val span = time?.let { if (it > now()) inText(it) else agoText(it) }
    val description = listOfNotNull(widget.label.takeIf { it.isNotEmpty() }, span).joinToString(", ")
    TileInner(
        Modifier.semantics(mergeDescendants = true) {
            contentDescription = description
        }.drawBehind { drawRect(partnerFill, topLeft = Offset(size.width / 2, 0f)) },
    ) {
        val numberSize = with(LocalDensity.current) { (maxWidth * HEART_NUMBER_EM).toSp() }
        Row(
            Modifier.fillMaxSize().padding(
                top = maxWidth * HEART_TOP_PAD,
                bottom = maxWidth * HEART_BOTTOM_PAD,
            ).padding(horizontal = maxWidth * HEART_SIDE_PAD),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            halves.forEachIndexed { index, cell ->
                CompositionLocalProvider(LocalContentColor provides if (index == 0) LocalContentColor.current else partnerContent) {
                    val seam = if (index == 0) Modifier.padding(end = HeartSeamPad) else Modifier.padding(start = HeartSeamPad)
                    val number = if (time == null) stringResource(Res.string.tile_missing) else cell.value.toString()
                    val unit = cell.fullName()
                    Column(Modifier.weight(1f).then(seam), horizontalAlignment = Alignment.CenterHorizontally) {
                        FitText(number, Modifier.slot("value"), style = valueStyle(), maxSize = numberSize, textAlign = TextAlign.Center)
                        FitText(
                            listOf(unit, stringResource(cell.name.short)),
                            Modifier.slot("unit"),
                            style = MaterialTheme.typography.labelSmall,
                            color = muted(),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

private val EmptyHalves = UnitNames.take(2).map { UnitCell(0, it) }

private fun heartHalves(time: Instant, now: Instant, zone: TimeZone, seconds: Boolean): List<UnitCell> {
    val span = yearsAndDays(time, now, zone)
    if (span.years > 0) return listOf(UnitCell(span.years.toLong(), UnitName.YEARS), UnitCell(span.days, UnitNames.first()))
    val values = allUnitValues((time - now).absoluteValue)
    val lead = values.indexOfFirst { it > 0 }.coerceIn(0, values.lastIndex - if (seconds) 1 else 2)
    return (lead..lead + 1).map { UnitCell(values[it], UnitNames[it]) }
}

private fun ColorRole?.partner(): ColorRole = when (this) {
    ColorRole.COLOR_PRIMARY, ColorRole.COLOR_SECONDARY, ColorRole.COLOR_ERROR -> ColorRole.COLOR_TERTIARY
    ColorRole.COLOR_TERTIARY -> ColorRole.COLOR_PRIMARY
    ColorRole.COLOR_TERTIARY_CONTAINER -> ColorRole.COLOR_PRIMARY_CONTAINER
    else -> ColorRole.COLOR_TERTIARY_CONTAINER
}

private fun quarter(rim: Rim, index: Int, gap: Float, hole: Float): Path {
    val from = QuarterTurns[index]
    val outer = rim.arc(from, QUARTER, rim.side * QUARTER_INSET)
    val inner = handTip(from + QUARTER, hole)
    return outer.apply {
        lineTo(rim.center.x + inner.x, rim.center.y + inner.y)
        arcTo(Rect(rim.center, hole), (from + QUARTER) * TURN_DEGREES - TOP_DEGREES, -QUARTER * TURN_DEGREES, false)
        close()
        translate(handTip(from + QUARTER / 2, gap / 2 * SQRT_2))
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun UnitCellBox(cell: UnitCell, numberSize: TextUnit, shortName: Boolean, onNameCut: () -> Unit, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(UnitCellRadius)).background(LocalContentColor.current.copy(alpha = CELL_ALPHA)).padding(horizontal = 4.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        val numberLine = with(LocalDensity.current) { (numberSize * NUMBER_LINE_EM).toDp() }
        Box(Modifier.weight(1f, fill = false).heightIn(min = numberLine), Alignment.Center) {
            FitText(cell.value.toString(), Modifier.slot("value"), style = valueStyle(), maxSize = numberSize, textAlign = TextAlign.Center)
        }
        val name = if (shortName) stringResource(cell.name.short) else cell.fullName()
        FitText(
            name,
            Modifier.slot("unit"),
            style = MaterialTheme.typography.labelSmall,
            color = muted(),
            textAlign = TextAlign.Center,
            onFit = { if (!it) onNameCut() },
        )
    }
}

private const val WIDE_COLS = 4
private const val HEART_TOP_PAD = 0.15f
private const val HEART_BOTTOM_PAD = 0.42f
private const val HEART_SIDE_PAD = 0.12f
private const val HEART_NUMBER_EM = 0.21f
private val HeartSeamPad = 8.dp
private const val QUARTER = 0.25f
private const val QUARTER_SHIFT = 0.2f
private const val QUARTER_CELL = 0.36f
private const val QUARTER_INSET = 0.02f
private const val DIGIT_EM = 0.7f
private const val TURN_DEGREES = 360f
private const val TOP_DEGREES = 90f
private const val SQRT_2 = 1.4142135f
private val QuarterGap = 4.dp
private val QuarterHole = 14.dp
private val QuarterIconSize = 14.dp
private val QuarterTurns = listOf(0.75f, 0f, 0.5f, 0.25f)
private val QuarterCorners = listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1)
private val WideCaptionWidth = 88.dp
