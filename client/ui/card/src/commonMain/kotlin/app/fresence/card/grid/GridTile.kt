package app.fresence.card.grid

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import app.fresence.card.cat.catSeat
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.placedAt
import app.fresence.card.geometry.rect
import app.fresence.card.geometry.span
import app.fresence.card.media.LocalMediaFetch
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.placedAt
import app.fresence.card.motion.LocalTileValue
import app.fresence.card.motion.LocalTilesShown
import app.fresence.card.motion.ShownTimeEffect
import app.fresence.card.scene.rememberScene
import app.fresence.card.tile.AccessState
import app.fresence.card.tile.AccessTile
import app.fresence.card.tile.ChooseAppsTile
import app.fresence.card.tile.ComputerGroups
import app.fresence.card.tile.Exchange
import app.fresence.card.tile.HealthHelpTile
import app.fresence.card.tile.LiveValues
import app.fresence.card.tile.LocalTileOpening
import app.fresence.card.tile.Revealing
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.StageRims
import app.fresence.card.tile.TileArrival
import app.fresence.card.tile.TileOpenState
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.VisibleTile
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.awaitFrame
import app.fresence.card.tile.cols
import app.fresence.card.tile.drawsAppBoard
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.outline
import app.fresence.card.tile.placed
import app.fresence.card.tile.plateColors
import app.fresence.card.tile.reading
import app.fresence.card.tile.revealPulse
import app.fresence.card.tile.rows
import app.fresence.card.tile.shownShape
import app.fresence.card.tile.showsSeries
import app.fresence.card.tile.slot
import app.fresence.card.tile.unseenRim
import app.fresence.model.WidgetView
import app.fresence.uikit.LocalInspectedDevice
import app.fresence.uikit.LocalTileInspector
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Widget
import kotlin.math.roundToInt
import androidx.compose.runtime.State as ComposeState
import fresence.content.v1.Place as NewPlace

@Immutable
internal data class OpenTile(
    val place: Place,
    // Null once the viewer has closed and the tile only plays out its farewell.
    val size: DpSize?,
    val item: String,
    val shown: SeriesItem?,
    val series: TileSeries?,
    val viewer: MediaViewerState?,
    val playback: SeriesPlayback?,
)

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun GridTile(
    tile: VisibleTile,
    leaves: Boolean,
    move: TileMove,
    cast: TileCast,
    cell: Dp,
    open: OpenTile?,
    opening: TileOpenState,
    openId: ComposeState<String?>,
    tap: ComposeState<(VisibleTile) -> Unit>,
    isLive: ComposeState<Boolean>,
    kind: GridKind,
    stageRims: StageRims,
    live: Boolean,
    moves: Boolean,
    access: AccessState,
    series: TileSeries?,
    photoFile: String?,
    clipFile: String?,
    reveal: Revealing?,
    tileEnter: ((index: Int) -> Float)?,
    arrival: TileArrival?,
    computers: ComputerGroups?,
    liveValues: LiveValues?,
    timing: TileTiming?,
) {
    val widget = tile.widget
    val place = widget.gridPlace
    val closedFrame = DpSize(span(place.cols, cell), span(place.rows, cell))
    val placed = (timing?.modifier ?: Modifier).then(tilePlacement(tile, move, cell, open, reveal, tileEnter, arrival))
    TileSlotEffects(tile, move, cast, moves, leaves)
    val tileOpening = rememberTileOpening(tile, openable = !tile.dimmed && !leaves, open, kind, stageRims, opening, isLive, openId, tap)
    val target = rememberCellFace(tile, closedFrame, access)
    val container = MaterialTheme.colorScheme.plateColors(widget, hasData = tile.view.reading() != null).first
    val seat = if (kind == GridKind.ROW && open == null && !leaves && tile.seatsCat(target)) placed.catSeat(tile.view, widget.shownShape.outline()) else placed
    Exchange(target, { it.key }, seat.clip(widget.shownShape.outline()), container = container, arrived = rememberArrived(arrival, tile.index)) { shown ->
        val fill = (if (open != null) Modifier.fillMaxSize() else Modifier.size(shown.frame)).slot("cell")
        val swapped = shown.tile
        when {
            swapped.access != null -> AccessTile(swapped.widget, swapped.access, revoked = swapped.access in access.revoked, access.request, fill)
            shown.help && access.explainHealth != null -> HealthHelpTile(swapped.widget, access.explainHealth, fill)
            shown.asks && access.chooseApps != null -> ChooseAppsTile(swapped.widget, access.chooseApps, fill)
            else -> TileBody(shown, open, kind, series, photoFile, clipFile, opening, tileOpening, arrival, tile.index, live, computers, liveValues, fill)
        }
    }
}

@Composable
private fun rememberArrived(arrival: TileArrival?, index: Int): () -> Boolean = remember(arrival, index) {
    val visible = derivedStateOf { arrival == null || arrival.alpha(index) > 0f }
    visible::value
}

@Composable
private fun tilePlacement(
    tile: VisibleTile,
    move: TileMove,
    cell: Dp,
    open: OpenTile?,
    reveal: Revealing?,
    tileEnter: ((index: Int) -> Float)?,
    arrival: TileArrival?,
): Modifier {
    val widget = tile.widget
    return if (open != null) {
        Modifier.zIndex(1f).placedAt(widget.gridPlace.rect(cell))
    } else {
        Modifier
            .slotOffset(move, cell)
            .entering { move.presence.value }
            .then(reveal?.takeIf { it.type == widget.kind }?.let { Modifier.revealPulse(it, widget.shownShape.outline()) } ?: Modifier)
            .then(tileEnter?.let { enter -> Modifier.entering { enter(tile.index) } } ?: Modifier)
            .then(arrival?.let { Modifier.arriving(it, tile.index) } ?: Modifier)
    }
}

@Composable
@NonRestartableComposable
private fun TileSlotEffects(tile: VisibleTile, move: TileMove, cast: TileCast, moves: Boolean, leaves: Boolean) {
    val place = tile.widget.gridPlace
    LaunchedEffect(place.col, place.row, moves) {
        val at = Offset(place.col.toFloat(), place.row.toFloat())
        if (moves) move.slot.animateTo(at, TileSlide) else move.slot.snapTo(at)
    }
    LaunchedEffect(leaves) {
        move.presence.animateTo(if (leaves) 0f else 1f, TilePresence)
        if (leaves) cast.leaving.remove(tile.id)
    }
}

@Composable
private fun rememberTileOpening(
    tile: VisibleTile,
    openable: Boolean,
    open: OpenTile?,
    kind: GridKind,
    stageRims: StageRims,
    opening: TileOpenState,
    isLive: ComposeState<Boolean>,
    openId: ComposeState<String?>,
    tap: ComposeState<(VisibleTile) -> Unit>,
): TileOpening? {
    val widget = tile.widget
    val showsSeries = widget.kind.showsSeries
    val openedSize = open?.size
    val series = open?.series
    val viewer = open?.viewer
    val tilePlayback = open?.playback?.takeIf { openedSize != null && showsSeries }
    val farewell = open?.playback?.takeIf { openedSize == null && showsSeries }
    val landing = farewell?.let { series?.shown(open.item)?.takeIf { it.id != open.item } }
    return remember(openable, openedSize, kind, tilePlayback, farewell, series, landing, viewer, stageRims, tile) {
        if (openable) {
            TileOpening(
                openedSize,
                series = tilePlayback,
                segments = series?.offered?.segments.orEmpty(),
                items = series?.offered?.items.orEmpty(),
                viewer = viewer,
                closedShape = widget.shownShape,
                farewell = farewell,
                landing = landing,
                landed = { opening.landed.value },
                rims = stageRims,
                share = series?.onShare,
                ownActions = series?.ownActions,
            ) {
                if (isLive.value && (openId.value == null || openId.value == tile.id)) tap.value(tile)
            }
        } else {
            null
        }
    }
}

@Composable
private fun rememberCellFace(tile: VisibleTile, closedFrame: DpSize, access: AccessState): CellFace {
    val help = tile.access == null && tile.explained && access.explainHealth != null
    val asks = tile.access == null && !help && tile.asksApps && access.chooseApps != null
    val drawn = rememberScene(tile.view.look) != null
    return remember(tile, closedFrame, help, asks, drawn) { CellFace(tile, closedFrame, help, asks, cellKey(tile, help, asks, drawn)) }
}

@Composable
@NonRestartableComposable
private fun TileBody(
    shown: CellFace,
    open: OpenTile?,
    kind: GridKind,
    series: TileSeries?,
    photoFile: String?,
    clipFile: String?,
    opening: TileOpenState,
    tileOpening: TileOpening?,
    arrival: TileArrival?,
    index: Int,
    live: Boolean,
    computers: ComputerGroups?,
    liveValues: LiveValues?,
    modifier: Modifier = Modifier,
) {
    val shownTile = shown.tile
    val shownWidget = shownTile.widget
    val type = shownWidget.kind
    val closedOn by remember(opening, shownTile.id) { derivedStateOf { opening.itemOn(shownTile.id) } }
    val face = faceFor(open?.let { shownTile.view.grownTo(it.place) } ?: shownTile.view, open, series, closedOn, photoFile, clipFile)
    val fetch = LocalMediaFetch.current
    val device = LocalInspectedDevice.current
    val inspected = LocalTileInspector.current?.tracked(face.inspected(shownTile, kind, device, fetch)) ?: Modifier
    val arrived = remember(arrival, index) { { arrival?.value?.invoke(index) ?: 1f } }
    CompositionLocalProvider(
        LocalTileValue provides arrived,
        LocalTileOpening provides tileOpening,
        LocalMediaFetch provides (face.unavailable?.let { fetch.copy(photoUnavailable = it, clipUnavailable = it) } ?: fetch),
    ) {
        WidgetTile(
            face.view,
            face.photoFile,
            face.clipFile,
            shownTile.dimmed,
            live = live,
            modifier = modifier.then(inspected),
            rim = series?.takeIf { type.showsSeries }?.unseenRim(),
            knownSize = shown.frame.takeUnless { type.showsSeries },
            computers = computers,
            liveValues = liveValues,
        )
    }
}

internal fun faceFor(view: WidgetView, open: OpenTile?, series: TileSeries?, closedOn: String?, photoFile: String?, clipFile: String?): TileFace {
    val type = view.widget.kind
    val item = if (open != null) open.shown else series?.takeIf { type.showsSeries && it.items.isNotEmpty() }?.shown(closedOn)
    return item?.takeIf { type.showsSeries }?.face(view, photoFile, clipFile) ?: TileFace(view, photoFile, clipFile)
}

private const val GROW_THRESHOLD = 0.001f
private const val ENTER_FROM_SCALE = 0.7f
private val TilePresence = Motion.panel(GROW_THRESHOLD)
private val TileSlide = Motion.panel(Offset(GROW_THRESHOLD, GROW_THRESHOLD))

internal class TileMove(at: Offset, shown: Float) {
    val slot = Animatable(at, Offset.VectorConverter)
    val presence = Animatable(shown)
}

private fun Modifier.slotOffset(move: TileMove, cell: Dp): Modifier = offset {
    val step = (cell + TileGap).toPx()
    IntOffset((move.slot.value.x * step).roundToInt(), (move.slot.value.y * step).roundToInt())
}

private class CellFace(val tile: VisibleTile, val frame: DpSize, val help: Boolean, val asks: Boolean, val key: String)

private val Widget.drawsItsOwnCat: Boolean get() = kind == WidgetKind.WEATHER || kind == WidgetKind.AIR || drawsAppBoard

private fun VisibleTile.seatsCat(face: CellFace) = widget.gridPlace.row == 0 && !dimmed && access == null && !face.help && !face.asks && !widget.drawsItsOwnCat

private val MovesItsEmptyFace = setOf(WidgetKind.MEDIA, WidgetKind.GAME)

private fun cellKey(tile: VisibleTile, help: Boolean, asks: Boolean, drawn: Boolean): String {
    val cells = tile.widget.gridPlace.let { "${it.cols}x${it.rows}" }
    return when {
        tile.access != null -> "access:${tile.access}:$cells"
        help -> "help:$cells"
        asks -> "apps:$cells"
        tile.widget.kind.showsSeries -> "series:${tile.widget.kind}"
        drawn -> "${tile.widget.kind}:$cells:look"
        tile.dimmed && tile.widget.kind !in MovesItsEmptyFace -> "${tile.widget.kind}:$cells:empty"
        else -> "${tile.widget.kind}:$cells"
    }
}

@Stable
internal class ResolvedTiles(val with: (lost: Map<String, VisibleTile>) -> List<VisibleTile>) {
    val now by derivedStateOf(structuralEqualityPolicy()) { with(emptyMap()) }
}

internal class TileCast {
    private var known: Set<String>? = null
    private var last: Map<String, VisibleTile> = emptyMap()
    private val moves = HashMap<String, TileMove>()
    val leaving = mutableStateMapOf<String, VisibleTile>()

    fun move(tile: VisibleTile, fresh: Boolean): TileMove = moves.getOrPut(tile.id) {
        val place = tile.widget.gridPlace
        val arrives = fresh && known?.contains(tile.id) == false
        TileMove(Offset(place.col.toFloat(), place.row.toFloat()), if (arrives) 0f else 1f)
    }

    @Composable
    fun staying(tiles: ResolvedTiles, animates: Boolean): List<VisibleTile> {
        val now = tiles.now
        val lost = if (animates) last - now.mapTo(HashSet()) { it.id } else emptyMap()
        val kept = lost.filterKeys { key(it) { staysForNow() } }
        val visible = if (kept.isEmpty()) now else tiles.with(kept)
        SideEffect { update(visible, animates) }
        return visible
    }

    fun departing(now: Set<String>, animates: Boolean): Collection<VisibleTile> = buildMap {
        if (animates) putAll(last)
        putAll(leaving)
    }.filterKeys { it !in now }.values

    private fun update(visible: List<VisibleTile>, animates: Boolean) {
        val now = visible.associateBy { it.id }
        if (animates) last.values.filter { it.id !in now }.forEach { leaving[it.id] = it }
        now.keys.forEach { leaving.remove(it) }
        moves.keys.retainAll(now.keys + leaving.keys)
        last = now
        known = now.keys
    }
}

@Composable
private fun staysForNow(): Boolean {
    var stays by remember { mutableStateOf(true) }
    ShownTimeEffect(Unit) {
        awaitFrame(withFrameMillis { it } + Motion.ChangeHoldMs)
        stays = false
    }
    return stays && LocalTilesShown.current.value
}

private fun Modifier.arriving(arrival: TileArrival, index: Int) = graphicsLayer {
    alpha = arrival.alpha(index)
    scaleX = arrival.scale(index)
    scaleY = scaleX
}

private fun Modifier.entering(progress: () -> Float) = graphicsLayer {
    val p = progress()
    alpha = p
    scaleX = lerp(ENTER_FROM_SCALE, 1f, p)
    scaleY = scaleX
}

private fun WidgetView.grownTo(place: Place) =
    copy(widget = widget.copy(place = NewPlace(col = place.col, row = place.row, cols = place.cols, rows = place.rows), shape = widget.shownShape))
