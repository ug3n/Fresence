package app.fresence.card.media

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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import app.fresence.card.tile.LocalTileOpening
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.cardAmbient
import app.fresence.media.MediaSlot
import app.fresence.media.ViewerPhase
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.flow.first

// The tile side of one open viewer: the thumb of the shown post, for a pill or an own post.
// drawn is the edge a thumb hides its own picture on: the viewer has drawn the media, not only started to open.
@Stable
class MediaViewing internal constructor(
    internal val viewer: MediaViewerState,
    private val site: TileSite,
    internal val opening: TileOpening,
    val current: SeriesItem,
) {
    val generation: Int get() = viewer.departures

    val overlayShows: Boolean get() = viewer.phase != ViewerPhase.Closed

    val inCard: Boolean get() = viewer.place != null

    val showing: Boolean get() = viewer.showing

    val drawn: Boolean get() = site.pictureDrawnOf != null

    @Composable
    internal fun Registered() {
        val screen = LocalMediaScreen.current ?: return
        DisposableEffect(screen, viewer) {
            screen.register(viewer)
            onDispose { screen.unregister(viewer, site) }
        }
    }

    @Composable
    internal fun Paged(neighbours: Boolean = true) {
        if (viewer.phase == ViewerPhase.Closed) SeriesPager(opening, viewer.pager, cropped = true, shownId = { current.id }, neighbours = neighbours)
        SeriesOrigin(viewer, opening, current)
    }

    val slot: MediaSlot get() = site.slot

    fun close() = opening.toggle()

    fun postsGone() {
        if (viewer.path == null) close()
    }
}

@Composable
internal fun SeriesOrigin(viewer: MediaViewerState, opening: TileOpening, item: SeriesItem) {
    Box(Modifier.fillMaxSize().onPage(viewer.pager, opening, item.id) { viewer.fullscreen }) {
        OriginMedia(item.id, item.shownAspect(opening), item.file, (item as? SeriesItem.Shot)?.file) { target -> SeriesMedia(viewer, item, target) }
    }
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

@Suppress("LongParameterList")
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
    val restSlop = with(LocalDensity.current) { PageRestSlop.toPx() }
    val viewer = remember(opened) {
        Snapshot.withoutReadObservation {
            series.friend?.viewer ?: screen.viewerOf(ViewedSeries(series, opened, size), restSlop, series.place)
        }
    }
    val site = remember(viewer) { Snapshot.withoutReadObservation { viewer.siteOf(series.friend) } }
    val viewed = site.viewed ?: return null
    viewed.hostedWith(series, size)
    SideEffect {
        site.owner = series.owner
        viewer.offeredPlace = series.place
    }
    val pagedId by remember(viewer) { derivedStateOf(structuralEqualityPolicy()) { viewer.shownIn(site)?.id } }
    val current = series.itemAt(pagedId, viewed.opened)
    val playback = viewer.playbackOf(current, viewed.opened, cardAmbient())
    val opening = remember(viewer) {
        Snapshot.withoutReadObservation { site.opening ?: viewer.openingOf(viewed, playback).also { site.opening = it } }
    }
    val latestOnFullscreen by rememberUpdatedState(onFullscreen)
    val close by rememberUpdatedState(onDismiss)
    val closing by rememberUpdatedState(onClosing)
    val latestCurrent by rememberUpdatedState(current)
    LaunchedEffect(viewer) {
        if (viewer.phase == ViewerPhase.Closed) viewer.showFullScreen(true)
        snapshotFlow { viewer.phase is ViewerPhase.Closing || viewer.phase == ViewerPhase.Closed || viewer.hasLeft(site) }.first { it }
        closing(latestCurrent)
        snapshotFlow { viewer.phase == ViewerPhase.Closed || viewer.hasLeft(site) }.first { it }
        close()
    }
    LaunchedEffect(viewer) { snapshotFlow { viewer.showing }.collect { latestOnFullscreen(it) } }
    return remember(viewer, site, opening, current) { MediaViewing(viewer, site, opening, current) }
}

internal fun LayoutCoordinates.windowRoom(): Rect {
    val window = findRootCoordinates()
    return Rect(localPositionOf(window, Offset.Zero), localPositionOf(window, Offset(window.size.width.toFloat(), window.size.height.toFloat())))
}

internal fun Modifier.mediaZoom(viewer: MediaViewerState): Modifier = graphicsLayer {
    val zoom = viewer.zoom.pose
    val scale = if (viewer.flying) zoom.scale else zoom.scale * viewer.pulledScale
    scaleX = scale
    scaleY = scale
    translationX = zoom.offset.x
    translationY = zoom.offset.y
}
