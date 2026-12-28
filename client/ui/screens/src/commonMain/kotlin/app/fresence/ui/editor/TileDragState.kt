package app.fresence.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.fitsIn
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import fresence.content.v1.Widget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val STRETCH_THRESHOLD_PX = 0.5f

internal sealed interface Drag {
    data object Move : Drag

    data class Resize(val edge: TileEdge) : Drag
}

internal class Restored(val widgets: List<Widget>, val edge: TileEdge, val indices: Set<Int>)

@Stable
internal class TileDragState(
    val id: String,
    private val kind: GridKind,
    private val scope: CoroutineScope,
    private val widgetsNow: () -> List<Widget>,
    private val stepPxNow: () -> Float,
    private val hapticsNow: () -> Haptics,
    owned: () -> Drag?,
) {
    val drag: Drag? by derivedStateOf(owned)
    val resizedEdge: TileEdge? get() = (drag as? Drag.Resize)?.edge
    private var shifted by mutableStateOf(Offset.Zero)
    private var aimed by mutableStateOf<Place?>(null)
    var offset: Offset
        get() = shifted
        private set(value) {
            shifted = value
            aimed = current.getOrNull(index)?.let { targetPlace(it.gridPlace, value, stepPx) }
        }
    val moveTarget: Place? get() = aimed.takeIf { drag == Drag.Move }
    private var fingerOffset by mutableStateOf(Offset.Zero)
    private var pushedTo: Int? = null
    var strain by mutableFloatStateOf(0f)
        private set
    val release = Settle(Offset.Zero, scope, Motion.panel(Offset.VisibilityThreshold))
    val lift = Settle(0f, scope, Motion.panel(Motion.RestFraction))
    private val stretch = TileEdge.entries.associateWith { Settle(0f, scope, Motion.panel(STRETCH_THRESHOLD_PX)) }
    var strainedBy by mutableStateOf(Offset.Zero)
        private set
    val settling get() = release.running
    var returned by mutableStateOf<Restored?>(null)
    val refusal = Animatable(0f)
    private var refusedEdge by mutableStateOf<TileEdge?>(null)
    private var refusedAtLimit = false

    private val current get() = widgetsNow()
    private val index get() = current.indexOfFirst { it.id == id }
    private val stepPx get() = stepPxNow()
    private val haptics get() = hapticsNow()

    fun topLeft(place: Place) = Offset(place.col * stepPx, place.row * stepPx)

    fun startMove() = start()

    private fun start() {
        release.stop()
        lift.settle(if (drag == Drag.Move) 1f else 0f)
        offset = Offset.Zero
        fingerOffset = Offset.Zero
        haptics.play(Haptic.TILE_LIFTED)
    }

    fun end() {
        lift.settle(0f)
        offset = Offset.Zero
    }

    fun moveBy(amount: Offset, onStretch: (List<Widget>?) -> Unit) {
        val from = current[index].gridPlace
        val before = targetPlace(from, offset, stepPx)
        fingerOffset += amount
        offset = fingerOffset.keptInGrid(from, kind, stepPx)
        val after = targetPlace(from, offset, stepPx)
        if (after != before) {
            haptics.play(if (current.moveOrSwap(index, after.col, after.row, kind) != null) Haptic.CELL_FREE else Haptic.CELL_TAKEN)
        }
        onStretch(swapPreview(current, index, after, kind) ?: current)
    }

    fun stretchOf(edge: TileEdge): Float = stretch.getValue(edge).value

    fun edgeShift(edge: TileEdge): Offset {
        val left = stretchOf(TileEdge.LEFT)
        val top = stretchOf(TileEdge.TOP)
        val right = stretchOf(TileEdge.RIGHT)
        val bottom = stretchOf(TileEdge.BOTTOM)
        return when (edge) {
            TileEdge.LEFT -> Offset(-left, (bottom - top) / 2)
            TileEdge.RIGHT -> Offset(right, (bottom - top) / 2)
            TileEdge.TOP -> Offset((right - left) / 2, -top)
            TileEdge.BOTTOM -> Offset((right - left) / 2, bottom)
        }
    }

    fun cornerShift() = Offset(stretchOf(TileEdge.RIGHT), -stretchOf(TileEdge.TOP))

    fun startStretch(edge: TileEdge) {
        val own = stretch.getValue(edge)
        own.stop()
        val carried = edge.onAxis(own.value * edge.outward)
        start()
        fingerOffset = carried
        offset = carried.keptOnAxis(edge, current[index].gridPlace, kind, stepPx)
    }

    fun stretchBy(edge: TileEdge, amount: Offset, onPushing: (Pushing?) -> Unit): List<Widget> {
        fingerOffset += amount
        val from = current[index].gridPlace
        offset = fingerOffset.keptOnAxis(edge, from, kind, stepPx)
        val reached = current.stretchedEdge(index, edge, edge.lineAfter(from, offset, stepPx), kind)
        val result = pressedOut(edge, reached, onPushing) ?: reached
        followFinger(edge, result[index].gridPlace)
        return result
    }

    private fun followFinger(edge: TileEdge, shown: Place) {
        val from = current[index].gridPlace
        val line = edge.cell(shown)
        val beyond = (edge.along(offset) - (line - edge.cell(from)) * stepPx) * edge.outward
        val grows = pushedTo == null && line + edge.outward in edge.cellRange(from, kind) &&
            edge.cell(current.stretchedEdge(index, edge, line + edge.outward, kind)[index].gridPlace) == line + edge.outward
        val shrinks = edge.span(shown) > 1
        val drawn = beyond.coerceIn(if (shrinks) -stepPx / 2 else 0f, if (grows) stepPx / 2 else 0f)
        stretch.getValue(edge).follow(drawn)
        strainedBy = edge.onAxis((beyond - drawn) * edge.outward)
        refuseGrowth(edge, beyond, refused = !grows && pushedTo == null && strain == 0f)
    }

    private fun refuseGrowth(edge: TileEdge, beyond: Float, refused: Boolean) {
        if (beyond < stepPx / 4) refusedAtLimit = false
        if (!refused || refusedAtLimit || beyond <= stepPx / 2) return
        refusedAtLimit = true
        refusedEdge = edge
        haptics.play(Haptic.DROP_REFUSED)
        scope.launch {
            refusal.snapTo(0f)
            refusal.animateTo(0f, Motion.refuseShake)
        }
    }

    fun refusalShift(amplitudePx: Float): Offset = refusedEdge?.let { it.onAxis(refusal.value * it.outward * amplitudePx) } ?: Offset.Zero

    fun releaseStretch(edge: TileEdge) {
        strainedBy = Offset.Zero
        stretch.getValue(edge).settle(0f, 0f)
    }

    fun cancelStretch(edge: TileEdge, stretched: List<Widget>, onStretch: (List<Widget>?) -> Unit, onPushing: (Pushing?) -> Unit) {
        stopPushing(onStretch, onPushing)
        strainedBy = Offset.Zero
        val previewed = stretched.first { it.id == id }.gridPlace
        val apart = (edge.cell(previewed) - edge.cell(current[index].gridPlace)) * stepPx * edge.outward
        stretch.getValue(edge).run {
            follow(value + apart)
            settle(0f, 0f)
        }
        end()
    }

    private fun pressedOut(edge: TileEdge, reached: List<Widget>, onPushing: (Pushing?) -> Unit): List<Widget>? {
        val from = current[index].gridPlace
        val outward = edge.outward
        val reachedCell = edge.cell(reached[index].gridPlace)
        val cells = edge.cellRange(from, kind)
        fun past(cell: Int) = (edge.along(offset) - (cell - edge.cell(from)) * stepPx) * outward
        fun pushed(cell: Int) = if (cell == reachedCell) reached else reached.pushedOut(index, edge, cell, kind)
        fun outside(cell: Int) = pushed(cell)?.count { !it.gridPlace.fitsIn(kind) }
        var at = pushedTo?.takeIf { (it - reachedCell) * outward > 0 } ?: reachedCell
        while (at != reachedCell && past(at) < -stepPx / 2) at -= outward
        while (at != reachedCell && at + outward in cells && past(at) >= stepPx / 2 && outside(at + outward) == outside(at)) at += outward
        val next = at + outward
        val blocked = at != reachedCell || current.stretchedEdge(index, edge, next, kind)[index].gridPlace == reached[index].gridPlace
        val wall = if (blocked && next in cells) pushed(next)?.takeIf { outside(next) != outside(at) } else null
        val pressure = if (wall == null) 0f else pushPressure(past(at), stepPx)
        if (pressure >= 1f) {
            at = next
            haptics.play(Haptic.PUSHED_OUT)
        }
        strain = if (at == next) 0f else pressure
        pushedTo = at.takeIf { it != reachedCell }
        val threatened = wall?.indices?.filter { !wall[it].gridPlace.fitsIn(kind) }?.toSet().orEmpty()
        onPushing(if (strain > 0f || pushedTo != null) Pushing(edge, strain, threatened) else null)
        return pushedTo?.let(::pushed)
    }

    fun stopPushing(onStretch: (List<Widget>?) -> Unit, onPushing: (Pushing?) -> Unit) {
        onStretch(null)
        onPushing(null)
        strain = 0f
        pushedTo = null
    }

    fun glide(landing: Place, velocity: Offset = Offset.Zero) {
        release.settle(topLeft(landing), velocity)
    }

    fun settle(landing: Place, velocity: Offset = Offset.Zero) {
        release.follow(topLeft(current[index].gridPlace) + offset)
        end()
        glide(landing, velocity)
    }

    fun drop(result: List<Widget>?, landing: Place? = null, velocity: Offset = Offset.Zero, onChange: (List<Widget>) -> Unit) {
        if (landing != null) settle(landing, velocity) else end()
        if (result == null) {
            haptics.play(Haptic.DROP_REFUSED)
            return
        }
        haptics.play(Haptic.DROPPED)
        onChange(result)
    }
}

@Suppress("ktlint:standard:max-line-length")
private fun Offset.keptInGrid(place: Place, kind: GridKind, step: Float): Offset = Offset(
    x.coerceIn(-place.col * step, (GRID_COLUMNS - place.cols - place.col) * step),
    y.coerceIn(
        -place.row * step,
        (kind.rows - place.rows - place.row) * step,
    ),
)

private fun Offset.keptOnAxis(edge: TileEdge, place: Place, kind: GridKind, step: Float): Offset {
    val range = edge.cellRange(place, kind)
    val at = edge.cell(place)
    val along = (if (edge.vertical) x else y).coerceIn((range.first - at) * step, (range.last - at) * step)
    return if (edge.vertical) Offset(along, 0f) else Offset(0f, along)
}

private fun TileEdge.lineAfter(place: Place, offset: Offset, step: Float): Int = cell(place) + (along(offset) / step).roundToInt()

private fun TileEdge.along(offset: Offset): Float = if (vertical) offset.x else offset.y

private fun TileEdge.onAxis(along: Float): Offset = if (vertical) Offset(along, 0f) else Offset(0f, along)

private fun TileEdge.span(place: Place): Int = if (vertical) place.cols else place.rows
