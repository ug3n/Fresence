package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.fresence.card.media.aspect
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_bytes
import app.fresence.card.resources.tile_bytes_of
import app.fresence.card.resources.tile_cores
import app.fresence.card.resources.tile_free
import app.fresence.card.resources.tile_free_amount
import app.fresence.card.resources.tile_gigabytes
import app.fresence.card.resources.tile_missing
import app.fresence.card.resources.tile_of
import app.fresence.card.resources.tile_terabytes
import app.fresence.protocol.SlotFallback
import app.fresence.uikit.Symbol
import app.fresence.uikit.time.decimalSeparator
import app.fresence.uikit.time.tenthsText
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

enum class Figure(val aspect: Float) { CHIP(1f), STICK(2.6f), DRIVE(1.3f) }

private val BuiltinFigures = mapOf("cpu" to Figure.CHIP, "memory" to Figure.STICK, "disk" to Figure.DRIVE)

fun figureOf(source: String?): Figure? = BuiltinFigures[source]

private val FigureGap = 12.dp
private const val GIB = 1L shl 30
private const val TIB = 1L shl 40
private const val WHOLE_FROM = 100
private val GaugeTextMaxSize = 22.sp

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")
fun BoxWithConstraintsScope.FigureForm(widget: Widget, figure: Figure, text: String, value: MeasureReading?, charge: Charge?) {
    val fill = animatedFill(value?.fill ?: 0f)
    val ink = if (charge?.low == true) flatInk(charge.levelColor()) else flatInk()
    val atRest = value == null && figure == Figure.STICK
    val short = widget.source?.let { sourceName(it) }
    val name = widget.label.takeIf { it.isNotEmpty() } ?: short.orEmpty()
    val compact = compactBytesText(value)
    val nameFallback = short?.let { mapOf(SlotFallback.SHORT to it) }.orEmpty()
    val fallbacks = listOfNotNull(
        compact?.let { SlotFallback.COMPACT to it },
        value?.let(::percentOf)?.let { SlotFallback.PERCENT to it },
    ).toMap()
    val restStyle = MaterialTheme.typography.titleSmall
    val label = MaterialTheme.typography.labelMedium.copy(fontSize = LabelMaxSize)
    TileInner(padding = PaddingValues(inset())) {
        ValueRuleLayout(Form.FORM_FIGURE, widget, value, Modifier) {
            if (maxWidth > maxHeight * WIDE_RING_RATIO) {
                val side = maxHeight * 0.8f
                val figureWidth = min(side * figure.aspect, maxWidth / 2)
                Row(Modifier.fillMaxSize(), Arrangement.spacedBy(FigureGap), Alignment.CenterVertically) {
                    Canvas(Modifier.size(figureWidth, side)) { drawFigure(figure, fill.value, ink) }
                    if (atRest) {
                        if (shows("value")) {
                            RuleText("value", name, Modifier.weight(1f), style = restStyle, color = muted(), fallbacks = nameFallback, shrinkFirst = true)
                        }
                        return@Row
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (widget.label.isNotEmpty() && shows("label")) {
                            val tint = muted()
                            val icon: (@Composable () -> Unit)? = widget.ownIcon?.let { { Symbol(it, size = LabelIconSize, tint = tint) } }
                            RuleText("label", widget.label, style = label, color = tint, icon = icon)
                        }
                        if (shows("value")) {
                            RuleText("value", text, style = valueStyle().copy(fontSize = GaugeTextMaxSize), fallbacks = fallbacks, shrinkFirst = true)
                        }
                        val subtext = value?.subtext?.takeIf { it.isNotEmpty() && charge == null && shows("subtext") }
                        if (subtext != null) RuleText("subtext", subtext, style = label, color = muted())
                    }
                }
                return@ValueRuleLayout
            }
            FigureStack(figure, { fill.value }, ink, atRest, name, nameFallback, compact ?: text, fallbacks)
        }
    }
}

@Composable
private fun FigureStack(
    figure: Figure,
    fill: () -> Float,
    ink: FlatInk,
    atRest: Boolean,
    name: String,
    nameFallback: Map<SlotFallback, String>,
    text: String,
    fallbacks: Map<SlotFallback, String>,
) {
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        Canvas(Modifier.weight(1f).fillMaxWidth()) { drawFigure(figure, fill(), ink) }
        if (atRest) {
            if (shows("name")) {
                RuleText(
                    "name",
                    name,
                    style = MaterialTheme.typography.titleSmall,
                    color = muted(),
                    textAlign = TextAlign.Center,
                    fallbacks = nameFallback,
                    shrinkFirst = true,
                )
            }
            return@Column
        }
        if (shows("value")) {
            RuleText(
                "value",
                text,
                style = valueStyle(MaterialTheme.typography.titleSmall),
                textAlign = TextAlign.Center,
                fallbacks = fallbacks,
                shrinkFirst = true,
            )
        }
    }
}

fun DrawScope.drawFigure(figure: Figure, fraction: Float, ink: FlatInk) {
    val w = minOf(size.width, size.height * figure.aspect)
    val box = Size(w, w / figure.aspect)
    val origin = Offset((size.width - box.width) / 2, (size.height - box.height) / 2)
    when (figure) {
        Figure.CHIP -> chip(origin, box.width, fraction, ink)
        Figure.STICK -> stick(origin, box, fraction, ink)
        Figure.DRIVE -> drive(origin, box, fraction, ink)
    }
}

private fun DrawScope.body(topLeft: Offset, size: Size, radius: Float, fraction: Float, ink: FlatInk, upward: Boolean) {
    val corner = CornerRadius(radius)
    drawRoundRect(ink.light, topLeft, size, corner)
    val right = if (upward) topLeft.x + size.width else topLeft.x + size.width * fraction
    val top = if (upward) topLeft.y + size.height * (1 - fraction) else topLeft.y
    clipRect(topLeft.x, top, right, topLeft.y + size.height) { drawRoundRect(ink.soft, topLeft, size, corner) }
}

private fun DrawScope.framed(rect: Rect, radius: Float, rim: Float, fraction: Float, ink: FlatInk, upward: Boolean) {
    drawRoundRect(ink.solid, rect.topLeft, rect.size, CornerRadius(radius))
    val inner = rect.deflate(rim)
    body(inner.topLeft, inner.size, (radius - rim).coerceAtLeast(rim / 2), fraction, ink, upward)
}

private fun DrawScope.chip(origin: Offset, side: Float, fraction: Float, ink: FlatInk) {
    val pin = side * 0.1f
    val core = side - pin * 2.4f
    val corner = Offset(origin.x + pin * 1.2f, origin.y + pin * 1.2f)
    for (i in 1..3) {
        val along = core * (0.1f + i * 0.2f)
        listOf(origin.x + pin * 0.5f, origin.x + side - pin * 0.5f).forEach { drawCircle(ink.solid, pin / 2, Offset(it, corner.y + along)) }
        listOf(origin.y + pin * 0.5f, origin.y + side - pin * 0.5f).forEach { drawCircle(ink.solid, pin / 2, Offset(corner.x + along, it)) }
    }
    framed(Rect(corner, Size(core, core)), core * 0.22f, core * 0.14f, fraction, ink, upward = true)
}

private fun DrawScope.stick(origin: Offset, box: Size, fraction: Float, ink: FlatInk) {
    val boardHeight = box.height * 0.74f
    framed(Rect(origin, Size(box.width, boardHeight)), boardHeight * 0.24f, boardHeight * 0.16f, fraction, ink, upward = false)
    val pins = 8
    val pitch = box.width / pins
    for (i in 0 until pins) {
        drawCircle(ink.solid, minOf(pitch * 0.3f, box.height * 0.1f), Offset(origin.x + pitch * (i + 0.5f), origin.y + box.height * 0.88f))
    }
}

private fun DrawScope.drive(origin: Offset, box: Size, fraction: Float, ink: FlatInk) {
    val h = box.height
    val radius = h * 0.16f
    val rim = h * 0.11f
    framed(Rect(origin, box), radius, rim, fraction.coerceIn(0f, 1f), ink, upward = true)
    drawLine(ink.solid, Offset(origin.x + rim, origin.y + h * 0.64f), Offset(origin.x + box.width - rim, origin.y + h * 0.64f), h * 0.08f)
    drawCircle(ink.solid, h * 0.075f, Offset(origin.x + box.width * 0.8f, origin.y + h * 0.82f))
}

@Composable
fun bytesText(value: MeasureReading): String? {
    val used = value.usedBytes ?: return null
    val total = value.totalBytes ?: return null
    val scale = scaleOf(total)
    return stringResource(Res.string.tile_bytes_of, amount(used, scale), amount(total, scale), stringResource(unitOf(scale)))
}

@Composable
fun compactBytesText(value: MeasureReading?): String? = value?.usedBytes?.let { byteSize(it) }

@Composable
fun byteSize(bytes: Long): String {
    val scale = scaleOf(bytes)
    return stringResource(Res.string.tile_bytes, amount(bytes, scale), stringResource(unitOf(scale)))
}

@Composable
private fun byteSizeNextTo(bytes: Long, shownWithUnit: Long): String =
    if (scaleOf(bytes) == scaleOf(shownWithUnit)) amount(bytes, scaleOf(bytes)) else byteSize(bytes)

private fun scaleOf(bytes: Long): Long = if (bytes >= TIB) TIB else GIB

private fun unitOf(scale: Long) = if (scale == TIB) Res.string.tile_terabytes else Res.string.tile_gigabytes

enum class StorageLayout { CELL, SQUARE, WIDE }

fun storageLayout(cols: Int, rows: Int): StorageLayout = when {
    cols >= STORAGE_WIDE_MIN_COLS && rows == 1 -> StorageLayout.WIDE
    cols >= STORAGE_SQUARE_MIN_SIDE && rows >= STORAGE_SQUARE_MIN_SIDE -> StorageLayout.SQUARE
    else -> StorageLayout.CELL
}

internal val StorageFigures = setOf(Figure.STICK, Figure.DRIVE)

private const val STORAGE_WIDE_MIN_COLS = 4
private const val STORAGE_SQUARE_MIN_SIDE = 2
private val StorageValueMaxSize = 30.sp
private val StorageWideValueMaxSize = 22.sp
private val StorageRingValueMaxSize = 20.sp
private val StorageBarStroke = 14.dp
private val StorageWideGap = 14.dp

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
fun BoxWithConstraintsScope.StorageForm(
    widget: Widget,
    figure: Figure,
    layout: StorageLayout,
    reading: MeasureReading?,
    used: Long,
    total: Long,
    modifier: Modifier,
) {
    val fraction = (used.toFloat() / total).coerceIn(0f, 1f)
    val free = (total - used).coerceAtLeast(0)
    if (layout == StorageLayout.SQUARE && figure == Figure.DRIVE) return StorageRing(widget, reading, fraction, free, total)
    val note = MaterialTheme.typography.labelMedium.copy(fontSize = LabelMaxSize)
    val tint = muted()
    val short = widget.source?.let { sourceName(it) }?.let { mapOf(SlotFallback.SHORT to it) }.orEmpty()
    ValueRuleLayout(Form.FORM_FIGURE, widget, reading, modifier) {
        @Composable
        fun Label() {
            if (widget.label.isNotEmpty() && shows("label")) RuleText("label", widget.label, style = note, color = tint, fallbacks = short, shrinkFirst = true)
        }
        if (layout == StorageLayout.SQUARE) {
            Column(Modifier.fillMaxSize()) {
                Label()
                RuleText("value", byteSize(used), style = valueStyle().copy(fontSize = StorageValueMaxSize))
                RuleText("total", stringResource(Res.string.tile_of, byteSize(total)), style = note, color = tint)
                Spacer(Modifier.weight(1f))
                LinearMeter({ fraction }, wavy = false, Modifier.fillMaxWidth(), StorageBarStroke)
                Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(8.dp)) {
                    if (shows("percent")) RuleText("percent", percentText(fraction), style = note, color = tint)
                    val shape = widget.shownShape
                    if (shows("free") && shape.polygon == null && shape != TileShape.TILE_SHAPE_CIRCLE) {
                        Box(Modifier.weight(1f), Alignment.CenterEnd) {
                            RuleText("free", stringResource(Res.string.tile_free_amount, byteSize(free)), style = note, color = tint)
                        }
                    }
                }
            }
            return@ValueRuleLayout
        }
        Row(Modifier.fillMaxSize(), Arrangement.spacedBy(StorageWideGap), Alignment.CenterVertically) {
            Column(Modifier.weight(0.4f)) {
                Label()
                RuleText("value", byteSize(used), style = valueStyle().copy(fontSize = StorageWideValueMaxSize))
            }
            Column(Modifier.weight(0.6f)) {
                LinearMeter({ fraction }, wavy = false, Modifier.fillMaxWidth(), StorageBarStroke)
                Row(Modifier.padding(top = 6.dp)) {
                    Box(Modifier.weight(1f)) {
                        if (shows("total")) RuleText("total", stringResource(Res.string.tile_of, byteSize(total)), style = note, color = tint)
                    }
                    RuleText("free", stringResource(Res.string.tile_free_amount, byteSize(free)), style = note, color = tint)
                }
            }
        }
    }
}

@Composable
private fun BoxWithConstraintsScope.StorageRing(widget: Widget, reading: MeasureReading?, fraction: Float, free: Long, total: Long) {
    val note = MaterialTheme.typography.labelMedium.copy(fontSize = LabelMaxSize)
    val tint = muted()
    TileInner(padding = PaddingValues(inset()), contentAlignment = Alignment.Center) {
        ValueRuleLayout(Form.FORM_FIGURE, widget, reading, Modifier) {
            val diameter = min(maxWidth, maxHeight)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Ring(fraction, wavy = false, diameter, icon = null) {
                    RuleText("value", byteSize(free), style = valueStyle().copy(fontSize = StorageRingValueMaxSize), textAlign = TextAlign.Center)
                    if (shows("unit")) RuleText("unit", stringResource(Res.string.tile_free), style = note, color = tint, textAlign = TextAlign.Center)
                    val of = stringResource(Res.string.tile_of, byteSizeNextTo(total, free))
                    if (shows("total")) RuleText("total", of, style = note, color = tint, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
fun amount(bytes: Long, scale: Long): String = amount(bytes, scale, decimalSeparator())

internal fun amount(bytes: Long, scale: Long, separator: String): String {
    val x = bytes.toDouble() / scale
    if (x >= WHOLE_FROM) return x.roundToInt().toString()
    val tenths = (x * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}" else tenthsText(tenths, separator)
}

private const val CHIP_PIN = 0.11f
private const val CHIP_OUTLINE = 0.045f
private const val CHIP_CORNER = 0.09f
private const val CHIP_SHORT_PIN = 0.05f
private const val DIE_MARGIN = 2.5f
private const val COMPACT_DIE_MARGIN = 0.8f
private const val CHIP_PINS = 4
private const val CORE_GAP = 0.05f
private const val CORE_CORNER = 0.2f
private const val PIN_WIDTH = 0.9f
private const val WIDEST_SHORT_PERCENT = "99%"
private val ChipValueMaxSize = 48.sp
private val ChipGap = 12.dp
private val ChipRowGap = 8.dp
private val ChipNoteGap = 6.dp
private val ChipValueInset = 4.dp
private const val MAX_CORE_CELLS = 16
private const val MAX_WIDE_CORE_COLUMNS = 8
private const val WIDE_CHIP_ASPECT = 1.45f

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
fun ChipTile(widget: Widget, value: MeasureReading?, modifier: Modifier) = ValueRuleLayout(Form.FORM_CHIP, widget, value, modifier) { ChipForm(widget, value) }

@Composable
private fun ChipForm(widget: Widget, value: MeasureReading?) {
    val fill = animatedFill(value?.fill ?: 0f)
    val percent = value?.let(::percentOf) ?: stringResource(Res.string.tile_missing)
    val cores = value?.parts.orEmpty()
    when {
        widget.cols == 1 -> ChipGlyph({ fill.value }, emptyList(), Modifier.fillMaxSize(), compact = true) {
            ChipValue(percent, Modifier.padding(horizontal = ChipValueInset), TextAlign.Center)
        }
        widget.rows == 1 -> Row(Modifier.fillMaxSize(), Arrangement.spacedBy(ChipGap), Alignment.CenterVertically) {
            ChipGlyph({ fill.value }, cores, Modifier.fillMaxHeight(), aspect = WIDE_CHIP_ASPECT)
            Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Center) {
                ChipValue(percent, Modifier.weight(1f, fill = false))
                ChipNote(widget, cores)
            }
        }
        else -> Column(Modifier.fillMaxSize(), Arrangement.spacedBy(ChipRowGap), Alignment.CenterHorizontally) {
            ChipGlyph({ fill.value }, cores, Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(ChipNoteGap)) {
                ChipValue(percent, Modifier.weight(1f, fill = false).alignByBaseline(), TextAlign.Center)
                ChipNote(widget, cores, Modifier.alignByBaseline())
            }
        }
    }
}

@Composable
private fun ChipValue(percent: String, modifier: Modifier = Modifier, textAlign: TextAlign = TextAlign.Start) = RuleText(
    "value",
    percent,
    modifier,
    style = valueStyle().copy(fontSize = ChipValueMaxSize),
    textAlign = textAlign,
    fallbacks = bareNumberFallback(percent, percent.length > WIDEST_SHORT_PERCENT.length),
    shrinkFirst = true,
)

internal fun bareNumberFallback(percent: String, wanted: Boolean): Map<SlotFallback, String> =
    if (wanted) mapOf(SlotFallback.NUMBER to percent.removeSuffix(PERCENT_SIGN)) else emptyMap()

@Composable
private fun ChipNote(widget: Widget, cores: List<Float>, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.labelMedium
    if (cores.isNotEmpty()) {
        if (shows("count")) RuleText("count", pluralStringResource(Res.plurals.tile_cores, cores.size, cores.size), modifier, style = style, color = muted())
        return
    }
    val label = widget.label.takeIf { it.isNotEmpty() } ?: widget.source?.let { sourceName(it) } ?: return
    if (shows("label")) RuleText("label", label, modifier, style = style, color = muted())
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun ChipGlyph(
    fill: () -> Float,
    cores: List<Float>,
    modifier: Modifier,
    compact: Boolean = false,
    aspect: Float = 1f,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val ink = flatInk()
    BoxWithConstraints(modifier.aspectRatio(aspect).slot("chip"), contentAlignment = Alignment.Center) {
        val side = min(maxWidth, maxHeight)
        val pin = if (compact) CHIP_SHORT_PIN else CHIP_PIN
        Canvas(Modifier.fillMaxSize()) { drawChipFrame(ink.solid, pin) }
        val dieInset = side * (pin + CHIP_OUTLINE * if (compact) COMPACT_DIE_MARGIN else DIE_MARGIN) * 2
        val die = Modifier.size(maxWidth - dieInset, maxHeight - dieInset)
        val dieShape = RoundedCornerShape(side * CHIP_CORNER / 2)
        if (cores.isNotEmpty()) {
            Canvas(die.clip(dieShape).background(ink.light).slot("cores")) { drawCores(cores, ink, wide = aspect > 1f) }
            return@BoxWithConstraints
        }
        Box(
            die.clip(dieShape).drawBehind { drawChipFill(ink, fill()) },
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

internal fun DrawScope.drawChipFill(ink: FlatInk, level: Float) {
    val top = size.height * (1 - level.coerceIn(0f, 1f))
    clipRect(bottom = top) { drawRect(ink.light) }
    clipRect(top = top) { drawRect(ink.soft) }
}

@Suppress("ktlint:standard:max-line-length")
private fun DrawScope.drawChipFrame(ink: Color, pinFraction: Float) {
    if (size.minDimension <= 0f) return
    val side = size.minDimension
    val pin = side * pinFraction
    val outline = side * CHIP_OUTLINE
    val bodyWidth = size.width - pin * 2
    val bodyHeight = size.height - pin * 2
    val pitch = bodyHeight / (CHIP_PINS * 2 + 1)
    val pinsAcross = ((bodyWidth / pitch - 1) / 2).roundToInt()
    val pitchAcross = bodyWidth / (pinsAcross * 2 + 1)
    val width = minOf(pitch, pitchAcross) * PIN_WIDTH
    repeat(pinsAcross) { i ->
        val x = pin + pitchAcross * (i * 2 + 1.5f)
        drawLine(ink, Offset(x, pin), Offset(x, width / 2), width, StrokeCap.Round)
        drawLine(ink, Offset(x, size.height - pin), Offset(x, size.height - width / 2), width, StrokeCap.Round)
    }
    repeat(CHIP_PINS) { i ->
        val y = pin + pitch * (i * 2 + 1.5f)
        drawLine(ink, Offset(pin, y), Offset(width / 2, y), width, StrokeCap.Round)
        drawLine(ink, Offset(size.width - pin, y), Offset(size.width - width / 2, y), width, StrokeCap.Round)
    }
    drawRoundRect(ink, Offset(pin, pin), Size(bodyWidth, bodyHeight), CornerRadius(side * CHIP_CORNER * 1.6f))
}

private fun coreColumns(count: Int, wide: Boolean): Int = when {
    wide -> minOf(count, MAX_WIDE_CORE_COLUMNS)
    count <= 1 -> 1
    count <= 4 -> 2
    else -> 4
}

private fun coreCells(cores: List<Float>): List<Float> {
    if (cores.size <= MAX_CORE_CELLS) return cores
    val group = (cores.size + MAX_CORE_CELLS - 1) / MAX_CORE_CELLS
    return cores.chunked(group) { it.average().toFloat() }
}

private fun DrawScope.drawCores(all: List<Float>, ink: FlatInk, wide: Boolean) {
    val cores = coreCells(all)
    val cols = coreColumns(cores.size, wide)
    val rows = (cores.size + cols - 1) / cols
    val gap = size.minDimension * CORE_GAP
    val cell = Size((size.width - gap * (cols - 1)) / cols, (size.height - gap * (rows - 1)) / rows)
    cores.forEachIndexed { i, level ->
        val topLeft = Offset((i % cols) * (cell.width + gap), (i / cols) * (cell.height + gap))
        body(topLeft, cell, minOf(cell.width, cell.height) * CORE_CORNER, level.coerceIn(0f, 1f), ink, upward = true)
    }
}
