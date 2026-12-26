
package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.fresence.card.sky.at
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.on
import app.fresence.media.MediaSlot
import app.fresence.media.MediaZoom
import app.fresence.media.SlotShape
import app.fresence.media.ViewerEvent
import app.fresence.media.ViewerPhase
import app.fresence.media.on
import app.fresence.media.playingLoop
import app.fresence.uikit.theme.Flight
import app.fresence.uikit.theme.FlightOrigin
import app.fresence.uikit.theme.FlightStage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.Duration

// One PagerState drives one composed pager: the tile's while the viewer is closed, the overlay's from the open tap to the close landing.
@Stable
class MediaViewerState internal constructor(
    page: Int,
    initial: ViewerPhase,
    private val scope: CoroutineScope,
    internal val items: () -> List<SeriesItem>,
    private val restSlop: Float,
    private val host: MediaScreen?,
) {
    internal var opening by mutableStateOf<TileOpening?>(null)
    internal var media by mutableStateOf<ScreenMedia?>(null)
    val zoom = MediaZoom(scope)
    internal val playbacks = mutableMapOf<String, SeriesPlayback>()
    internal var screenFrame by mutableStateOf(Size.Zero)
    internal var tileFrame = Size.Zero
    internal val tileSlot = MediaSlot()
    internal val screenSlot = MediaSlot()
    internal var tilePlaced: LayoutCoordinates? = null
    internal var tileInset = 0.dp
    internal var tileAlpha: () -> Float = { 1f }
    internal var pictureDrawnOf by mutableStateOf<String?>(null)
    internal val lifted = mutableStateListOf<LiftedChrome>()
    internal var owner: PostRingEntry? = null
    val flight = Flight(scope, ScreenSpring, ScreenCloseSpring, if (initial.fullScreen) 1f else 0f, pulls = SlideSpring)
    private var tileRect: Rect? = null
    internal val origin = FlightOrigin {
        val tile = tilePlaced ?: return@FlightOrigin null
        if (tile.isAttached) tileRect = Rect(tile.positionInRoot(), tile.size.toSize())
        tileRect
    }

    // Coordinates before the zoom layer keep input and the transform in the same local space.
    internal var zoomCoordinates by mutableStateOf<LayoutCoordinates?>(null)
    internal val count: Int get() = items().size

    // A pager measured inside a LookaheadScope (the post detail's shared transition) marks its state for good, and a
    // marked state takes layoutInfo only from lookahead passes, which the full-screen pager never runs. So each open
    // hands the page to a fresh state, one the tile's lookahead never measured.
    var pager by mutableStateOf(PagerState(page) { count })
        private set
    private var zoomingOut: Job? = null

    internal val fullscreen: Boolean get() = phase.fullScreen
    internal val showing: Boolean get() = phase.showing
    val screenPager: PagerState? get() = pager.takeIf { fullscreen }
    internal val at: Int get() = pager.settledPage

    // The shown page is the page the pager heads to: a grab keeps that target, a fling or a step moves it, so a flight
    // and the screen never fall back to the page a continuous scroll started from.
    private val shownKey by derivedStateOf { keyOf(pager.targetPage) }

    // The shown page plays and counts as seen once it lands. The landing spring creeps through its last dp for a long
    // tail before the pager settles, so a full-screen page lands once it is that close to rest; a flight takes the
    // shown page wherever it is.
    private val landedPage by derivedStateOf {
        val pitch = pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing
        val left = abs(pager.currentPage + pager.currentPageOffsetFraction - pager.targetPage) * pitch
        if (!fullscreen || left <= restSlop) pager.targetPage else pager.settledPage
    }

    private val landedKey by derivedStateOf { keyOf(landedPage) }

    private fun keyOf(page: Int): Any? = pager.layoutInfo.visiblePagesInfo.firstOrNull { it.index == page }?.key

    // The pager finds a page by key only when it is measured, so right after an item before it expires the page
    // number still points one item further; the measured key does not.
    private fun itemAt(key: Any?, page: Int): SeriesItem? = items().let { all -> all.firstOrNull { it.id == key } ?: all.getOrNull(page) }

    internal val shown: SeriesItem? get() = itemAt(shownKey, pager.targetPage)

    internal val landed: SeriesItem? get() = itemAt(landedKey, landedPage)

    internal fun pageOf(id: String): Int = items().indexOfFirst { it.id == id }

    internal val coming: SeriesItem? get() = pager.takeIf { it.isScrollInProgress }?.let { items().getOrNull(it.targetPage) }

    internal fun leaves(page: Int): Boolean = pager.isScrollInProgress && pager.targetPage != page || landed?.id != items().getOrNull(page)?.id

    private var asked by mutableStateOf(initial)

    // Opening and Closing last while the flight moves: the flight at rest at their end is their landing.
    val phase: ViewerPhase by derivedStateOf {
        val landed = when (asked) {
            is ViewerPhase.Opening -> flight.stage == FlightStage.OnScreen
            is ViewerPhase.Closing -> flight.stage == FlightStage.AtOrigin
            ViewerPhase.Closed, is ViewerPhase.Open, is ViewerPhase.Paging -> false
        }
        if (landed) asked.on(ViewerEvent.Landed) else asked
    }

    private var closes by mutableIntStateOf(0)

    internal val departures: Int get() = closes - if (phase is ViewerPhase.Closing) 1 else 0

    internal val flying: Boolean get() = flight.stage.let { it == FlightStage.Opening || it == FlightStage.Closing }

    private fun move(event: ViewerEvent) {
        val was = phase
        val now = was.on(event)
        if (now is ViewerPhase.Closing && was !is ViewerPhase.Closing) closes++
        if (now is ViewerPhase.Opening && was is ViewerPhase.Closing) closes--
        asked = now
    }

    internal fun showFullScreen(on: Boolean, dragged: Boolean = false) = switchFullScreen(on, dragged, zoomsOut = !on && zoom.pose.scale > 1f)

    internal fun leaveForAnother() = switchFullScreen(false, dragged = false)

    internal fun dragAway(speed: Float) {
        if (zoom.pose.scale > 1f) return showFullScreen(false, dragged = true)
        switchFullScreen(false, dragged = true, released = speed)
    }

    private fun switchFullScreen(on: Boolean, dragged: Boolean, released: Float? = null, zoomsOut: Boolean = false) {
        if (!on && !zoomsOut) zoom.reset()
        val was = phase
        if (on) move(ViewerEvent.OpenAsked(pager.targetPage)) else move(ViewerEvent.CloseAsked(dragged))
        val now = asked
        if (now == was) return
        if (now !is ViewerPhase.Opening && now !is ViewerPhase.Closing) return
        zoomingOut?.cancel()
        if (was == ViewerPhase.Closed) pager = PagerState(pager.targetPage) { count }
        when {
            now is ViewerPhase.Opening -> {
                host?.closeOthers(this)
                flight.open()
            }
            zoomsOut -> zoomingOut = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                easeZoomOut()
                flight.close()
            }
            released == null -> flight.close()
            else -> flight.close(pullSpeed = released)
        }
    }

    internal val flownOnScreen: Boolean get() = flying && zoomCoordinates?.isAttached == true

    internal fun depart(gone: () -> Unit, fliesBack: () -> Unit) {
        tilePlaced = null
        tileRect = null
        if (phase.fullScreen) leaveForAnother()
        when {
            !phase.fullScreen -> gone()
            else -> fliesBack()
        }
    }

    internal val flyingBack: Boolean get() = phase is ViewerPhase.Closing

    private suspend fun easeZoomOut() {
        zoom.zoomOut()
        zoom.reset()
    }

    internal fun pageMoved() {
        val event = if (pager.isScrollInProgress) ViewerEvent.PageMoving(pager.targetPage) else ViewerEvent.PageSettled(pager.settledPage)
        if (event is ViewerEvent.PageMoving) zoom.reset()
        move(event)
    }

    internal fun pick(page: Int) {
        val to = page.coerceIn(0, (count - 1).coerceAtLeast(0))
        if (to == pager.targetPage || !phase.takesPaging) return
        zoom.reset()
        if (abs(to - pager.targetPage) == 1) scope.launch { pager.animateScrollToPage(to, animationSpec = LandingSpring) } else goTo(to)
    }

    internal fun goTo(page: Int) {
        zoom.reset()
        scope.launch { pager.scrollToPage(page) }
    }
}

internal fun CardAmbient.latestOf(item: SeriesItem): Duration? {
    val file = (item as? SeriesItem.Reel)?.file ?: return null
    val loop = playingLoop(media.store.players, file) ?: return null
    return loop.at
}

@Composable
internal fun rememberSeriesViewer(key: Any?, page: Int, initial: () -> ViewerPhase, items: () -> List<SeriesItem>): MediaViewerState {
    val host = LocalMediaScreen.current
    val scope = host?.scope ?: rememberCoroutineScope()
    val restSlop = with(LocalDensity.current) { PageRestSlop.toPx() }
    return remember(key) { Snapshot.withoutReadObservation { MediaViewerState(page, initial(), scope, items, restSlop, host) } }
}

// The shown item stays out of the pager in the slot it has when closed and moves with its page: a clip player released
// from a pager page subcomposition breaks the slot table, and a player moving into one starts anew.
@Composable
fun SeriesPager(
    opening: TileOpening,
    pager: PagerState,
    cropped: Boolean,
    shownId: () -> String?,
    modifier: Modifier = Modifier,
    shape: SlotShape = SlotShape.Rectangle,
    neighbours: Boolean = true,
    eachStill: @Composable (item: SeriesItem) -> Modifier = { Modifier },
) {
    val side = opening.openedSize?.let { with(LocalDensity.current) { maxOf(it.width, it.height).roundToPx() } } ?: 0
    // A pager measured at zero size moves to its last page, and a tile growing from a point starts at zero size.
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (constraints.maxWidth == 0 || constraints.maxHeight == 0) return@BoxWithConstraints
        CompositionLocalProvider(PagesLeftToRight) {
            HorizontalPager(
                pager,
                Modifier.fillMaxSize(),
                pageSpacing = if (cropped) 0.dp else ViewerPageGap,
                beyondViewportPageCount = 1,
                userScrollEnabled = false,
                key = { opening.items.getOrNull(it)?.id ?: it },
            ) { page ->
                val item = opening.items.getOrNull(page) ?: return@HorizontalPager
                // The shown item's still stays composed under its media, so it is decoded by the time a step hands its page back to the pager.
                Box(
                    Modifier.fillMaxSize().graphicsLayer { alpha = if (item.id == shownId() || !neighbours) 0f else 1f },
                    contentAlignment = Alignment.Center,
                ) {
                    SeriesStill(item, cropped, side, eachStill(item), shape, live = item.id != shownId() && neighbours)
                }
            }
        }
    }
}

internal fun PagerState.offsetOf(items: List<SeriesItem>, id: String): Float {
    val page = items.indexOfFirst { it.id == id }
    if (page < 0) return 0f
    return (page - currentPage - currentPageOffsetFraction) * (layoutInfo.pageSize + layoutInfo.pageSpacing)
}

internal fun Modifier.onPage(pager: PagerState?, opening: TileOpening?, id: String, drawnInFlight: () -> Boolean = { false }): Modifier =
    if (pager == null || opening == null || opening.items.none { it.id == id }) {
        this
    } else {
        graphicsLayer { translationX = if (drawnInFlight()) 0f else pager.offsetOf(opening.items, id) }
    }

internal fun Modifier.fadesOffPage(pager: PagerState?, opening: TileOpening, id: String): Modifier = if (pager == null || opening.items.none { it.id == id }) {
    this
} else {
    graphicsLayer {
        val page = opening.items.indexOfFirst { it.id == id }
        alpha = 1f - abs(page - pager.currentPage - pager.currentPageOffsetFraction).coerceAtMost(1f)
    }
}
