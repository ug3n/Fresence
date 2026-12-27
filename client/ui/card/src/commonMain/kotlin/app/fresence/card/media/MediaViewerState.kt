
package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.media.dust.ViewerDust
import app.fresence.card.media.unfold.CardMediaPlace
import app.fresence.card.sky.at
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.on
import app.fresence.card.tile.stillSide
import app.fresence.media.MediaSlot
import app.fresence.media.MediaZoom
import app.fresence.media.SlotShape
import app.fresence.media.ViewerEvent
import app.fresence.media.ViewerPhase
import app.fresence.media.on
import app.fresence.media.playingLoop
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Flight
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
    place: CardMediaPlace? = null,
) {
    internal val tile = TileSite()

    // Changes only on opening from closed: a resize must not move a playing clip to another host.
    internal var place by mutableStateOf(place)
        private set
    internal var offeredPlace = place
    internal var media by mutableStateOf<ScreenMedia?>(null)
    val zoom = MediaZoom(scope)
    internal val dust = ViewerDust(scope)
    internal val playbacks = mutableMapOf<String, SeriesPlayback>()
    internal var screenFrame by mutableStateOf(Size.Zero)
    internal val tileSlot = MediaSlot()
    internal val screenSlot = MediaSlot()
    internal var nextSeat: LayoutCoordinates? = null
    internal val lifted = mutableStateListOf<LiftedChrome>()
    val flight = Flight(scope, ScreenSpring, ScreenCloseSpring, if (initial.fullScreen) 1f else 0f, pulls = SlideSpring)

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
    private var slide by mutableStateOf<PageSlide?>(null)
    internal val heading: Int get() = slide?.to ?: pager.targetPage
    internal val paging: Boolean get() = slide != null || pager.isScrollInProgress
    internal val at: Int get() = slide?.from ?: pager.settledPage

    // The shown page is the page the pager heads to: a grab keeps that target, a fling or a step moves it, so a flight
    // and the screen never fall back to the page a continuous scroll started from.
    private val shownKey by derivedStateOf { keyOf(heading) }

    // The shown page plays and counts as seen once it lands. The landing spring creeps through its last dp for a long
    // tail before the pager settles, so a full-screen page lands once it is that close to rest; a flight takes the
    // shown page wherever it is.
    private val landedPage by derivedStateOf {
        val pitch = pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing
        val left = abs(pager.currentPage + pager.currentPageOffsetFraction - heading) * pitch
        if (!fullscreen || left <= restSlop) heading else at
    }

    private val landedKey by derivedStateOf { keyOf(landedPage) }

    private fun keyOf(page: Int): Any? = pager.layoutInfo.visiblePagesInfo.firstOrNull { it.index == page }?.key

    // The pager finds a page by key only when it is measured, so right after an item before it expires the page
    // number still points one item further; the measured key does not.
    private fun itemAt(key: Any?, page: Int): SeriesItem? = items().let { all ->
        all.firstOrNull { it.id == key } ?: all.getOrNull(page) ?: all.lastOrNull()
    }

    internal val shown: SeriesItem? get() = itemAt(shownKey, heading)

    internal val landed: SeriesItem? get() = if (tile.friend?.arriving == true) null else itemAt(landedKey, landedPage)

    internal fun pageOf(id: String): Int = items().indexOfFirst { it.id == id }

    internal val coming: SeriesItem? get() = if (paging) items().getOrNull(heading) else null

    internal fun leaves(page: Int): Boolean = paging && heading != page || landed?.id != items().getOrNull(page)?.id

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

    private var pagerWithoutControls by mutableStateOf<PagerState?>(null)

    internal val controls: Boolean get() = pagerWithoutControls !== pager

    internal fun toggleControls() {
        pagerWithoutControls = if (controls) pager else null
    }

    internal fun showControls() {
        pagerWithoutControls = null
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

    internal fun drop() {
        if (!phase.fullScreen) return
        zoom.reset()
        move(ViewerEvent.CloseAsked(dragged = false))
        flight.follow(0f)
    }

    internal fun dragAway(speed: Offset) {
        if (zoom.pose.scale > 1f) return showFullScreen(false, dragged = true)
        switchFullScreen(false, dragged = true, released = speed)
    }

    private fun switchFullScreen(on: Boolean, dragged: Boolean, released: Offset? = null, zoomsOut: Boolean = false) {
        if (!on && !zoomsOut) zoom.reset()
        val was = phase
        if (on) move(ViewerEvent.OpenAsked(heading)) else move(ViewerEvent.CloseAsked(dragged))
        val now = asked
        if (now == was || now !is ViewerPhase.Opening && now !is ViewerPhase.Closing) return
        if (!on) host?.crossing?.takeIf { it.shown === this }?.turnBack()
        zoomingOut?.cancel()
        if (was == ViewerPhase.Closed) startAfresh()
        when {
            now is ViewerPhase.Opening -> rise()
            zoomsOut -> zoomingOut = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                easeZoomOut()
                flight.close()
            }
            released == null -> flight.close()
            else -> flight.close(pullSpeed = released)
        }
    }

    private fun startAfresh() {
        pager = PagerState(heading) { count }
        slide = null
        place = offeredPlace
    }

    private fun rise() {
        if (host?.takesIn(this) == true) return flight.follow(1f)
        host?.closeOthers(this)
        tile.friend?.setsOut()
        place?.viewer = this
        flight.open(composesFirst = place != null)
    }

    internal val flownOnScreen: Boolean get() = flying && zoomCoordinates?.isAttached == true

    internal fun depart(gone: () -> Unit, fliesBack: () -> Unit) {
        tile.left()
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
        val event = if (paging) ViewerEvent.PageMoving(heading) else ViewerEvent.PageSettled(at)
        if (event is ViewerEvent.PageMoving) zoom.reset()
        move(event)
    }

    internal fun zoomOutFirst(): Boolean {
        if (!zoom.zoomed) return false
        if (zoomingOut?.isActive != true) {
            zoomingOut = scope.launch {
                zoom.zoomOut()
                if (!zoom.zoomed) zoom.reset()
            }
        }
        return true
    }

    internal fun pick(page: Int) {
        val to = page.coerceIn(0, (count - 1).coerceAtLeast(0))
        if (to != heading && phase.takesPaging) flipTo(to)
    }

    internal fun flipTo(page: Int) {
        zoom.reset()
        when {
            place != null -> slideTo(page)
            abs(page - pager.targetPage) == 1 -> scope.launch { pager.animateScrollToPage(page, animationSpec = LandingSpring) }
            else -> goTo(page)
        }
    }

    private fun slideTo(page: Int) {
        val pager = pager
        val next = PageSlide(page, from = landedPage, drawnNow = slide?.drawn.orEmpty())
        slide = next
        scope.launch {
            try {
                next.run(pager, items)
            } finally {
                if (slide === next) slide = null
            }
        }
    }

    internal val standIns: Map<String, SeriesItem> get() = slide?.drawn.orEmpty()

    internal fun drawnOn(item: SeriesItem): SeriesItem = standIns[item.id] ?: item

    internal fun pageDrawing(id: String): Int = pageDrawing(items(), standIns, id)

    private var endedStep by mutableStateOf<EndedStep?>(null)

    private val movingAway: Boolean get() = phase is ViewerPhase.Opening || phase is ViewerPhase.Closing || flight.pull.value != Offset.Zero

    internal fun stepFromEnded(id: String, by: Int) {
        endedStep = EndedStep(id, by)
        if (!movingAway) takeEndedStep()
    }

    internal suspend fun takeEndedStepsAtRest(whenClosed: Boolean) =
        snapshotFlow { endedStep != null && !movingAway && (whenClosed || phase != ViewerPhase.Closed) }.collect { if (it) takeEndedStep() }

    private fun takeEndedStep() {
        val step = endedStep ?: return
        endedStep = null
        val stillOver = playbacks[step.id]?.let { it.ended || it.failed } == true
        if (!stillOver || shown?.id != step.id) return
        val next = pageOf(step.id) + step.by
        if (showing) flipTo(next) else goTo(next)
    }

    private class EndedStep(val id: String, val by: Int)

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
internal fun rememberSeriesViewer(
    key: Any?,
    page: Int,
    initial: () -> ViewerPhase,
    place: CardMediaPlace? = null,
    items: () -> List<SeriesItem>,
): MediaViewerState {
    val host = LocalMediaScreen.current
    val scope = host?.scope ?: rememberCoroutineScope()
    val restSlop = with(LocalDensity.current) { PageRestSlop.toPx() }
    val viewer = remember(key) { Snapshot.withoutReadObservation { MediaViewerState(page, initial(), scope, items, restSlop, host, place) } }
    SideEffect { viewer.offeredPlace = place }
    return viewer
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
    gap: Dp = if (cropped) 0.dp else ViewerPageGap,
    onEachPage: (item: SeriesItem) -> Modifier = { Modifier },
    eachStill: @Composable (item: SeriesItem) -> Modifier = { Modifier },
) {
    val side = opening.stillSide()
    // A pager measured at zero size moves to its last page, and a tile growing from a point starts at zero size.
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (constraints.maxWidth == 0 || constraints.maxHeight == 0) return@BoxWithConstraints
        CompositionLocalProvider(PagesLeftToRight) {
            HorizontalPager(
                pager,
                Modifier.fillMaxSize(),
                pageSpacing = gap,
                beyondViewportPageCount = 1,
                userScrollEnabled = false,
                key = { opening.items.getOrNull(it)?.id ?: it },
            ) { page ->
                val item = opening.items.getOrNull(page)?.let { opening.viewer?.drawnOn(it) ?: it } ?: return@HorizontalPager
                // The shown item's still stays composed under its media, so it is decoded by the time a step hands its page back to the pager.
                Box(
                    Modifier.fillMaxSize().then(onEachPage(item)).graphicsLayer { alpha = if (item.id == shownId() || !neighbours) 0f else 1f },
                    contentAlignment = Alignment.Center,
                ) {
                    SeriesStill(item, cropped, side, eachStill(item), shape, live = item.id != shownId() && neighbours)
                }
            }
        }
    }
}

internal fun PagerState.pagesAway(opening: TileOpening, id: String): Float? =
    pageDrawing(opening.items, opening.viewer?.standIns.orEmpty(), id).takeIf { it >= 0 }?.let { it - currentPage - currentPageOffsetFraction }

internal fun Modifier.onPage(pager: PagerState?, opening: TileOpening?, id: String, drawnInFlight: () -> Boolean = { false }): Modifier =
    if (pager == null || opening == null || opening.items.none { it.id == id }) {
        this
    } else {
        graphicsLayer {
            val away = pager.pagesAway(opening, id)
            val inFlight = drawnInFlight()
            alpha = if (away == null && !inFlight) 0f else 1f
            translationX = if (away == null || inFlight) 0f else away * (pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing)
        }
    }

internal fun Modifier.fadesOffPage(pager: PagerState?, opening: TileOpening, id: String): Modifier = if (pager == null || opening.items.none { it.id == id }) {
    this
} else {
    graphicsLayer { alpha = 1f - abs(pager.pagesAway(opening, id) ?: 1f).coerceAtMost(1f) }
}
