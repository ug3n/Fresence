@file:Suppress("ktlint:compose:lambda-param-in-effect", "ktlint:compose:multiple-emitters-check")

package app.fresence.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.covers
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.span
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.tile.RoundedTile
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.outline
import app.fresence.card.tile.shownShape
import app.fresence.card.tile.withGridPlace
import app.fresence.ui.factory.HandleOverhang
import app.fresence.uikit.Haptic
import app.fresence.uikit.Symbol
import app.fresence.uikit.minute
import app.fresence.uikit.now
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.coverScale
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import kotlin.math.min
import kotlin.math.roundToInt

const val GRID_TILE_TAG = "grid_tile"
internal const val GRID_TAG = "grid"

internal val RememberedTileId = SemanticsPropertyKey<String>("RememberedTileId")
internal val DrawnTileId = SemanticsPropertyKey<String>("DrawnTileId")
const val DROP_OUTLINE_TAG = "drop_outline"

fun Density.selectionBounds(grid: Rect, place: Place): Rect {
    val cell = cellSize(grid.width.toDp()).toPx()
    val step = cell + TileGap.toPx()

    @Suppress("ktlint:standard:max-line-length")
    val tile = Rect(
        Offset(grid.left + place.col * step, grid.top + HandleOverhang.toPx() + place.row * step),
        Size(
            place.cols * step - TileGap.toPx(),
            place.rows * step - TileGap.toPx(),
        ),
    )
    return tile.inflate(HandleOverhang.toPx())
}

internal class Carried(
    val widget: Widget,
    val id: String?,
    val landing: Boolean,
    val base: Layout,
    val plan: (Place) -> DropPlan?,
    val drawn: Boolean = true,
    val covered: (Offset) -> Boolean = { false },
    val pointer: () -> Offset?,
)

private class Hover(val over: List<Widget>, val index: Int?)

private class Departed(val widget: Widget, val depth: Int)

private class Departing(val edge: TileEdge, val tiles: List<Departed>)

@Composable
private fun DepartingTile(tile: Departed, edge: TileEdge, step: Dp, departed: () -> Float, content: @Composable () -> Unit) {
    val place = tile.widget.gridPlace
    val depth = tile.depth.toFloat().coerceAtMost(DECK_SHOWN_DEPTH)
    val look = PushLook(edge, peekOf = { 1f }, shakeOf = { 0f }, depthOf = { depth }, departedOf = departed)
    Box(
        Modifier
            .zIndex(-1f - tile.depth)
            .offset(step * place.col, step * place.row)
            .pushMotion(look, MaterialTheme.colorScheme.surface)
            .clip(tile.widget.shownShape.outline()),
    ) { content() }
}

internal class PushedOut(val count: Int, val change: PlacedChange? = null, val undo: () -> Unit)

internal enum class PlacedChange { RESIZED, MOVED }

@Stable
internal data class GridTiles(
    val widgets: List<Widget>,
    val kind: GridKind,
    val selected: String?,
    val target: Pair<Int, Int>?,
    val replaceable: ((Int) -> Boolean)?,
    val errors: Set<Int> = emptySet(),
)

@Stable
internal data class GridLook(val samples: DrawnSamples, val spread: GridSpread = GridSpread.Done, val contentScroll: () -> Int = { 0 })

@Stable
internal data class Flying(val ids: Set<String>, val faces: TileFaces)

@Stable
internal data class GridCarry(val carried: Carried?, val flying: Flying, val held: String? = null)

@Stable
internal data class GridEvents(
    val onReplace: (Int) -> Unit,
    val onSelect: (String?) -> Unit,
    val onChange: (List<Widget>) -> Unit,
    val onRemove: (Int) -> Unit,
    val onEmptyCell: (col: Int, row: Int) -> Unit,
    val onMoving: (String, Boolean) -> Unit,
    val onResizing: (String, TileEdge?) -> Unit,
    val onCarryTarget: (Place?, DropPlan?, Layout) -> Unit,
    val onRestore: (List<Widget>) -> Unit = { onChange(it) },
    val onPushedOut: (PushedOut) -> Unit = {},
    val releasedOverSheet: () -> Boolean = { false },
)

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun GridEditor(tiles: GridTiles, look: GridLook, carry: GridCarry, events: GridEvents, modifier: Modifier = Modifier) {
    val (widgets, kind, selected, target, replaceable, errors) = tiles
    val (samples, spread, contentScroll) = look
    val (carried, flying, held) = carry
    val (onReplace, onSelect, onChange, onRemove, onEmptyCell, onMoving, onResizing, onCarryTarget, onRestore, onPushedOut) = events
    val minute = minute()
    BoxWithConstraints(modifier.fillMaxWidth().padding(vertical = HandleOverhang)) {
        val cell = cellSize(maxWidth)
        val step = cell + TileGap
        var stretching by remember(carried == null) { mutableStateOf<List<Widget>?>(null) }
        var pushing by remember(carried == null) { mutableStateOf<Pushing?>(null) }
        var restored by remember { mutableStateOf<Restored?>(null) }
        var departing by remember { mutableStateOf<Departing?>(null) }
        val stepPx = with(LocalDensity.current) { step.toPx() }
        val cellPx = with(LocalDensity.current) { cell.toPx() }
        var gridCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
        val carriedWidget = carried?.takeIf {
            it.landing
        }?.widget?.let { it.withGridPlace(it.gridPlace.copy(rows = it.gridPlace.rows.coerceAtMost(kind.rows))) }
        val carryTarget = remember(carriedWidget, stepPx) {
            derivedStateOf {
                carriedWidget?.let { w ->
                    gridCoords?.let { grid ->
                        carried.pointer()?.takeUnless(carried.covered)?.let { w.gridPlace.carriedTo(grid.windowToLocal(it), kind.rows, stepPx, cellPx) }
                    }
                }
            }
        }.value
        val plan = remember(carryTarget?.place, carried?.widget, carried?.base) { carryTarget?.place?.let { carried?.plan?.invoke(it) } }
        val carryLayout = plan?.let { p ->
            val byId = p.preview.widgets(kind).associateBy { it.id }
            widgets.map { byId[it.id] ?: it }
        }
        val carryPushing = plan?.takeIf { it.pushed.isNotEmpty() }?.let { Pushing(kind.pushOutEdge(), 0f, emptySet()) }
        val activePushing = carryPushing ?: pushing
        val layout = carryLayout ?: stretching?.takeIf { it.size == widgets.size } ?: widgets
        val restore by rememberUpdatedState(onRestore)
        val pushedOut by rememberUpdatedState(onPushedOut)
        fun keepPushed(stretched: Int, edge: TileEdge, result: List<Widget>) {
            val kept = result.withoutPushedOut(kind)
            val before = widgets
            val chosen = selected
            departing = Departing(
                edge,
                result.indices.filter { !result[it].gridPlace.fitsIn(kind) }.map { i ->
                    Departed(before[i].withGridPlace(result[i].gridPlace.atWall(edge, kind)), result.newerOut(i, before, edge, kind))
                },
            )
            onChange(kept)
            onSelect(before[stretched].id)
            pushedOut(
                PushedOut(result.size - kept.size) {
                    departing = null
                    restored = Restored(before, edge, result.indices.filter { !result[it].gridPlace.fitsIn(kind) }.toSet())
                    restore(before)
                    onSelect(chosen)
                },
            )
        }
        val occupied = carried?.id?.let { id -> layout.removed(layout.indexOfFirst { it.id == id }) } ?: layout

        @Composable
        @Suppress("ktlint:standard:max-line-length")
        fun tile(widget: Widget, place: Place, selected: Boolean, index: Int? = null) = Box(
            Modifier.size(span(place.cols, cell), span(place.rows, cell)).semantics { this[DrawnTileId] = widget.id },
        ) {
            val placed = widget.withGridPlace(place)
            val drawn by remember(spread, index) { derivedStateOf { index == null || spread.tiles(index) } }
            val arrives = remember { !drawn || !Snapshot.withoutReadObservation { spread.arrivesWhole } }
            if (drawn) {
                val arrival = remember { Animatable(if (arrives) 0f else 1f) }
                val arrive = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                if (arrives) LaunchedEffect(arrival) { arrival.animateTo(1f, arrive) }
                val fade = if (arrives) Modifier.graphicsLayer { alpha = arrival.value } else Modifier
                val limit = LocalAnimationLimit.current.takeUnless { widget.id == held || widget === carriedWidget }
                CompositionLocalProvider(LocalAnimationLimit provides limit) {
                    OnCardTile(placed, samples, { minute.value }, selected, Modifier.fillMaxSize().then(fade))
                }
            }
        }
        val cellsShown by remember(spread) { derivedStateOf { spread.cells } }
        val reachPx = with(LocalDensity.current) { HandleOverhang.toPx() }
        val grabPx = with(LocalDensity.current) { DpSize(EdgeTargetAcross, EdgeTargetAlong).toSize() }
        var hover by remember { mutableStateOf<Hover?>(null) }
        val pointerAt = remember { arrayOfNulls<Offset>(1) }
        val hoveredIndex = hover?.let { h ->
            if (h.over == widgets) {
                h.index
            } else {
                pointerAt[0]?.let {
                    widgets.hoveredTile(
                        it,
                        stepPx,
                        cellPx,
                        reachPx,
                        kind,
                        grabPx,
                        h.index.takeIf { h.over.size == widgets.size },
                    )
                }
            }
        }
        val current by rememberUpdatedState(widgets)
        Box(
            Modifier
                .fillMaxWidth()
                .height(span(kind.rows, cell))
                .onPlaced { gridCoords = it }
                .pointerInput(stepPx) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.first()
                            val gone = change.type != PointerType.Mouse || event.type == PointerEventType.Exit
                            pointerAt[0] = change.position.takeUnless { gone }
                            val shown = hover?.takeIf { it.over == current }
                            when {
                                gone -> hover = null
                                event.buttons.areAnyPressed -> {}
                                else -> {
                                    val next = current.hoveredTile(change.position, stepPx, cellPx, reachPx, kind, grabPx, shown?.index)
                                    if (shown == null || next != shown.index) hover = Hover(current, next)
                                }
                            }
                        }
                    }
                },
        ) {
            if (!cellsShown) return@Box
            for (row in 0 until kind.rows) {
                for (col in 0 until GRID_COLUMNS) {
                    if (occupied.isFree(col, row)) {
                        EmptyCell(Modifier.offset(step * col, step * row).size(cell), targeted = target == col to row) {
                            onEmptyCell(col, row)
                        }
                    }
                }
            }
            fun pick(index: Int) {
                when (replaceable?.invoke(index)) {
                    null -> onSelect(widgets[index].id.takeIf { it != selected })
                    true -> onReplace(index)
                    false -> {}
                }
            }

            fun tapAt(col: Int, row: Int) {
                val hit = widgets.indexOfFirst { it.gridPlace.covers(col, row) }
                when {
                    hit >= 0 -> pick(hit)
                    col in 0 until GRID_COLUMNS && row in 0 until kind.rows -> onEmptyCell(col, row)
                }
            }

            widgets.forEachIndexed { index, widget ->
                if (widget.id != carried?.id) {
                    key(widget.id) {
                        val fits = replaceable?.invoke(index)
                        val dimmed = fits == false
                        val laid = layout[index].gridPlace
                        val out = !laid.fitsIn(kind)
                        val push = activePushing?.let { p ->
                            when {
                                out -> TilePush(p.edge, 0f, out = true, depth = layout.newerOut(index, widgets, p.edge, kind))
                                index in p.threatened -> TilePush(p.edge, p.pressure, out = false)
                                else -> null
                            }
                        }
                        EditableTile(
                            slot = TileSlot(widgets, widget.id, if (out) laid.atWall(activePushing?.edge ?: TileEdge.RIGHT, kind) else laid, kind, step, cell),
                            marks = TileMarks(
                                selected = widget.id == selected,
                                outlined = fits == true,
                                isError = index in errors,
                                movable = fits == null,
                                hovered = index == hoveredIndex,
                                dimmed = dimmed,
                            ),
                            flow = TileFlow(
                                push = push,
                                sliding = stretching != null || carryLayout != null,
                                returning = restored?.takeIf { it.widgets == widgets && index in it.indices },
                                held = held == widget.id,
                                hidden = widget.id in flying.ids,
                                contentScroll = contentScroll,
                            ),
                            events = TileEvents(
                                onSelect = { pick(index) },
                                onTapBeside = { col, row -> tapAt(col, row) },
                                onChange = onChange,
                                onStretch = { stretching = it },
                                onPushing = { pushing = it },
                                onPushedOut = { edge, result -> keepPushed(index, edge, result) },
                                onMoving = { on -> onMoving(widget.id, on) },
                                onResizing = { edge -> onResizing(widget.id, edge) },
                                onRemove = { onRemove(index) },
                                releasedOverSheet = events.releasedOverSheet,
                            ),
                        ) { place -> RecordedFace(flying, kind to widget.id) { tile(widget, place, widget.id == selected, index) } }
                    }
                }
            }
            departing?.let { gone ->
                key(gone) {
                    val departed = remember { Animatable(0f) }
                    gone.tiles.forEach { DepartingTile(it, gone.edge, step, { departed.value }) { tile(it.widget, it.widget.gridPlace, false) } }
                    LaunchedEffect(Unit) {
                        departed.animateTo(1f, Motion.panel(Motion.RestFraction))
                        if (departing === gone) departing = null
                    }
                }
            }
            if (carried != null && carriedWidget != null) {
                val widget = carriedWidget
                val targetPlace = carryTarget?.place

                fun topLeft(): Offset? = gridCoords?.let { grid ->
                    carried.pointer()?.let { widget.gridPlace.carriedTo(grid.windowToLocal(it), kind.rows, stepPx, cellPx).topLeft }
                }
                val haptics = rememberHaptics()
                var entered by remember { mutableStateOf(false) }
                LaunchedEffect(targetPlace, plan) { onCarryTarget(targetPlace, plan, carried.base) }
                LaunchedEffect(targetPlace) {
                    if (entered) haptics.play(if (targetPlace != null) Haptic.CELL_FREE else Haptic.CELL_TAKEN)
                    entered = true
                }
                if (carried.drawn) {
                    Box(
                        Modifier
                            .zIndex(1f)
                            .offset { topLeft()?.round() ?: IntOffset.Zero }
                            .graphicsLayer {
                                scaleX = LIFT_SCALE
                                scaleY = LIFT_SCALE
                            }
                            .clip(widget.shownShape.outline()),
                    ) {
                        tile(widget, widget.gridPlace, selected = false)
                    }
                }
                if (targetPlace != null) DropOutline(widget, plan?.lands ?: targetPlace, valid = plan != null, step, cell)
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-without-default-check")
private fun EmptyCell(modifier: Modifier, targeted: Boolean, onClick: () -> Unit) {
    val outline = if (targeted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier
            .clip(RoundedTile)
            .clickable(onClick = onClick)
            .drawBehind {
                val r = 16.dp.toPx()
                drawRoundRect(
                    outline,
                    cornerRadius = CornerRadius(r, r),
                    style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Symbol("add", size = 18.dp, tint = outline)
    }
}

@Composable
private fun RecordedFace(flying: Flying, slot: FaceSlot, content: @Composable () -> Unit) {
    val layer = if (slot.second in flying.ids) rememberGraphicsLayer() else null
    if (layer != null) {
        DisposableEffect(layer) {
            flying.faces[slot] = layer
            onDispose { flying.faces.remove(slot) }
        }
    }
    Box(if (layer == null) Modifier else Modifier.drawWithContent { layer.record { this@drawWithContent.drawContent() } }) { content() }
}

private fun List<Widget>.hoveredTile(at: Offset, step: Float, cell: Float, reach: Float, kind: GridKind, grab: Size, current: Int?): Int? {
    fun bounds(place: Place) = Rect(
        Offset(step * place.col, step * place.row),
        Size(cell + step * (place.cols - 1), cell + step * (place.rows - 1)),
    )

    fun grabs(index: Int): Boolean = TileEdge.entries.any { edge ->
        if (!canStretch(index, edge, kind)) return@any false
        val box = bounds(this[index].gridPlace)
        val middle = when (edge) {
            TileEdge.LEFT -> Offset(box.left, box.center.y)
            TileEdge.RIGHT -> Offset(box.right, box.center.y)
            TileEdge.TOP -> Offset(box.center.x, box.top)
            TileEdge.BOTTOM -> Offset(box.center.x, box.bottom)
        }
        val size = if (edge.vertical) grab else Size(grab.height, grab.width)
        Rect(middle - Offset(size.width / 2, size.height / 2), size).contains(at)
    }
    if (current != null && current in indices && grabs(current)) return current
    return indices.firstOrNull { bounds(this[it].gridPlace).contains(at) } ?: indices.firstOrNull { bounds(this[it].gridPlace).inflate(reach).contains(at) }
}

internal fun faceScale(face: Size, box: Size, flown: Size): Size {
    val cover = coverScale(face, flown)
    return Size(cover * box.width / flown.width, cover * box.height / flown.height)
}

private fun Modifier.landingFace(carry: CarryFlight, face: () -> GraphicsLayer?) = drawBehind {
    val layer = face() ?: return@drawBehind
    val own = layer.size.toSize()
    val flown = carry.rect().size
    if (own.isEmpty() || flown.isEmpty()) return@drawBehind
    val scale = faceScale(own, size, flown)
    withTransform({
        translate((size.width - own.width * scale.width) / 2, (size.height - own.height * scale.height) / 2)
        scale(scale.width, scale.height, Offset.Zero)
    }) { drawLayer(layer) }
}

@Composable
internal fun CarryOverlay(drag: EditorDrag, offers: SampleElements, layout: Layout, modifier: Modifier = Modifier) {
    val gridWidth = drag.gridFrames.values.firstOrNull()?.laid?.width ?: return
    val density = LocalDensity.current
    val cell = with(density) { cellSize(gridWidth.toDp()).toPx() }
    val gap = with(density) { TileGap.toPx() }
    drag.cellPx = cell
    drag.gapPx = gap
    drag.overhangPx = with(density) { HandleOverhang.toPx() }
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(modifier.fillMaxSize().onPlaced { coords = it }) {
        for (carry in listOfNotNull(drag.fetch) + drag.flights) {
            carry.cellPx = cell
            carry.gapPx = gap
            key(carry) {
                CompositionLocalProvider(LocalAnimationLimit provides null) { CarriedTile(carry, drag, offers, layout) { coords } }
            }
        }
    }
}

@Composable
private fun CarriedTile(carry: CarryFlight, drag: EditorDrag, offers: SampleElements, layout: Layout, coords: () -> LayoutCoordinates?) {
    val density = LocalDensity.current
    val slot = carry.landing?.slot
    fun hasFace() = slot != null && drag.faces[slot] != null
    LaunchedEffect(carry.leg) {
        if (carry.leg == CarryLeg.Held) {
            carry.flight.open()
        } else {
            carry.flight.close()
            carry.flight.landed()
            if (hasFace()) carry.dissolveOffer()
            drag.flown(carry)
        }
    }
    val faced = hasFace()
    LaunchedEffect(faced) { if (faced) carry.dissolveOffer() }
    val drawn = slot?.let { (grid, id) -> layout.widgets(grid).firstOrNull { it.id == id } } ?: carry.widget
    val size = carry.size(drawn.gridPlace)
    Box(
        Modifier
            .graphicsLayer {
                val space = coords() ?: return@graphicsLayer
                val rect = carry.rect()
                val at = space.windowToLocal(rect.topLeft)
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = at.x
                translationY = at.y
                scaleX = rect.width / this.size.width
                scaleY = rect.height / this.size.height
                shadowElevation = 8.dp.toPx() * carry.raised
                this.shape = drawn.shownShape.outline()
                clip = true
            }
            .size(with(density) { size.width.toDp() }, with(density) { size.height.toDp() })
            .testTag(LIFTED_TILE_TAG),
    ) {
        if (slot != null) Box(Modifier.matchParentSize().landingFace(carry) { drag.faces[slot] })
        if (carry.offered) OfferedFace(carry, offers, size)
    }
}

@Composable
private fun OfferedFace(carry: CarryFlight, offers: SampleElements, frame: Size) {
    val now = now()
    val view = remember(carry, offers, now) { offers.thumbnail(carry.widget, now) }
    val own = carry.size(carry.widget.gridPlace)
    WidgetTile(
        view,
        photoFile = null,
        clipFile = null,
        dimmed = false,
        Modifier.layout { measurable, constraints ->
            val flown = carry.rect().size.takeUnless { it.isEmpty() } ?: own
            val room = own.grownTo(flown)
            val look = measurable.measure(Constraints.fixed(room.width.roundToInt(), room.height.roundToInt()))
            layout(constraints.maxWidth, constraints.maxHeight) {
                look.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = frame.width / look.width
                    scaleY = frame.height / look.height
                    alpha = carry.offerShown
                }
            }
        },
        showExpiry = false,
    )
}

private fun Size.grownTo(shape: Size): Size = shape / min(shape.width / width, shape.height / height)
