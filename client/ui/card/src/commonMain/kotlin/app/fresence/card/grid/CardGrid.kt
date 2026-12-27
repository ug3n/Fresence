@file:Suppress("ktlint:compose:compositionlocal-allowlist", "ktlint:compose:lambda-param-in-effect")

package app.fresence.card.grid

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.heightOf
import app.fresence.card.geometry.rowsSpanning
import app.fresence.card.geometry.span
import app.fresence.card.media.LastClipLinger
import app.fresence.card.media.MediaFetch
import app.fresence.card.media.followPages
import app.fresence.card.media.rememberSeriesViewer
import app.fresence.card.media.restartsOnReturn
import app.fresence.card.media.unfold.CardMediaPlace
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.motion.LocalTilesShown
import app.fresence.card.tile.AccessState
import app.fresence.card.tile.ComputerGroups
import app.fresence.card.tile.GAME_ELEMENT
import app.fresence.card.tile.LiveValues
import app.fresence.card.tile.LocalTileTextMeasurer
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.Revealing
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.StageRims
import app.fresence.card.tile.TileArrival
import app.fresence.card.tile.TileEvent
import app.fresence.card.tile.TileOpenState
import app.fresence.card.tile.TilePhase
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.Visibility
import app.fresence.card.tile.VisibleTile
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.cols
import app.fresence.card.tile.expiresAt
import app.fresence.card.tile.forms
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.newestPost
import app.fresence.card.tile.on
import app.fresence.card.tile.over
import app.fresence.card.tile.postId
import app.fresence.card.tile.rememberSharedTextMeasurer
import app.fresence.card.tile.rows
import app.fresence.card.tile.seriesItem
import app.fresence.card.tile.seriesPlayback
import app.fresence.card.tile.shownKind
import app.fresence.card.tile.showsSeries
import app.fresence.card.tile.source
import app.fresence.card.tile.visibility
import app.fresence.card.tile.visibleTiles
import app.fresence.card.tile.withItem
import app.fresence.media.ClipVideoSeeks
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.uikit.BackHandler
import app.fresence.uikit.InspectedDevice
import app.fresence.uikit.InspectedMedia
import app.fresence.uikit.InspectedTile
import app.fresence.uikit.LocalFrozenAt
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.minute
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Background
import fresence.media.v1.Kind
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import androidx.compose.runtime.State as ComposeState

private val WarmUpDelay = 500.milliseconds

@Composable
fun rememberTileOpenState(kind: GridKind, place: CardMediaPlace? = null): TileOpenState {
    val scope = rememberCoroutineScope()
    return rememberSaveable(kind, saver = TileOpenState.saver(scope)) { TileOpenState(scope) }.also { it.place = place }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
fun CardGrid(
    views: List<WidgetView>,
    kind: GridKind,
    photoFile: String?,
    clipFile: String?,
    modifier: Modifier = Modifier,
    live: Boolean = true,
    warmUp: Boolean = true,
    reveal: Revealing? = null,
    onGrowing: (Boolean) -> Unit = {},
    access: AccessState = AccessState.None,
    tileEnter: ((index: Int) -> Float)? = null,
    arrival: TileArrival? = null,
    series: TileSeries? = null,
    frozenAt: Instant? = null,
    visibility: (Int, WidgetView) -> Visibility = DefaultVisibility,
    computers: ComputerGroups? = null,
    liveValues: LiveValues? = null,
    stageRims: StageRims = remember { StageRims() },
    opening: TileOpenState = rememberTileOpenState(kind),
) {
    val ticker = LocalNow.current
    val isLive = rememberUpdatedState(live)
    val clock = remember(ticker) { HeldClock(ticker, isLive) }
    val outerMinute = minute()
    val minute = remember(outerMinute) { HeldClock(outerMinute, isLive) }
    val explainHealth = access.explainHealth
    val chooseApps = access.chooseApps
    val visible by remember(views, kind, access.missing, explainHealth != null, chooseApps != null, visibility, liveValues) {
        val shown = liveValues?.over(visibility) ?: visibility
        derivedStateOf(structuralEqualityPolicy()) { views.visibleTiles(kind, access.missing, explainHealth != null, chooseApps != null, shown) }
    }
    val cast = remember(kind) { TileCast() }
    val moves = live && tileEnter == null && LocalTileMotion.current
    SideEffect { cast.update(visible, moves) }
    val shownIds = visible.mapTo(HashSet()) { it.id }
    val openIdState = remember(opening) { derivedStateOf(structuralEqualityPolicy()) { (opening.phase as? TilePhase.Viewing)?.tile } }
    val openId by openIdState
    val stagedId by remember(opening) { derivedStateOf(structuralEqualityPolicy()) { opening.staged?.tile } }
    val openItem by remember(opening) { derivedStateOf(structuralEqualityPolicy()) { opening.staged?.item } }
    LaunchedEffect(opening.farewell) {
        if (opening.farewell == null) return@LaunchedEffect
        awaitDrawn()
        opening.finishFarewell()
    }
    var gridUp by remember(kind) { mutableStateOf(false) }
    var warmed by remember(kind) { mutableIntStateOf(0) }
    LaunchedEffect(kind, live, warmUp) {
        val all = GRID_COLUMNS * kind.rows
        if (live || !warmUp) warmed = all
        if (warmed < all) delay(WarmUpDelay)
        while (warmed < all) {
            awaitDrawn()
            warmed += 1
        }
    }
    val composed = if (live || !warmUp) visible.size else warmed
    val mount = rememberGridMount(visible)
    val neverWaits = tileEnter != null || arrival != null
    fun waits(tile: VisibleTile) = mount != null && !neverWaits && tile.id != stagedId && tile.widget.kind != reveal?.type && !mount.has(tile.id)
    val openedTile = visible.firstOrNull { it.id == stagedId && !it.dimmed }
    val openingKind = openedTile?.widget?.kind
    val single = remember(openedTile?.view, photoFile, clipFile) { openedTile?.view?.singleSeries(photoFile, clipFile) }
    val activeSeries = openingKind?.takeIf { it.showsSeries }?.let { series ?: single }?.takeIf { it.items.isNotEmpty() }
    val latestSeries by rememberUpdatedState(activeSeries)
    val viewer = if (activeSeries != null) {
        val page = activeSeries.items.indexOfFirst { it.id == openItem }.coerceAtLeast(0)
        rememberSeriesViewer(opening.viewerKey, page, { opening.initial(page) }, opening.place) { latestSeries?.items.orEmpty() }
    } else {
        null
    }
    val pagedId by remember(viewer) { derivedStateOf(structuralEqualityPolicy()) { viewer?.shown?.id } }
    val landedId by remember(viewer) { derivedStateOf(structuralEqualityPolicy()) { viewer?.landed?.id } }
    val shownItem = activeSeries?.shown(pagedId ?: openItem)
    fun openTile(tile: VisibleTile, revealed: Revealing? = null) {
        val type = tile.widget.kind
        val tileSeries = series?.takeIf { type.showsSeries && it.items.isNotEmpty() } ?: tile.view.singleSeries(photoFile, clipFile) ?: return
        val closedFace = { faceFor(tile.view, null, series, opening.itemOn(tile.id), photoFile, clipFile) }
        if (revealed == null && !closedFace().opens() && openId != tile.id) return
        val item = tileSeries.shown(revealed?.item ?: opening.itemOn(tile.id))
        val event = if (revealed != null) TileEvent.Reveal(tile.id, item.id) else TileEvent.Tap(tile.id, item.id)
        opening.on(event, tileSeries)
    }
    val tapTile = rememberUpdatedState { tile: VisibleTile -> openTile(tile) }
    LaunchedEffect(reveal?.type, reveal?.opens, reveal?.serial) {
        if (reveal == null || !reveal.opens) return@LaunchedEffect
        visible.firstOrNull { it.widget.kind == reveal.type }?.let { openTile(it, reveal) }
        reveal.onDone()
    }
    val latestViewer by rememberUpdatedState(viewer)
    SideEffect { opening.attach(viewer, activeSeries) }
    val tileGone = openId != null && (openedTile == null || activeSeries == null)
    LaunchedEffect(tileGone) { if (tileGone) opening.on(TileEvent.TileGone) }
    var lastShown by remember(viewer) { mutableStateOf(openItem) }
    LaunchedEffect(viewer, pagedId) {
        val item = latestSeries?.items?.firstOrNull { it.id == pagedId } ?: return@LaunchedEffect
        if (item.id != openItem) opening.on(TileEvent.ItemShown(item.id))
    }
    LaunchedEffect(viewer, landedId) {
        val item = latestSeries?.items?.firstOrNull { it.id == landedId } ?: return@LaunchedEffect
        if (item.id != lastShown) {
            lastShown = item.id
            latestSeries?.onOpened(item)
        }
    }
    viewer?.let {
        LaunchedEffect(it) { it.followPages() }
        LaunchedEffect(it) { opening.watch(it) }
    }
    SideEffect { viewer?.tile?.owner = activeSeries?.owner }
    val media = cardAmbient().media
    val playback = if (viewer != null && shownItem != null) {
        val id = shownItem.id
        viewer.playbacks.getOrPut(id) {
            seriesPlayback(id, media.store.open(id, shownItem.file)) { latestViewer }
        }.also { it.seekable = ClipVideoSeeks && shownItem is SeriesItem.Reel && shownItem.file != null }
    } else {
        null
    }
    DisposableEffect(playback) { onDispose { playback?.interact() } }
    LaunchedEffect(playback, viewer) {
        when {
            playback == null -> Unit
            viewer == null -> if (playback.ended) playback.restart()
            else -> viewer.restartsOnReturn(playback, shownItem?.file, media.store.players)
        }
    }
    LaunchedEffect(playback, playback?.lingering) {
        if (playback?.lingering != true) return@LaunchedEffect
        delay(LastClipLinger)
        if (!playback.lingering || playback.left) return@LaunchedEffect
        opening.on(TileEvent.Lingered)
    }
    if (openId != null) {
        DisposableEffect(Unit) {
            onGrowing(true)
            onDispose { onGrowing(false) }
        }
    }
    if (openId != null && live && LocalTilesShown.current.value) {
        BackHandler { opening.on(TileEvent.Back) }
    }
    if (visible.isEmpty() && !(moves && (gridUp || cast.leaving.isNotEmpty()))) return
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = maxWidth
        val cell = cellSize(width)
        val departing = cast.departing(shownIds, moves)
        val rows = (if (visible.isEmpty()) departing else visible).maxOfOrNull { it.widget.gridPlace.let { place -> place.row + place.rows } } ?: 0
        val gridHeight = span(rows, cell)
        val drawn = remember { arrayOf(gridHeight, gridHeight) }
        val gliding = moves || drawn[0] != drawn[1]
        val glided = animateDpAsState(gridHeight, if (gliding) Motion.panel(Dp.VisibilityThreshold) else snap())
        val up = remember(gliding, gridHeight) { derivedStateOf { gridHeight > 0.dp || gliding && glided.value > 0.dp } }.value
        SideEffect {
            if (!gliding) drawn[0] = gridHeight
            drawn[1] = gridHeight
            gridUp = up
        }
        val open = openItem?.let { item ->
            OpenTile(
                place = Place(col = 0, row = 0, cols = GRID_COLUMNS, rows = rowsSpanning(width, cell)),
                size = DpSize(width, width).takeIf { openId != null && openedTile != null },
                item = item,
                shown = shownItem,
                series = activeSeries,
                viewer = viewer,
                playback = playback,
            )
        }
        val textMeasurer = rememberSharedTextMeasurer()
        val (waiting, ready) = visible.take(composed).partition(::waits)
        val scheme = MaterialTheme.colorScheme
        val plates = remember(waiting, cell, scheme) { waiting.map { it.waitingPlate(cell, scheme) } }
        Box(
            Modifier.fillMaxWidth()
                .keepsStagedTapFromCard { stagedId != null }
                .heightOf { (if (gliding) glided.value else gridHeight).also { drawn[0] = it } }
                .waitingPlates(plates),
        ) {
            CompositionLocalProvider(
                LocalTileMotion provides (LocalTileMotion.current && live),
                LocalNow provides clock,
                LocalMinute provides minute,
                LocalFrozenAt provides frozenAt,
                LocalTileTextMeasurer provides textMeasurer,
            ) {
                if (openId != null) {
                    Box(Modifier.fillMaxSize().zIndex(OpenedBackdropZ).clickable(interactionSource = null, indication = null) { opening.on(TileEvent.Close) })
                }
                (ready + departing).forEach { tile ->
                    val id = tile.id
                    key(id) {
                        val timing = remember(mount) { mount?.let { TileTiming(it.page.mounts) } }
                        GridTile(
                            timing = timing,
                            tile = tile,
                            leaves = id !in shownIds,
                            move = cast.move(tile, fresh = moves && arrival == null),
                            cast = cast,
                            cell = cell,
                            open = open.takeIf { stagedId == id },
                            opening = opening,
                            openId = openIdState,
                            tap = tapTile,
                            isLive = isLive,
                            kind = kind,
                            stageRims = stageRims,
                            live = live,
                            moves = moves,
                            access = access,
                            series = series,
                            photoFile = photoFile,
                            clipFile = clipFile,
                            reveal = reveal,
                            tileEnter = tileEnter,
                            arrival = arrival,
                            computers = computers,
                            liveValues = liveValues,
                        )
                        remember(timing) { timing?.composed() }
                    }
                }
            }
        }
    }
}

// LocalNow and LocalMinute are static: a new provided object recomposes the whole grid, so pausing changes what the clock reads.
class HeldClock(private val ticker: ComposeState<Instant>, private val live: ComposeState<Boolean>) : ComposeState<Instant> {
    private var held = Snapshot.withoutReadObservation { ticker.value }
    override val value: Instant
        get() = if (live.value) ticker.value.also { held = it } else held
}

const val CARD_RESIZE_MS = 280
private const val OpenedBackdropZ = 0.5f

internal class TileFace(val view: WidgetView, val photoFile: String?, val clipFile: String?, val unavailable: Boolean? = null) {
    private val elements get() = (view.state as? WidgetState.Shown)?.elements.orEmpty().values

    fun opens(): Boolean = when (view.shownKind) {
        WidgetKind.PHOTOS -> photoFile != null && elements.any { it.element.photo != null }
        WidgetKind.CLIPS -> clipFile != null && elements.any { it.element.clip != null }
        else -> false
    }

    fun inspected(tile: VisibleTile, kind: GridKind, device: InspectedDevice?, fetch: MediaFetch): InspectedTile {
        val widget = view.widget
        val shown = view.shownKind
        val photo = elements.firstOrNull { it.element.photo != null }
        val clip = elements.firstOrNull { it.element.clip != null }
        return InspectedTile(
            device = device?.id,
            thisDevice = device?.thisDevice,
            own = device?.own,
            grid = kind.toString().lowercase(),
            index = tile.index,
            type = tile.widget.kind.name.lowercase(),
            shownType = shown.takeIf { it != tile.widget.kind }?.name?.lowercase(),
            form = widget.forms.firstOrNull()?.name?.removePrefix("FORM_")?.lowercase(),
            source = widget.source,
            background = widget.background?.inspectedKind(),
            place = with(tile.widget.gridPlace) { "$col,$row ${cols}x$rows" },
            dimmed = tile.dimmed,
            access = tile.access?.toString(),
            opens = opens(),
            photo = photo?.let { InspectedMedia(it.postId, it.expiresAt.toString(), photoFile != null, unavailable ?: fetch.photoUnavailable) },
            clip = clip?.let { InspectedMedia(it.postId, it.expiresAt.toString(), clipFile != null, unavailable ?: fetch.clipUnavailable) },
        )
    }
}

internal fun SeriesItem.face(view: WidgetView, photoFile: String?, clipFile: String?): TileFace = when (this) {
    is SeriesItem.Shot -> TileFace(view.withItem(this), file, clipFile, unavailable)
    is SeriesItem.Reel -> TileFace(view.withItem(this), photoFile, file, unavailable)
}

private fun Background.inspectedKind(): String? = when {
    live == Kind.KIND_PHOTO -> "photo"
    live == Kind.KIND_CLIP -> "clip"
    element?.element == MEDIA_ELEMENT -> "music"
    element?.element == GAME_ELEMENT -> "game"
    url != null -> "url"
    else -> null
}

private val DefaultVisibility: (Int, WidgetView) -> Visibility = { _, view -> view.visibility() }

private fun WidgetView.singleSeries(photoFile: String?, clipFile: String?): TileSeries? {
    if (!widget.kind.showsSeries) return null
    val item = newestPost()?.let { it.seriesItem(if (it.element.clip != null) clipFile else photoFile) } ?: return null
    return TileSeries(listOf(item), seen = setOf(item.id))
}

class OpenedTiles {
    internal val areas = mutableStateMapOf<Any, Rect>()

    fun overlaps(rect: Rect) = areas.values.any { it.overlaps(rect) }
}

val LocalOpenedTiles = staticCompositionLocalOf<OpenedTiles?> { null }

// The stage under a finger can give way to the closed tile before the release, which then reaches the card's toggle unconsumed.
private fun Modifier.keepsStagedTapFromCard(staged: () -> Boolean): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!staged()) return@awaitEachGesture
        do {
            val event = awaitPointerEvent()
            event.changes.forEach { if (!it.pressed) it.consume() }
        } while (event.changes.any { it.pressed })
    }
}
