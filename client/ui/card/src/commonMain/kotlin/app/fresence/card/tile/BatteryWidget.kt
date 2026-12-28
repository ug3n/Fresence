package app.fresence.card.tile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.motion.LocalTileValue
import app.fresence.card.motion.ShownTimeEffect
import app.fresence.card.motion.shownColor
import app.fresence.card.motion.shownFloat
import app.fresence.card.sky.at
import app.fresence.model.BatteryRow
import app.fresence.model.WidgetView
import app.fresence.uikit.Symbol
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.shortSpanText
import fresence.content.v1.DeviceKind
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.sin

private val BatteryRowGap = 4.dp
private val ListInset = 8.dp
private val Narrow = 100.dp
private val Tight = 150.dp
private const val GLYPH_GRID = 24f
private val RowIds = listOf("first", "second", "third", "fourth")

@Composable
internal fun BoxWithConstraintsScope.BatteryWidget(view: WidgetView, fill: Color, reserve: Dp = 0.dp) {
    Exchange(view, { it.batteries.size == 1 }, Modifier.fillMaxSize()) { shown ->
        if (shown.batteries.size == 1) {
            SingleTile(shown.batteries.single(), shown.widget.cols > 1, flatInk(), reserve, Modifier.fillMaxSize())
        } else {
            BatteryRows(shown, fill, reserve)
        }
    }
}

@Composable
private fun BoxWithConstraintsScope.BatteryRows(view: WidgetView, fill: Color, reserve: Dp) {
    val rows = view.batteries
    val ink = flatInk()
    val presence = remember { RowPresence() }
    val moves = LocalTileMotion.current
    val shown = presence.merge(rows, moves)
    val size = DpSize(maxWidth, maxHeight)
    var settledSize by remember { mutableStateOf(size) }
    SideEffect { settledSize = size }
    val glides = moves && settledSize == size
    val columns = if (view.widget.cols >= 4) 2 else 1
    val perColumn = (shown.size + columns - 1) / columns
    if (perColumn == 0) return
    val width = ((maxWidth - ListInset * 2 - BatteryRowGap * (columns - 1)) / columns).coerceAtLeast(0.dp)
    val height = ((maxHeight - ListInset * 2 - BatteryRowGap * (perColumn - 1)) / perColumn).coerceIn(0.dp, 54.dp)
    LookaheadScope {
        Row(Modifier.fillMaxSize().padding(ListInset), Arrangement.spacedBy(BatteryRowGap)) {
            shown.withIndex().toList().chunked(perColumn).forEachIndexed { columnIndex, column ->
                Column(Modifier.fillMaxHeight(), Arrangement.spacedBy(BatteryRowGap, Alignment.CenterVertically)) {
                    column.forEach { (index, entry) ->
                        key(entry.id) {
                            val rowReserve = if (columnIndex == columns - 1 && entry === column.first().value) reserve else 0.dp
                            ListRow(entry, rowId(index), width, height, ink, fill, this@LookaheadScope, presence, moves, glides, rowReserve)
                        }
                    }
                }
            }
        }
    }
}

private fun rowId(index: Int) = RowIds.getOrElse(index) { "row$index" }

private class ShownRow(val row: BatteryRow, val alive: Boolean, val state: MutableTransitionState<Boolean>, val order: Int) {
    val id: String get() = row.key
}

private class RowPresence {
    private val states = HashMap<String, MutableTransitionState<Boolean>>()
    private var shown = emptyList<ShownRow>()
    private var first = true
    private var version by mutableIntStateOf(0)

    fun merge(rows: List<BatteryRow>, moves: Boolean): List<ShownRow> {
        check(version >= 0)
        val visibleAtOnce = first || !moves
        var fresh = 0
        val live = rows.map { row ->
            val id = row.key
            val existing = states[id]
            val state = existing ?: MutableTransitionState(visibleAtOnce).also {
                states[id] = it
                it.targetState = true
            }
            ShownRow(row, true, state, if (existing == null) fresh++ else 0)
        }.toMutableList()
        val liveIds = live.mapTo(HashSet()) { it.id }
        shown.forEachIndexed { index, old ->
            if (old.id in liveIds || old.id !in states) return@forEachIndexed
            val before = shown.take(index).lastOrNull { prev -> live.any { it.id == prev.id } }
            val at = before?.let { b -> live.indexOfFirst { it.id == b.id } + 1 } ?: 0
            live.add(at, ShownRow(old.row, false, old.state, 0))
        }
        first = false
        shown = live
        return live
    }

    fun drop(id: String) {
        states.remove(id)
        shown = shown.filter { it.id != id }
        version++
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ListRow(
    entry: ShownRow,
    id: String,
    width: Dp,
    height: Dp,
    ink: FlatInk,
    fill: Color,
    scope: LookaheadScope,
    presence: RowPresence,
    moves: Boolean,
    glides: Boolean,
    reserve: Dp,
) {
    LaunchedEffect(entry.alive) {
        entry.state.targetState = entry.alive
        if (!entry.alive) {
            snapshotFlow { entry.state.isIdle && !entry.state.currentState }.first { it }
            presence.drop(entry.id)
        }
    }
    val gliding = if (glides) Modifier.animateBounds(scope, boundsTransform = { _, _ -> Motion.arrive(Rect.VisibilityThreshold) }) else Modifier
    Box(Modifier.size(width, height).then(gliding)) {
        AnimatedVisibility(
            entry.state,
            enter = if (moves) fadeIn(Motion.tileRowIn(entry.order)) + slideInVertically(Motion.tileRowIn(entry.order)) { it / 4 } else EnterTransition.None,
            exit = if (moves) fadeOut(Motion.tileMorphOut) else ExitTransition.None,
        ) { FilledRow(entry.row, id, width, height, ink, fill, reserve) }
    }
}

@Composable
private fun SingleTile(offered: BatteryRow, wide: Boolean, ink: FlatInk, reserve: Dp, modifier: Modifier = Modifier) {
    val row = heldValue(offered) { it.charge() != null }
    val charge = row.charge()
    Box(modifier.batteryFill(row, charge, ink, vertical = !wide)) {
        if (wide) {
            val rowPadding = Modifier.padding(start = 14.dp, end = 14.dp + reserve)
            Row(Modifier.fillMaxSize().then(rowPadding), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                DeviceGlyph(row, "first", 36.dp, ink.solid)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    BatteryName(row, "first", 12.dp, ink.solid)
                    BatteryValue(charge, "first", 24.dp, ink.solid)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(10.dp), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                DeviceGlyph(row, "first", 30.dp, ink.solid)
                BatteryValue(charge, "first", 20.dp, ink.solid)
            }
        }
    }
}

@Composable
private fun FilledRow(offered: BatteryRow, id: String, width: Dp, height: Dp, ink: FlatInk, fill: Color, reserve: Dp) {
    val row = heldValue(offered) { it.charge() != null }
    val charge = row.charge()
    val narrow = width < Narrow
    val large = LocalDensity.current.fontScale > 1f
    val edge = if (large) 4.dp else 5.dp
    Box(Modifier.size(width, height).clip(RoundedCornerShape(50)).batteryFill(row, charge, ink, rounded = !narrow)) {
        Row(
            Modifier.fillMaxSize().padding(start = if (narrow) edge else 3.dp, end = (if (narrow) edge else 3.dp) + reserve),
            Arrangement.spacedBy(if (narrow) 2.dp else 6.dp),
            Alignment.CenterVertically,
        ) {
            if (narrow) {
                DeviceGlyph(row, id, min((height - 8.dp).coerceAtLeast(0.dp), if (large) 13.dp else 16.dp), ink.solid)
                BatteryValue(charge, id, 13.dp, ink.solid, Modifier.weight(1f), sign = false, minSize = 8.sp, bolt = if (large) 6.dp else 8.dp)
            } else {
                val badge = min((height - 8.dp).coerceAtLeast(0.dp), if (large) 24.dp else 28.dp)
                Box(Modifier.size(badge).clip(CircleShape).background(ink.solid), Alignment.Center) {
                    DeviceGlyph(row, id, badge * 0.72f, fill)
                }
                Row(Modifier.weight(1f).padding(end = 4.dp), Arrangement.spacedBy(if (height >= 40.dp && !large) 6.dp else 4.dp), Alignment.CenterVertically) {
                    BatteryName(row, id, if (height >= 40.dp) 12.dp else 11.dp, ink.solid, Modifier.weight(1f))
                    val valueSize = if (height >= 40.dp) 16.dp else 13.dp
                    BatteryValue(charge, id, valueSize, ink.solid, sign = width >= Tight, bolt = valueSize * if (large) 0.5f else 0.8f)
                }
            }
        }
    }
}

private const val SWEEP_PEAK = 0.2f

@Composable
private fun Modifier.batteryFill(row: BatteryRow, charge: Charge?, ink: FlatInk, vertical: Boolean = false, rounded: Boolean = false): Modifier {
    val level = animatedFill(charge?.fraction ?: 0f)
    val arrived = LocalTileValue.current
    val target = if (charge?.low == true) lerp(ink.light, MaterialTheme.colorScheme.error, 0.45f) else ink.soft
    val color by shownColor(target, Motion.vinylSwap())
    val charging = charge?.charging == true
    val sweep = remember { Animatable(1f) }
    val opened = remember { booleanArrayOf(false) }
    ShownTimeEffect(charging) {
        if (opened[0] && charging) {
            sweep.snapTo(0f)
            sweep.animateTo(1f, Motion.vinylSwap())
        }
        opened[0] = true
    }
    val alpha by shownFloat(if (row.offline) 0.55f else 1f, MaterialTheme.motionScheme.defaultEffectsSpec())
    return then(if (alpha < 1f) Modifier.graphicsLayer { fadeAsOne(alpha) } else Modifier).drawBehind {
        drawRect(ink.light)
        val fraction = (level.value * arrived()).coerceIn(0f, 1f)
        val width = (size.width * fraction).let { if (rounded && fraction > 0f) it.coerceAtLeast(size.height) else it }
        val area = if (vertical) Size(size.width, size.height * fraction) else Size(width, size.height)
        val rtl = layoutDirection == LayoutDirection.Rtl
        val offset = when {
            vertical -> Offset(0f, size.height - area.height)
            rtl -> Offset(size.width - area.width, 0f)
            else -> Offset.Zero
        }
        if (rounded) drawRoundRect(color, offset, area, CornerRadius(size.height / 2)) else drawRect(color, offset, area)
        val s = sweep.value
        if (s < 1f && area.width > 0f && area.height > 0f) {
            val length = if (vertical) area.height else area.width
            val band = length
            val head = (length + band) * s
            val glow = ink.solid.copy(alpha = SWEEP_PEAK * sin(PI.toFloat() * s))
            val clear = glow.copy(alpha = 0f)
            val brush = if (vertical) {
                val to = offset.y + area.height - head
                Brush.verticalGradient(listOf(clear, glow, clear), startY = to, endY = to + band)
            } else {
                val from = offset.x + head - band
                Brush.horizontalGradient(listOf(clear, glow, clear), startX = from, endX = from + band)
            }
            val shape = Path().apply {
                if (rounded) addRoundRect(RoundRect(Rect(offset, area), CornerRadius(size.height / 2))) else addRect(Rect(offset, area))
            }
            clipPath(shape) { drawRect(brush, offset, area) }
        }
    }
}

@Composable
private fun BatteryName(row: BatteryRow, id: String, size: Dp, ink: Color, modifier: Modifier = Modifier) {
    val name = row.device.name?.value?.takeIf { it.isNotBlank() } ?: deviceKindName(row.device.kind)
    val seen = row.lastSeen?.takeIf { row.offline }?.let { at -> shortSpanText(derivedAtMinute(at) { now -> now - at }).replace(" ", "") }
    Exchange(name to seen, { it.first }, modifier) { (shownName, shownSeen) ->
        FitText(
            listOfNotNull(shownName, shownSeen).joinToString(" · "),
            Modifier.slot("${id}_name"),
            style = MaterialTheme.typography.labelLarge,
            color = ink.copy(alpha = 0.85f),
            minSize = 8.sp,
            maxSize = size.value.sp,
        )
    }
}

@Composable
private fun BatteryValue(
    charge: Charge?,
    id: String,
    size: Dp,
    ink: Color,
    modifier: Modifier = Modifier,
    sign: Boolean = true,
    minSize: TextUnit = MinFitSize,
    bolt: Dp = size * 0.8f,
) {
    val text = charge?.let { "${it.percent}${if (sign) "%" else ""}" } ?: "-"
    val target = if (charge?.low == true) MaterialTheme.colorScheme.error else ink
    val color by shownColor(target, Motion.vinylSwap())
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Exchange(charge?.charging == true, { it }) { charging ->
            if (charging) Symbol(BOLT_SYMBOL, Modifier.slot("${id}_bolt"), size = bolt, tint = color)
        }
        FitText(
            text,
            Modifier.weight(1f, fill = false).slot("${id}_value"),
            style = valueStyle(MaterialTheme.typography.titleLarge).copy(fontFeatureSettings = null),
            color = color,
            minSize = minSize,
            maxSize = size.value.sp,
        )
    }
}

@Composable
private fun DeviceGlyph(row: BatteryRow, id: String, size: Dp, tint: Color) {
    val modifier = Modifier.slot("${id}_device")
    val worn = row.accessoryIcon
    if (worn != null) Symbol(worn, modifier, size = size, tint = tint) else DeviceKindGlyph(row.device.kind, modifier, size, tint)
}

@Composable
fun DeviceKindGlyph(kind: DeviceKind, modifier: Modifier = Modifier, size: Dp = 24.dp, tint: Color = LocalContentColor.current) {
    if (kind == DeviceKind.DEVICE_KIND_TABLET) {
        TabletGlyph(size, tint, modifier.semantics { set(TabletOutline, Unit) })
    } else {
        Symbol(kindIcon(kind), modifier, size = size, tint = tint)
    }
}

val TabletOutline = SemanticsPropertyKey<Unit>("TabletOutline")

@Composable
private fun TabletGlyph(size: Dp, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val unit = this.size.width / GLYPH_GRID
        drawRoundRect(tint, Offset(3f * unit, 5f * unit), Size(18f * unit, 14f * unit), CornerRadius(2f * unit), style = Stroke(1.9f * unit))
        drawCircle(tint, 1.1f * unit, Offset(17.6f * unit, 12f * unit))
    }
}
