
package app.fresence.card.media

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.toSize
import app.fresence.card.sky.at
import app.fresence.card.tile.ClaimClipAudio
import app.fresence.card.tile.LocalTileOpening
import app.fresence.card.tile.Picture
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.aspect
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.clipHasSound
import app.fresence.card.tile.rememberClipStill
import app.fresence.card.tile.seriesPlayback
import app.fresence.card.tile.stillSide
import app.fresence.media.ClipPhase
import app.fresence.media.ClipPlayback
import app.fresence.media.ClipVideoCovers
import app.fresence.media.ClipVideoSeeks
import app.fresence.media.FileFrameBox
import app.fresence.media.Leases
import app.fresence.media.LocalLogWarn
import app.fresence.media.MediaSlot
import app.fresence.media.NeighbourClip
import app.fresence.media.PreparedClip
import app.fresence.media.ViewerPhase
import app.fresence.uikit.position
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.time.Duration

// The state of one open viewer, owned by whoever hosts its tile side: the thumb of the shown post, for a pill or an own post.
// drawn is the edge a thumb hides its own picture on: the viewer has drawn the media, not only started to open.
@Stable
class MediaViewing internal constructor(
    internal val viewer: MediaViewerState,
    internal val opening: TileOpening,
    val current: SeriesItem,
    internal val content: @Composable (Boolean) -> Unit,
) {
    val generation: Int get() = viewer.departures

    val overlayShows: Boolean get() = viewer.phase != ViewerPhase.Closed

    val inCard: Boolean get() = viewer.place != null

    val showing: Boolean get() = viewer.showing

    val drawn: Boolean get() = viewer.tile.pictureDrawnOf != null

    @Composable
    internal fun Registered() = OpensFullScreen(opening)

    @Composable
    internal fun Paged(neighbours: Boolean = true) {
        if (viewer.phase == ViewerPhase.Closed) SeriesPager(opening, viewer.pager, cropped = true, shownId = { current.id }, neighbours = neighbours)
        Box(Modifier.fillMaxSize().onPage(viewer.pager, opening, current.id) { viewer.fullscreen }) {
            val aspect = when (val item = current) {
                is SeriesItem.Reel -> item.post.aspect(rememberClipStill(item.post, item.file, opening.stillSide()))
                is SeriesItem.Shot -> item.aspect()
            }
            OriginMedia(current.id, aspect, current.file, (current as? SeriesItem.Shot)?.file, content)
        }
    }

    val slot: MediaSlot get() = viewer.tileSlot

    fun close() = opening.toggle()
}

@Composable
fun MediaViewing.Registers() {
    CompositionLocalProvider(LocalTileOpening provides opening) { Registered() }
}

// The shown thumb of a pill: the viewer's media flies out of it and lands on it, so its box is the tile side.
@Composable
fun MediaViewing.ThumbPicture(place: String, modifier: Modifier = Modifier) {
    if (place != current.id) return
    CompositionLocalProvider(LocalTileOpening provides opening) {
        Box(modifier.fillMaxSize()) { Paged(neighbours = false) }
    }
}

@Suppress("ktlint:compose:modifier-missing-check", "LongParameterList")
@Composable
fun rememberMediaViewing(
    series: TileSeries,
    opened: String,
    size: DpSize,
    onDismiss: () -> Unit,
    onFullscreen: (Boolean) -> Unit = {},
    onClosing: (SeriesItem) -> Unit = {},
): MediaViewing? {
    val screen = LocalMediaScreen.current ?: return null
    val items = series.items
    val start = items.indexOfFirst { it.id == opened }.coerceAtLeast(0)
    val segments = series.segments
    val latestOnFullscreen by rememberUpdatedState(onFullscreen)
    val close by rememberUpdatedState(onDismiss)
    val closing by rememberUpdatedState(onClosing)
    val latestItems by rememberUpdatedState(items)
    val latestSettle by rememberUpdatedState(series.onOpened)
    val viewer = rememberSeriesViewer(opened, start, { ViewerPhase.Closed }, series.place) { latestItems }
    val pagedId by remember(viewer) { derivedStateOf(structuralEqualityPolicy()) { viewer.shown?.id } }
    val landedId by remember(viewer) { derivedStateOf(structuralEqualityPolicy()) { viewer.landed?.id } }
    val current = currentItem(viewer, items, pagedId, opened) ?: items[start]
    val neighbour = remember(viewer) { NeighbourClip() }
    DisposableEffect(neighbour) { onDispose { neighbour.release() } }
    neighbour.player?.let { key(it) { PreparedClip(it) } }
    val ambient = cardAmbient()
    LaunchedEffect(neighbour) {
        snapshotFlow { viewer.coming to viewer.landed?.id }.collect { (coming, landedId) ->
            val file = (coming as? SeriesItem.Reel)?.file
            if (coming != null && file != null && coming.id != landedId) {
                neighbour.prepare(coming.id, file)
            } else {
                neighbour.id?.let { if (abs(viewer.pageOf(it) - viewer.at) > 1) neighbour.release() }
            }
        }
    }
    val playback = viewer.playbacks.getOrPut(current.id) {
        val id = current.id
        val media = ambient.media.store.open(id, current.file)
        if (id != opened && media.length == Duration.ZERO && media.phase is ClipPhase.Playing) {
            val latest = ambient.latestOf(current)
            latest?.let { media.position = it }
        }
        seriesPlayback(id, media) { viewer }
    }.also { it.seekable = ClipVideoSeeks && current is SeriesItem.Reel && current.file != null }
    DisposableEffect(viewer) { onDispose { viewer.playbacks.values.forEach { it.closing() } } }
    val opening = remember(viewer, items, playback, segments, series.onShare, series.ownActions) {
        TileOpening(
            size,
            series = playback,
            segments = segments,
            items = items,
            viewer = viewer,
            landsWithDots = false,
            share = series.onShare,
            ownActions = series.ownActions,
            toggle = { playback.fullscreen = false },
        )
    }
    SideEffect {
        viewer.tile.owner = series.owner
    }
    if (current is SeriesItem.Reel) playback.ClaimClipAudio(ambient.audio, ambient.media.muted)
    LaunchedEffect(playback) { viewer.restartsOnReturn(playback, current.file, ambient.media.store.players) }
    val clip: @Composable (SeriesItem.Reel, String) -> Unit = { shown, file ->
        var side by remember { mutableIntStateOf(0) }
        LaunchedEffect(file) { playback.hasSound = clipHasSound(file, ambient.decoder) }
        val still = rememberClipStill(shown.post, file, side)
        Box(Modifier.fillMaxSize().onSizeChanged { side = maxOf(it.width, it.height) }) {
            if (still != null && !ClipVideoCovers) Image(still, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (playback.keptEnded || landedId != shown.id) {
                FileFrameBox(file, still, Modifier.fillMaxSize())
                return@Box
            }
            key(shown.id, playback.restarts) {
                val run = remember { Snapshot.withoutReadObservation { playback.restarts } }
                val startAt = remember { Snapshot.withoutReadObservation { playback.position } }
                val onLoop = run == 0
                val player = remember { neighbour.take(shown.id, file) ?: Leases.player(file) }
                DisposableEffect(player) { onDispose { player.release() } }
                player(
                    ClipPlayback(
                        onEnded = {
                            if (playback.restarts == run) {
                                playback.position = playback.length
                                playback.finish()
                            }
                        },
                        onFailed = playback::fail,
                        onProgress = { at, total ->
                            playback.length = total
                            if (playback.seek == null && playback.restarts == run) {
                                playback.position = at
                            }
                        },
                        pausedAt = playback.pausedAt, startAt = startAt, cover = still,
                        seek = playback.seekRequest, onSeeked = playback::reached,
                        startsOnLoop = onLoop,
                    ),
                    Modifier.fillMaxSize(),
                )
            }
        }
    }
    val content: @Composable (Boolean) -> Unit = { target ->
        when (val shown = current) {
            is SeriesItem.Shot -> {
                val copy = remember(shown.id) { ShotCopy(viewer, shown.id, waited = shown.file == null) }
                shown.file?.let { Picture(it, onError = {}, copy.modifier(target, it), fadeAfterBlank = copy.waited, onArrive = copy.arrival(it)) }
            }
            is SeriesItem.Reel -> shown.file?.let { file ->
                if (target) {
                    Box(Modifier.fillMaxSize().reportsOverlayDraw(viewer, shown.id)) { MovedClip(viewer, shown.id) { clip(shown, file) } }
                }
            }
        }
    }
    val latestCurrent by rememberUpdatedState(current)
    LaunchedEffect(viewer) {
        viewer.showFullScreen(true)
        snapshotFlow { viewer.phase }.first { it is ViewerPhase.Closing }
        closing(latestCurrent)
        snapshotFlow { viewer.phase }.first { it == ViewerPhase.Closed }
        close()
    }
    LaunchedEffect(viewer) { viewer.followPages(playsOnClosed = false) }
    LaunchedEffect(landedId) { latestItems.firstOrNull { it.id == landedId }?.let { latestSettle(it) } }
    LaunchedEffect(viewer) { snapshotFlow { viewer.showing }.collect { latestOnFullscreen(it) } }
    return MediaViewing(viewer, opening, current, content)
}

// Also a diagnostic for feedback reports: the shown item may move only while the viewer is at rest open, where a swipe moves it.
@Composable
private fun currentItem(viewer: MediaViewerState, items: List<SeriesItem>, pagedId: String?, opened: String): SeriesItem? {
    val item = items.firstOrNull { it.id == pagedId } ?: return null
    val current = item.id
    val logWarn = LocalLogWarn.current
    val watch = remember(viewer) { FlightSwapWatch(opened) }
    SideEffect {
        val phase = viewer.phase
        if (phase.settledOnScreen) watch.expected = current
        if (phase !is ViewerPhase.Opening && phase !is ViewerPhase.Closing) return@SideEffect
        val shown = listOfNotNull(current, viewer.media?.itemId).firstOrNull { it != watch.expected } ?: return@SideEffect
        val flight = if (phase is ViewerPhase.Closing) "closing" else "opening"
        if (!watch.reported.add(flight to shown)) return@SideEffect
        logWarn(
            "viewer_flight_other_item",
            arrayOf(
                "tapped" to watch.tapped,
                "expected" to watch.expected,
                "shown" to shown,
                "items" to items.joinToString(" ") { it.id },
                "files" to items.joinToString(" ") { (it.file != null).toString() },
                "page" to viewer.pager.targetPage,
                "phase" to flight,
            ),
            null,
        )
    }
    return item
}

private class FlightSwapWatch(val tapped: String) {
    var expected = tapped
    val reported = mutableSetOf<Pair<String, String>>()
}

// One composed copy of a shot: its draw counts only with the file it has loaded in it.
private class ShotCopy(private val viewer: MediaViewerState, private val itemId: String, val waited: Boolean) {
    private var loaded by mutableStateOf<String?>(null)

    fun arrival(file: String): () -> Unit = { loaded = file }

    fun modifier(target: Boolean, file: String): Modifier {
        val filled = Modifier.fillMaxSize()
        return if (target) filled.reportsOverlayDraw(viewer, itemId) { loaded == file } else filled
    }
}

// The tile's own copy is a target only while the viewer is closed, so a target drawn by an open viewer is the overlay's.
private fun Modifier.reportsOverlayDraw(viewer: MediaViewerState, itemId: String, ready: () -> Boolean = { true }) = drawWithContent {
    drawContent()
    if (viewer.phase != ViewerPhase.Closed && ready()) viewer.tile.pictureDrawnOf = itemId
}

// The zoomed media spans the window's width between the header and the bottom block, both of which stay on black.
internal fun LayoutCoordinates.zoomRoom(density: Density, below: Dp): Rect {
    val window = findRootCoordinates()
    val space = parentLayoutCoordinates ?: return Rect(Offset.Zero, size.toSize())
    val top = localPositionOf(space, Offset.Zero).y
    val bottom = localPositionOf(space, Offset(0f, space.size.height.toFloat())).y + with(density) { below.toPx() }
    return Rect(localPositionOf(window, Offset.Zero).x, top, localPositionOf(window, Offset(window.size.width.toFloat(), 0f)).x, bottom)
}

internal fun Modifier.mediaZoom(viewer: MediaViewerState): Modifier = graphicsLayer {
    val zoom = viewer.zoom.pose
    scaleX = zoom.scale
    scaleY = zoom.scale
    translationX = zoom.offset.x
    translationY = zoom.offset.y
}
