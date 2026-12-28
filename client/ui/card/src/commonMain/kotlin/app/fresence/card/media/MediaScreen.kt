
package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.toSize
import app.fresence.card.media.unfold.CardMediaPlace
import app.fresence.card.sky.at
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.LocalTileOpening
import app.fresence.card.tile.RuleVerdicts
import app.fresence.card.tile.StageActions
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.placed
import app.fresence.card.tile.providesWithMedia
import app.fresence.media.ViewerPhase
import app.fresence.uikit.FrameAction
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.MotionProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow

@Stable
class MediaScreen internal constructor(internal val scope: CoroutineScope) {
    private val registered = mutableStateListOf<MediaViewerState>()
    private val tileless = mutableStateListOf<MediaViewerState>()

    // A viewer whose tile left stays on the screen while it flies back and leaves it on landing.
    val opened: List<MediaViewerState> get() = registered.filter { it !in tileless || it.phase.fullScreen }

    internal fun register(viewer: MediaViewerState) {
        val landed = tileless.filter { !it.phase.fullScreen }
        registered -= landed.toSet()
        landed.forEach { it.place?.leave(it) }
        tileless -= (landed + viewer).toSet()
        if (viewer !in registered) registered += viewer
        if (viewer.fullscreen) viewer.place?.viewer = viewer
    }

    internal fun unregister(viewer: MediaViewerState, site: TileSite = viewer.tile) {
        if (viewer.path != null) {
            site.left()
            if (viewer.friends.any { it.viewed?.hosted == true }) return
            if (viewer.phase.fullScreen) tileless += viewer else registered -= viewer
            return
        }
        viewer.depart(
            gone = {
                registered -= viewer
                viewer.place?.leave(viewer)
            },
            fliesBack = { tileless += viewer },
        )
        if (viewer.viewed?.hosted == true) viewer.closePlaybacks()
    }

    val popup = StagePopup()

    internal var framed = false
    internal var chromeStays: () -> Boolean = { false }
    internal var pageGap = 0f

    internal val pageWidth: Float get() = window.width + pageGap

    internal fun takesInput(viewer: MediaViewerState): Boolean = viewer.showing && shown === viewer

    val betweenFriends: Float? get() = shown?.friendAt?.takeIf { it % 1f != 0f }

    internal val position = FriendPosition { overlays.lastOrNull() }

    internal fun pathFor(viewed: ViewedSeries, place: CardMediaPlace?): Boolean = place == null && !framed && viewed.series.friend != null

    internal fun viewerOf(viewed: ViewedSeries, restSlop: Float, place: CardMediaPlace? = null, initial: ViewerPhase = ViewerPhase.Closed): MediaViewerState {
        val path = viewed.series.friend?.takeIf { pathFor(viewed, place) }?.path(viewed)
        val items = path?.let { { it.items } } ?: { viewed.series.items }
        val page = items().indexOfFirst { it.id == viewed.opened }.coerceAtLeast(0)
        val viewer = MediaViewerState(page, initial, scope, items, restSlop, this, place, path)
        if (path == null) {
            viewer.tile.viewed = viewed
            viewer.tile.owner = viewed.series.owner
        }
        return viewer
    }

    internal val backdrops = mutableStateListOf<() -> Float>()

    val covers: Boolean by derivedStateOf { backdrops.any { alpha -> alpha() >= 1f } }

    internal val ruleVerdicts = RuleVerdicts()
    internal var keys: StageActions? = null
    internal var laid: LayoutCoordinates? = null
    internal val focusLost = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val carded: MediaViewerState? get() = shown?.takeIf { it.place != null && it.showing }
    val unfolded: Boolean get() = carded != null

    internal var window by mutableStateOf(Size.Zero)
    internal val motion = object : MotionProgress {
        override val value get() = shown?.flight?.p ?: 0f
        override val target get() = if (shown?.showing == true) 1f else 0f
        override val drawn get() = drawnFlight
    }
    internal var drawnFlight: Rect? = null
    val flying get() = shown?.flownOnScreen == true

    val shown: MediaViewerState?
        get() = opened.firstOrNull { it.showing } ?: opened.firstOrNull { it.fullscreen } ?: opened.lastOrNull { it.flyingBack }

    internal val overlays: List<MediaViewerState>
        get() {
            val front = shown
            return (opened.filter { it !== front && (it.fullscreen || it.flyingBack) } + listOfNotNull(front)).filter { it.place == null }
        }

    private val clipSlots = HashMap<Pair<MediaViewerState, Any>, @Composable (@Composable () -> Unit) -> Unit>()

    internal fun clipSlot(viewer: MediaViewerState, identity: Any): @Composable (@Composable () -> Unit) -> Unit = clipSlots.getOrPut(viewer to identity) {
        movableContentOf<@Composable () -> Unit> { it() }
    }

    internal fun dropClipSlot(viewer: MediaViewerState) {
        clipSlots.keys.removeAll { it.first === viewer }
    }

    internal fun closeOthers(viewer: MediaViewerState) = opened.filter { it !== viewer && it.phase.showing }.forEach { it.leaveForAnother() }

    internal fun overlaid(viewer: MediaViewerState): Boolean = viewer.phase.fullScreen
}

internal class LiftedChrome(val layer: GraphicsLayer) {
    var placed: LayoutCoordinates? = null
}

@Composable
internal fun Modifier.overLanding(viewer: MediaViewerState?): Modifier {
    val screen = LocalMediaScreen.current
    if (screen == null || viewer == null) return this
    val layer = rememberGraphicsLayer()
    val chrome = remember(viewer, layer) { LiftedChrome(layer) }
    DisposableEffect(viewer, chrome) {
        viewer.lifted += chrome
        onDispose { viewer.lifted -= chrome }
    }
    val overlaid = screen.overlaid(viewer)
    return onPlaced { chrome.placed = it }.drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        if (!overlaid) {
            layer.alpha = 1f
            drawLayer(layer)
        }
    }
}

internal fun DrawScope.drawLifted(viewer: MediaViewerState, over: LayoutCoordinates) {
    val alpha = nearTile(viewer.flight.p)
    if (alpha <= 0f) return
    viewer.lifted.forEach { chrome ->
        val at = chrome.placed?.takeIf { it.isAttached && !chrome.layer.isReleased } ?: return@forEach
        chrome.layer.alpha = alpha
        val offset = over.localPositionOf(at, Offset.Zero)
        translate(offset.x, offset.y) { drawLayer(chrome.layer) }
    }
}

@Composable
fun MediaScreenLayout(modifier: Modifier = Modifier, chromeStays: () -> Boolean = { false }, content: @Composable () -> Unit) {
    val screen = rememberMediaScreen()
    screen.framed = windowHoldsLightbox()
    screen.chromeStays = chromeStays
    screen.pageGap = with(LocalDensity.current) { ViewerPageGap.toPx() }
    Box(modifier.onSizeChanged { screen.window = it.toSize() }.cardViewerInput(screen)) {
        MarkFrames(FrameAction.MEDIA_FLIGHT, screen.motion) { screen.flying }
        MarkFrames(FrameAction.POST_SWIPE) { screen.shown?.paging == true }
        CompositionLocalProvider(LocalMediaScreen provides screen, *LocalCardAmbient providesWithMedia cardAmbient()) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (screen.covers) 0f else 1f }) { content() }
            ViewerSessions(screen)
            MediaScreenHost(screen)
            CardViewerKeys(screen)
        }
    }
}

// The view of this item only: the overlay composes it under the item's key, and a view that follows the tile to the next item
// would draw that item at the page of this one for the frame before the overlay recomposes.
internal class ScreenMedia(val itemId: String, val aspect: Float?, val picture: String?, view: @Composable (target: Boolean) -> Unit) {
    var view by mutableStateOf(view)
}

@Composable
internal fun OpensFullScreen(opening: TileOpening) {
    val screen = LocalMediaScreen.current ?: return
    val viewer = opening.viewer ?: return
    if (opening.series == null) return
    val site = remember(viewer) { Snapshot.withoutReadObservation { viewer.siteWith(opening.series.id) } }
    SideEffect { if (viewer.path == null || site.viewed?.inGrid == true) site.opening = opening }
    DisposableEffect(screen, viewer) {
        screen.register(viewer)
        onDispose { screen.unregister(viewer, site) }
    }
    DisposableEffect(screen, viewer) { onDispose { screen.dropClipSlot(viewer) } }
}

// The clip's player view is one composition that moves between the tile and the overlay, the two sites that show it in turn;
// a view torn down and built again drops out of the frame it changes hosts in.
@Composable
internal fun MovedClip(viewer: MediaViewerState?, identity: Any, content: @Composable () -> Unit) {
    val screen = LocalMediaScreen.current
    if (screen == null || viewer == null) content() else screen.clipSlot(viewer, identity)(content)
}

// The tile is only the flight's origin: it publishes where it sits and hides while the overlay draws its media.
@Composable
@Suppress("ktlint:compose:content-slot-reused")
internal fun OriginMedia(itemId: String, aspect: Float?, file: String? = null, picture: String? = null, view: @Composable (target: Boolean) -> Unit) {
    val opening = LocalTileOpening.current
    val screen = LocalMediaScreen.current
    val viewer = opening?.viewer
    if (opening?.series == null || screen == null || viewer == null) return view(true)
    val drawn = LocalDrawnAlpha.current
    val site = remember(viewer) { Snapshot.withoutReadObservation { viewer.siteWith(itemId) } }
    SideEffect { site.alpha = drawn }
    val media = remember(viewer, itemId, aspect, file, picture) { ScreenMedia(itemId, aspect, picture, view) }
    media.view = view
    // Set while composing: the screen hosts the view under the media's item, and a media set after the frame would have it
    // compose the next item's clip player under the item before, then throw that player away.
    if (viewer.viewed == null || viewer.phase == ViewerPhase.Closed) viewer.media = media
    DisposableEffect(media) { onDispose { if (viewer.media === media && !viewer.fullscreen) viewer.media = null } }
    val closed = viewer.phase == ViewerPhase.Closed
    Box(
        Modifier.fillMaxSize()
            .onPlaced { site.placedAt(it) }
            .graphicsLayer { alpha = if (closed) 1f else 0f },
    ) {
        view(closed)
    }
}

@Composable
internal fun BoxScope.TileStage(opening: TileOpening) {
    val playback = opening.series ?: return
    val viewer = opening.viewer
    if (LocalMediaScreen.current == null || viewer == null) {
        if (!playback.fullscreen) Box(Modifier.matchParentSize()) { MediaStage(opening, fullscreen = false) }
        return
    }
    if (viewer.phase == ViewerPhase.Closed) Box(Modifier.matchParentSize()) { MediaStage(opening, fullscreen = false) }
}
