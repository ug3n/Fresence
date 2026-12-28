@file:Suppress("ktlint:compose:lambda-param-in-effect", "ktlint:compose:multiple-emitters-check")

package app.fresence.ui.editor

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.span
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.outline
import app.fresence.card.tile.shownShape
import app.fresence.card.tile.withGridPlace
import app.fresence.ui.factory.CornerButton
import app.fresence.ui.factory.HandleOverhang
import app.fresence.ui.factory.HandleSize
import app.fresence.ui.input.excludeSystemGestures
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_remove
import app.fresence.uikit.GestureEffect
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.GestureTouch
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.gestureOwner
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Widget
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import kotlin.math.floor
import kotlin.math.roundToInt

private val SelectedBorder = 2.dp
private val EdgeHandleLength = 26.dp
private val EdgeHandleThickness = 10.dp
internal val EdgeTargetAcross = 56.dp
internal val EdgeTargetAlong = 72.dp
private const val HANDLE_LEAN = 0.3f
private val RefuseShake = 9.dp
private const val STRAIN_SLOWEST_MS = 150f
private const val STRAIN_FASTEST_MS = 40f

@Stable
internal data class TileSlot(val widgets: List<Widget>, val id: String, val shown: Place, val kind: GridKind, val step: Dp, val cell: Dp)

@Stable
internal data class TileMarks(
    val selected: Boolean,
    val outlined: Boolean,
    val isError: Boolean,
    val movable: Boolean,
    val hovered: Boolean,
    val dimmed: Boolean,
)

@Stable
internal data class TileFlow(
    val push: TilePush?,
    val sliding: Boolean,
    val returning: Restored?,
    val held: Boolean,
    val hidden: Boolean,
    val contentScroll: () -> Int,
)

@Stable
internal data class TileEvents(
    val onSelect: () -> Unit,
    val onTapBeside: (col: Int, row: Int) -> Unit,
    val onChange: (List<Widget>) -> Unit,
    val onStretch: (List<Widget>?) -> Unit,
    val onPushing: (Pushing?) -> Unit,
    val onPushedOut: (TileEdge, List<Widget>) -> Unit,
    val onMoving: (by: PointerId?) -> Boolean,
    val onResizing: (TileEdge?, by: PointerId?) -> Boolean,
    val onRemove: () -> Unit,
    val releasedOverSheet: () -> Boolean = { false },
)

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun EditableTile(slot: TileSlot, marks: TileMarks, flow: TileFlow, events: TileEvents, content: @Composable (Place) -> Unit) {
    val (widgets, id, shown, kind, step, cell) = slot
    val index = widgets.indexOfFirst { it.id == id }
    val (selected, outlined, isError, movable, hovered, dimmed) = marks
    val (push, sliding, returning, held, hidden, contentScroll) = flow
    val (onSelect, onTapBeside, onChange, onStretch, onPushing, onPushedOut, onMoving, onResizing, onRemove) = events
    val density = LocalDensity.current
    val stepPx = with(density) { step.toPx() }
    val slop = LocalViewConfiguration.current.touchSlop
    val follow = remember { MoveFollow() }
    val leanReachPx = with(density) { (TileGap / 2).toPx() }
    val refuseShakePx = with(density) { RefuseShake.toPx() }
    val current by rememberUpdatedState(widgets)
    val change by rememberUpdatedState(onChange)
    val isSelected by rememberUpdatedState(selected)
    val isMovable by rememberUpdatedState(movable)
    val moving by rememberUpdatedState(onMoving)
    val resizing by rememberUpdatedState(onResizing)
    val haptics by rememberUpdatedState(rememberHaptics())
    val removePushed by rememberUpdatedState(onPushedOut)
    val latestStepPx by rememberUpdatedState(stepPx)
    val scope = rememberCoroutineScope()
    val tile = remember { TileDragState(id, kind, scope, { current }, { latestStepPx }, { haptics }) }
    val shaking = tile.strain > 0f
    LaunchedEffect(shaking) {
        while (shaking) {
            haptics.play(Haptic.PUSH_STRAIN)
            delay(lerp(STRAIN_SLOWEST_MS, STRAIN_FASTEST_MS, tile.strain).toLong())
        }
    }
    val scrolled by rememberUpdatedState(contentScroll)
    LaunchedEffect(tile.drag) {
        if (tile.drag != Drag.Move) return@LaunchedEffect
        var last = scrolled()
        snapshotFlow { scrolled() }.collect {
            tile.moveBy(Offset(0f, (it - last).toFloat()), onStretch)
            last = it
        }
    }
    LaunchedEffect(held) {
        if (held || tile.drag != Drag.Move) return@LaunchedEffect
        onStretch(null)
        tile.drop(null, landing = current[index].gridPlace, onChange = change)
        moving(null)
    }
    val returnFrom = returning?.let { tile.topLeft(widgets[index].gridPlace.atWall(it.edge, kind)) }
    val starting = returning != null && tile.returned !== returning
    LaunchedEffect(returning) {
        tile.release.follow(returnFrom ?: return@LaunchedEffect)
        tile.glide(current[index].gridPlace)
        tile.returned = returning
    }
    val place = widgets[index].gridPlace
    val gridPosition by rememberUpdatedState(IntOffset((stepPx * shown.col).roundToInt(), (stepPx * shown.row).roundToInt()))
    val isSliding by rememberUpdatedState(sliding)
    val slidingPosition by animateIntOffsetAsState(gridPosition, Motion.panel())
    val colors = MaterialTheme.colorScheme
    val outline = widgets[index].withGridPlace(shown).shownShape.outline()
    val look = rememberPushLook(push, returning, returning?.edge)
    val latestLook by rememberUpdatedState(look)
    val peeking by remember { derivedStateOf { latestLook.peek > 0f } }

    Box(
        Modifier
            .zIndex(
                when {
                    tile.drag != null -> 1f
                    push?.out == true -> -1f - push.depth
                    peeking -> -0.5f
                    tile.settling || starting -> 1f
                    else -> 0f
                },
            )
            .offset {
                when {
                    tile.drag == Drag.Move -> gridPosition + tile.offset.round()
                    tile.settling -> tile.release.value.round()
                    starting -> returnFrom!!.round()
                    isSliding && tile.drag !is Drag.Resize -> slidingPosition
                    else -> gridPosition
                }
            }
            .pushMotion(look, colors.surface)
            .graphicsLayer {
                stretchTo(tile, lift = lerp(1f, LIFT_SCALE, tile.lift.value))
                alpha = if (dimmed && tile.drag == null) 0.6f else 1f
            }
            .clip(outline)
            .clickable(onClick = onSelect)
            .testTag(GRID_TILE_TAG)
            .semantics { this[RememberedTileId] = tile.id }
            .edged(if (isError) colors.error else colors.primary.takeIf { selected || outlined }, outline, hidden)
            .gestureOwner(
                key = id,
                requireUnconsumed = false,
                enabled = { isMovable },
                liftOnHold = { !(isSelected || it == PointerType.Mouse) },
                handlers = GestureHandlers(
                    onDragStart = { touch ->
                        if (moving(touch.pointer)) {
                            tile.startMove()
                            tile.moveBy(touch.pastSlop(slop), onStretch)
                            follow.begin(touch, tile.offset)
                        }
                    },
                    onDrag = { touch ->
                        if (tile.drag == Drag.Move) {
                            tile.moveBy(touch.step, onStretch)
                            follow.track(touch, tile.offset)
                        }
                    },
                    onEnd = { effect, touch ->
                        if (touch.dragging && tile.drag == Drag.Move) {
                            if (effect == GestureEffect.Released) {
                                val from = current[index].gridPlace
                                val t = targetPlace(from, tile.offset, stepPx)
                                val result = if (events.releasedOverSheet()) null else current.moveOrSwap(index, t.col, t.row, kind)
                                onStretch(null)
                                tile.drop(result, landing = if (result == null) from else t, velocity = follow.velocity(), onChange = change)
                            } else {
                                onStretch(null)
                                tile.settle(landing = current[index].gridPlace)
                            }
                            moving(null)
                        }
                    },
                ),
            ),
    ) { content(shown) }
    tile.moveTarget?.let { target -> DropOutline(widgets[index], target, current.moveOrSwap(index, target.col, target.row, kind) != null, step, cell) }
    if (hidden || tile.drag == Drag.Move || !selected && !(movable && hovered) && tile.drag == null) return
    val riding = { if (tile.settling) tile.release.value.round() - gridPosition else IntOffset.Zero }
    if (tile.drag == null) {
        CornerButton(
            "close",
            colors.error,
            colors.onError,
            stringResource(Res.string.action_remove),
            Modifier.offset { riding() + tile.cornerShift().round() }.offset(
                step * (shown.col + shown.cols) - TileGap - HandleSize * 0.75f,
                step * place.row - HandleOverhang,
            ).clip(CircleShape).clickable(onClick = onRemove),
        )
    }
    val edges = TileEdge.entries.filter { widgets.canStretch(index, it, kind) && (tile.drag !is Drag.Resize || it == tile.resizedEdge) }
    for (edge in edges) {
        key(edge) {
            val origin = edge.handleOrigin(shown, step, cell)
            val originPx = with(density) { Offset(origin.x.toPx(), origin.y.toPx()) }
            val tapHandle by rememberUpdatedState { at: DpOffset ->
                val tapped = origin + at
                if (shown.holdsWithGap(tapped, step, cell)) {
                    if (!selected) onSelect()
                } else {
                    onTapBeside(floor(tapped.x / step).toInt(), floor(tapped.y / step).toInt())
                }
            }
            val stretching = remember { Stretching(current) }
            val finish = {
                tile.stopPushing(onStretch, onPushing)
                val stretched = stretching.widgets
                val pushedOut = stretched.any { !it.gridPlace.fitsIn(kind) }
                tile.releaseStretch(edge)
                if (pushedOut) {
                    tile.end()
                    haptics.play(Haptic.DROPPED)
                    removePushed(edge, stretched)
                } else {
                    tile.drop(stretched, onChange = change)
                }
                resizing(null, null)
            }
            val abandon = {
                tile.stopPushing(onStretch, onPushing)
                tile.cancelStretch(edge, stretching.widgets[index].gridPlace)
                tile.end()
                resizing(null, null)
            }
            EdgeHandle(
                edge,
                Modifier
                    .offset(origin.x, origin.y)
                    .excludeSystemGestures(margin = HandleSize)
                    .then(
                        if (tile.settling) {
                            Modifier
                        } else {
                            Modifier.pointerInput(id, edge) {
                                detectTapGestures { at -> tapHandle(DpOffset(at.x.toDp(), at.y.toDp())) }
                            }
                        },
                    )
                    .gestureOwner(
                        key = id to edge,
                        requireUnconsumed = false,
                        handlers = GestureHandlers(
                            onDragStart = { touch ->
                                if (resizing(edge, touch.pointer)) {
                                    stretching.widgets = current
                                    stretching.finger = originPx + touch.down + touch.travel * (slop / touch.travel.getDistance())
                                    tile.startStretch(edge)
                                }
                            },
                            onDrag = { touch ->
                                if (tile.resizedEdge == edge) {
                                    val finger = originPx + touch.position
                                    val next = tile.stretchBy(edge, finger - stretching.finger, onPushing)
                                    stretching.finger = finger
                                    stretching.show(next, index, haptics, onStretch)
                                }
                            },
                            onEnd = { effect, touch ->
                                if (touch.dragging && tile.resizedEdge == edge) if (effect == GestureEffect.Released) finish() else abandon()
                            },
                        ),
                    ),
                shift = {
                    riding() +
                        (
                            tile.edgeShift(edge) + tile.refusalShift(refuseShakePx) +
                                if (edge == tile.resizedEdge) tile.strainedBy.leaned(leanReachPx) else Offset.Zero
                            ).round()
                },
            )
        }
    }
}

private class Stretching(var widgets: List<Widget>, var finger: Offset = Offset.Zero) {
    fun show(next: List<Widget>, index: Int, haptics: Haptics, onStretch: (List<Widget>?) -> Unit) {
        if (next == widgets) return
        if (next[index].gridPlace != widgets[index].gridPlace) haptics.play(Haptic.CELL_FREE)
        widgets = next
        onStretch(next)
    }
}

private class MoveFollow {
    private var tracker = VelocityTracker()

    fun begin(touch: GestureTouch, offset: Offset) {
        tracker = VelocityTracker().also { it.addPosition(touch.uptimeMillis, offset) }
    }

    fun track(touch: GestureTouch, offset: Offset) = tracker.addPosition(touch.uptimeMillis, offset)

    fun velocity() = tracker.calculateVelocity().let { Offset(it.x, it.y) }
}

private fun GestureTouch.pastSlop(slop: Float): Offset {
    val distance = fingerTravel.getDistance()
    return if (distance > slop) fingerTravel * (1f - slop / distance) else Offset.Zero
}

private fun Modifier.edged(color: Color?, shape: Shape, hidden: Boolean) = if (color == null || hidden) this else border(SelectedBorder, color, shape)

private fun Place.holdsWithGap(at: DpOffset, step: Dp, cell: Dp): Boolean {
    val left = step * col
    val top = step * row
    return at.x >= left - TileGap && at.x < left + span(cols, cell) + TileGap && at.y >= top - TileGap && at.y < top + span(rows, cell) + TileGap
}

private fun TileEdge.handleOrigin(place: Place, step: Dp, cell: Dp): DpOffset {
    val left = step * place.col
    val top = step * place.row
    val width = span(place.cols, cell)
    val height = span(place.rows, cell)
    val target = edgeTarget
    val midX = left + width / 2
    val midY = top + height / 2
    val center = when (this) {
        TileEdge.LEFT -> DpOffset(left, midY)
        TileEdge.RIGHT -> DpOffset(left + width, midY)
        TileEdge.TOP -> DpOffset(midX, top)
        TileEdge.BOTTOM -> DpOffset(midX, top + height)
    }
    return DpOffset(center.x - target.width / 2, center.y - target.height / 2)
}

private val TileEdge.edgeTarget get() = if (vertical) DpSize(EdgeTargetAcross, EdgeTargetAlong) else DpSize(EdgeTargetAlong, EdgeTargetAcross)

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun EdgeHandle(edge: TileEdge, modifier: Modifier, shift: () -> IntOffset) {
    val pill = if (edge.vertical) DpSize(EdgeHandleThickness, EdgeHandleLength) else DpSize(EdgeHandleLength, EdgeHandleThickness)
    Box(modifier.offset { shift() }.zIndex(2f).size(edge.edgeTarget), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(pill)
                .background(MaterialTheme.colorScheme.surface, CircleShape)
                .padding(2.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape),
        )
    }
}

@Composable
internal fun DropOutline(widget: Widget, place: Place, valid: Boolean, step: Dp, cell: Dp) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .zIndex(3f)
            .offset(step * place.col, step * place.row)
            .size(span(place.cols, cell), span(place.rows, cell))
            .testTag(DROP_OUTLINE_TAG)
            .border(SelectedBorder, if (valid) colors.primary else colors.error, widget.withGridPlace(place).shownShape.outline()),
    )
}

private fun GraphicsLayerScope.stretchTo(tile: TileDragState, lift: Float) {
    if (size.width <= 0f || size.height <= 0f) return
    val left = tile.stretchOf(TileEdge.LEFT)
    val top = tile.stretchOf(TileEdge.TOP)
    val right = tile.stretchOf(TileEdge.RIGHT)
    val bottom = tile.stretchOf(TileEdge.BOTTOM)
    val shake = tile.refusalShift(RefuseShake.toPx())
    scaleX = lift * (size.width + left + right) / size.width
    scaleY = lift * (size.height + top + bottom) / size.height
    translationX = (right - left) / 2 + shake.x
    translationY = (bottom - top) / 2 + shake.y
}

private fun Offset.leaned(reach: Float): Offset = (this * HANDLE_LEAN).let { Offset(it.x.coerceIn(-reach, reach), it.y.coerceIn(-reach, reach)) }
