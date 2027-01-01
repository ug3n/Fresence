package app.fresence.card.media

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.DpSize
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.ClaimClipAudio
import app.fresence.card.tile.Picture
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.aspect
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.clipHasSound
import app.fresence.card.tile.clipPreview
import app.fresence.card.tile.rememberClipStill
import app.fresence.card.tile.seriesPlayback
import app.fresence.card.tile.stillSide
import app.fresence.media.ClipPlayback
import app.fresence.media.ClipVideoCovers
import app.fresence.media.ClipVideoSeeks
import app.fresence.media.FileFrameBox
import app.fresence.media.Leases
import app.fresence.media.LocalLogWarn
import app.fresence.media.MediaPlayers
import app.fresence.media.PreparedClip
import app.fresence.media.ViewerPhase
import app.fresence.uikit.snapshot.snapshotFlow
import kotlin.math.abs

@Stable
internal class ViewedSeries(series: TileSeries, val opened: String, size: DpSize?) {
    var series by mutableStateOf(series)
        private set
    var size by mutableStateOf(size)
        private set
    var hosted by mutableStateOf(false)
        private set
    var inGrid by mutableStateOf(false)
        private set

    fun unhosted() {
        hosted = false
        inGrid = false
    }

    fun hostedWith(series: TileSeries, size: DpSize) {
        this.series = series
        this.size = size
        hosted = true
    }

    fun hostedInGrid(series: TileSeries) {
        this.series = series
        hosted = true
        inGrid = true
    }

    fun follow(friend: FriendPosts) {
        if (!hosted && friend.series.items.isNotEmpty()) series = friend.series
    }
}

internal fun TileSeries.itemAt(id: String?, opened: String): SeriesItem =
    items.firstOrNull { it.id == id } ?: items.firstOrNull { it.id == opened } ?: items.first()

internal fun MediaViewerState.viewedItem(id: String): SeriesItem? = viewed?.series?.items?.firstOrNull { it.id == id }

@Composable
internal fun ViewerSessions(screen: MediaScreen) {
    screen.opened.forEach { viewer ->
        if (viewer.viewed != null) key(viewer) { ViewerSession(screen, viewer) }
    }
}

@Composable
private fun ViewerSession(screen: MediaScreen, viewer: MediaViewerState) {
    viewer.path?.let { path -> LaunchedEffect(viewer) { path.follows(viewer) } }
    val site by remember(viewer) { derivedStateOf { viewer.tile } }
    val near by remember(viewer) {
        derivedStateOf { viewer.friends.filter { it === viewer.tile || viewer.chrome.has(it, FriendPart.POST) || abs(viewer.away(it) ?: 1f) < 1f } }
    }
    val openings = near.map { key(it) { composesOpening(viewer, it, inFront = it === site) } }
    val (current, playback, opening) = openings.getOrNull(near.indexOf(site)) ?: return
    // Derived like the page read below: the composer drops a plain read's invalidation, written earlier in the same pass,
    // when a derived state of the same scope depends on the same value and has not changed.
    val series by remember(site) { derivedStateOf { site.viewed?.series } }
    ReportsSwapInFlight(viewer, series?.items.orEmpty(), current.id, site.viewed?.opened.orEmpty())
    PublishesMedia(viewer, current, opening)
    PreparesNeighbour(viewer)
    FollowsPages(viewer, current, playback, cardAmbient())
    DisposableEffect(screen, viewer) {
        onDispose {
            screen.dropClipSlot(viewer)
            if (viewer.path != null || viewer.viewed?.hosted != true) viewer.closePlaybacks()
        }
    }
}

private data class SiteOpening(val current: SeriesItem, val playback: SeriesPlayback, val opening: TileOpening)

@Composable
private fun composesOpening(viewer: MediaViewerState, site: TileSite, inFront: Boolean): SiteOpening? {
    val viewed = site.viewed ?: return null
    val series by remember(viewed) { derivedStateOf { viewed.series } }
    val shown by remember(viewer, site) { derivedStateOf { viewer.shownIn(site) } }
    val current = shown ?: return null
    val playback = viewer.shownPlayback(current, cardAmbient(), inFront)
    val opening = remember(viewer, viewed.size, series.items, playback, series.segments, series.onShare, series.ownActions) {
        viewer.openingOf(viewed, playback)
    }
    if (!viewed.inGrid) site.opening = opening
    return SiteOpening(current, playback, opening)
}

// The tile publishes its media while the viewer is closed, so the first frame of a flight and the frame it lands in have it.
@Composable
private fun PublishesMedia(viewer: MediaViewerState, current: SeriesItem, opening: TileOpening) {
    val aspect = current.shownAspect(opening)
    val view: @Composable (Boolean) -> Unit = { target -> SeriesMedia(viewer, current, target) }
    val picture = (current as? SeriesItem.Shot)?.file
    val media = remember(viewer, current.id, aspect, current.file, picture) { ScreenMedia(current.id, aspect, picture, view) }
    media.view = view
    if (viewer.phase != ViewerPhase.Closed) viewer.media = media
}

@Composable
internal fun SeriesItem.shownAspect(opening: TileOpening): Float? = when (this) {
    is SeriesItem.Reel -> post.aspect(rememberClipStill(post, file, opening.stillSide()))
    is SeriesItem.Shot -> aspect()
}

@Composable
private fun PreparesNeighbour(viewer: MediaViewerState) {
    val neighbour = viewer.neighbour
    DisposableEffect(neighbour) { onDispose { neighbour.release() } }
    neighbour.player?.let { key(it) { PreparedClip(it) } }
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
}

@Composable
private fun FollowsPages(viewer: MediaViewerState, current: SeriesItem, playback: SeriesPlayback, ambient: CardAmbient) {
    val landedId by remember(viewer) { derivedStateOf(structuralEqualityPolicy()) { viewer.landed?.id } }
    if (current is SeriesItem.Reel) playback.ClaimClipAudio(ambient.audio, ambient.media.muted)
    LaunchedEffect(playback) { viewer.restartsOnReturn(playback, current.file, ambient.media.store.players) }
    LaunchedEffect(viewer) { viewer.followPages(playsOnClosed = false) }
    LaunchedEffect(landedId) {
        val series = viewer.siteWith(landedId).viewed?.series ?: return@LaunchedEffect
        series.items.firstOrNull { it.id == landedId }?.let(series.onOpened)
    }
}

internal fun MediaViewerState.playbackOf(item: SeriesItem, ambient: CardAmbient): SeriesPlayback = playbacks.getOrPut(item.id) {
    seriesPlayback(item.id, ambient.media.store.open(item.id, item.file)) { this }
}.also { it.holds(item, ambient.media.store.players) }

internal fun SeriesPlayback.holds(item: SeriesItem, players: MediaPlayers) {
    val file = (item as? SeriesItem.Reel)?.file
    if (file != null) media.follows(players, file)
    seekable = ClipVideoSeeks && file != null
}

// A clip that ran to its end away from its playback opens from its start, before the viewer's player takes the file.
@Composable
internal fun MediaViewerState.shownPlayback(item: SeriesItem, ambient: CardAmbient, inFront: Boolean = true): SeriesPlayback {
    val playback = playbackOf(item, ambient)
    return remember(playback, inFront) {
        val players = ambient.media.store.players
        val file = (item as? SeriesItem.Reel)?.file
        if (inFront && file != null && !playback.ended && players[file]?.ended == true) players.rewindEnded(file)
        playback
    }
}

internal fun MediaViewerState.closePlaybacks() = playbacks.values.forEach { it.closing() }

internal fun MediaViewerState.openingOf(viewed: ViewedSeries, playback: SeriesPlayback): TileOpening = TileOpening(
    viewed.size,
    series = playback,
    segments = viewed.series.segments,
    items = viewed.series.items,
    viewer = this,
    landsWithDots = false,
    share = viewed.series.onShare,
    ownActions = viewed.series.ownActions,
    toggle = { playback.fullscreen = false },
)

@Composable
internal fun SeriesMedia(viewer: MediaViewerState, item: SeriesItem, target: Boolean) {
    when (item) {
        is SeriesItem.Shot -> {
            val copy = remember(item.id) { ShotCopy(viewer, item.id, waited = item.file == null) }
            val blur = if (copy.waited) remember(item.photo.thumbhash) { clipPreview(item.photo.thumbhash) } else null
            Box(Modifier.fillMaxSize()) {
                if (blur != null && !copy.arrived(item.file)) Image(blur, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                item.file?.let { Picture(it, onError = {}, copy.modifier(target, it), fadeAfterBlank = copy.waited, onArrive = copy.arrival(it)) }
            }
        }
        is SeriesItem.Reel -> item.file?.let { file ->
            // Movable content handed between the overlay and a grid tile's subcomposition breaks the slot table, so there the closed clip is the tile's own.
            val moved = viewer.takeUnless { it.phase == ViewerPhase.Closed && it.siteWith(item.id).viewed?.inGrid == true }
            if (target) {
                Box(Modifier.fillMaxSize().reportsOverlayDraw(viewer, item.id)) { MovedClip(moved, item.id) { SeriesClip(viewer, item, file) } }
            }
        }
    }
}

@Composable
private fun SeriesClip(viewer: MediaViewerState, shown: SeriesItem.Reel, file: String) {
    val playback = viewer.playbacks[shown.id] ?: return
    val decoder = cardAmbient().decoder
    val landedId by remember(viewer) { derivedStateOf(structuralEqualityPolicy()) { viewer.landed?.id } }
    var side by remember { mutableIntStateOf(0) }
    LaunchedEffect(file) { playback.hasSound = clipHasSound(file, decoder) }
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
            val player = remember { viewer.neighbour.take(shown.id, file) ?: Leases.player(file) }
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
                        if (playback.seek == null && playback.restarts == run) playback.position = at
                    },
                    pausedAt = playback.pausedAt,
                    startAt = startAt,
                    cover = still,
                    seek = playback.seekRequest,
                    onSeeked = playback::reached,
                    startsOnLoop = run == 0,
                ),
                Modifier.fillMaxSize(),
            )
        }
    }
}

// Also a diagnostic for feedback reports: the shown item may move only while the viewer is at rest open, where a swipe moves it.
@Composable
private fun ReportsSwapInFlight(viewer: MediaViewerState, items: List<SeriesItem>, current: String, opened: String) {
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
}

private class FlightSwapWatch(val tapped: String) {
    var expected = tapped
    val reported = mutableSetOf<Pair<String, String>>()
}

// One composed copy of a shot: its draw counts only with the file it has loaded in it.
private class ShotCopy(private val viewer: MediaViewerState, private val itemId: String, val waited: Boolean) {
    private var loaded by mutableStateOf<String?>(null)

    fun arrival(file: String): () -> Unit = { loaded = file }

    fun arrived(file: String?): Boolean = file != null && loaded == file

    fun modifier(target: Boolean, file: String): Modifier {
        val filled = Modifier.fillMaxSize()
        return if (target) filled.reportsOverlayDraw(viewer, itemId) { loaded == file } else filled
    }
}

// The tile's own copy is a target only while the viewer is closed, so a target drawn by an open viewer is the overlay's.
private fun Modifier.reportsOverlayDraw(viewer: MediaViewerState, itemId: String, ready: () -> Boolean = { true }) = drawWithContent {
    drawContent()
    if (viewer.phase != ViewerPhase.Closed && ready()) viewer.siteWith(itemId).pictureDrawnOf = itemId
}
