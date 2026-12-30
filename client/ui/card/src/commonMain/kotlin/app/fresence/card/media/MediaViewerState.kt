
package app.fresence.card.media

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.MutatePriority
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
import app.fresence.media.MediaZoomPose
import app.fresence.media.NeighbourClip
import app.fresence.media.SlotShape
import app.fresence.media.ViewerEvent
import app.fresence.media.ViewerPhase
import app.fresence.media.on
import app.fresence.media.playingLoop
import app.fresence.uikit.position
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Flight
import app.fresence.uikit.theme.FlightStage
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.time.Duration

// One PagerState drives one composed pager: the tile's while the viewer is closed, the overlay's from the open tap to the close landing.
@Stable
class MediaViewerState internal constructor(
    page: Int,
    initial: ViewerPhase,
    private val scope: CoroutineScope,
    source: () -> List<SeriesItem>,
    internal val restSlop: Float,
    private val host: MediaScreen?,
    place: CardMediaPlace? = null,
    internal val path: ViewerPath? = null,
) {
    // Every read goes through a derived state: the composer drops a plain read's invalidation, written earlier in the same
    // pass, when a derived state of the same scope depends on the same value and has not changed.
    private val listed by derivedStateOf(source)
    internal val items: () -> List<SeriesItem> = { listed }
    private val onlySite = TileSite()
    internal val tile: TileSite get() = shownPage?.site ?: onlySite
    internal val firstPage: Int get() = firstPageOf(tile)
    internal val viewed: ViewedSeries? get() = tile.viewed
    internal val neighbour = NeighbourClip()
    internal val chrome = ChromeMount(this)

    // Changes only on opening from closed: a resize must not move a playing clip to another host.
    internal var place by mutableStateOf(place)
        private set
    internal var offeredPlace = place
    internal var media by mutableStateOf<ScreenMedia?>(null)
    val zoom = MediaZoom(scope)
    internal val dust = ViewerDust(scope)
    internal val playbacks = mutableMapOf<String, SeriesPlayback>()
    internal var screenFrame by mutableStateOf(Size.Zero)
    internal val screenSlot = MediaSlot()
    internal val lifted = mutableStateListOf<LiftedChrome>()
    val flight = Flight(scope, ScreenSpring, ScreenCloseSpring, if (initial.fullScreen) 1f else 0f, pulls = SlideSpring)

    // Coordinates before the zoom layer keep input and the transform in the same local space.
    internal var zoomCoordinates by mutableStateOf<LayoutCoordinates?>(null)
    private val loop: PageLoop get() = PageLoop(items().size, circular = path != null)
    internal val count: Int get() = loop.pages

    // A pager measured inside a LookaheadScope (the post detail's shared transition) marks its state for good, and a
    // marked state takes layoutInfo only from lookahead passes, which the full-screen pager never runs. So each open
    // hands the page to a fresh state, one the tile's lookahead never measured.
    var pager by mutableStateOf(PagerState(loop.home(page)) { count })
        private set
    private var zoomingOut: Job? = null

    internal val fullscreen: Boolean get() = phase.fullScreen
    internal val showing: Boolean get() = phase.showing
    val screenPager: PagerState? get() = pager.takeIf { fullscreen }
    internal val stack = PictureStack(scope, items, { count }, ::itemAt) { pager.position }
    internal val left = LeftPictures(this)
    internal val row = PostRowState(this, scope)
    internal val stacked: Boolean get() = place != null && phase != ViewerPhase.Closed
    internal val heading: Int get() = pager.targetPage
    internal val paging: Boolean get() = stack.fading || pager.isScrollInProgress
    internal val at: Int get() = if (stack.fading) stack.landedAtPick else pager.settledPage

    // The shown page is the page the pager heads to: a grab keeps that target, a fling or a step moves it, so a flight
    // and the screen never fall back to the page a continuous scroll started from.
    private val shownKey by derivedStateOf { keyOf(heading) }

    // The shown page plays and counts as seen once it lands. The landing spring creeps through its last dp for a long
    // tail before the pager settles, so a full-screen page lands once it is that close to rest; a flight takes the
    // shown page wherever it is.
    private val landedPage by derivedStateOf {
        val left = maxOf(abs(pager.position - heading), 1f - stack.risen) * pager.restPitch
        if (!fullscreen || left <= restSlop) heading else at
    }

    private val landedKey by derivedStateOf { keyOf(landedPage) }

    private fun keyOf(page: Int): Any? = pager.layoutInfo.visiblePagesInfo.firstOrNull { it.index == page }?.key

    // The pager finds a page by key only when it is measured, so right after an item before it expires the page
    // number still points one item further; the measured key does not.
    private fun pageAt(key: Any?, page: Int): Int = (0..items().size).asSequence().flatMap { sequenceOf(page - it, page + it) }
        .firstOrNull { it in 0 until count && keyAt(it) == key } ?: page.coerceAtMost(count - 1)

    internal fun keyAt(page: Int): Any {
        val path = path ?: return items().getOrNull(page)?.id ?: page
        val loop = loop
        return path.pages.getOrNull(loop.index(page))?.let { "${loop.lap(page)}/${it.key}" } ?: page
    }

    internal fun itemAt(page: Int): SeriesItem? = items().getOrNull(loop.index(page))

    private fun siteAt(page: Int): TileSite? = path?.pages?.getOrNull(loop.index(page))?.site

    private val standsAt by derivedStateOf { pageAt(keyOf(pager.currentPage), pager.currentPage) }
    private val showsAt by derivedStateOf { pageAt(shownKey, heading) }
    private val landsAt by derivedStateOf { pageAt(landedKey, landedPage) }

    val shown: SeriesItem? get() = itemAt(showsAt)

    internal val shownPage: ViewerPage? get() = path?.pages?.getOrNull(loop.index(showsAt))

    internal val landed: SeriesItem? get() = itemAt(landsAt)

    private fun indexOf(id: String): Int = items().indexOfFirst { it.id == id }

    /** The page with [id] closest to where the pager stands. */
    internal fun pageOf(id: String): Int = indexOf(id).let { index ->
        if (index < 0) index else loop.nearest(index, pager.currentPage + pager.currentPageOffsetFraction)
    }

    /** How many posts of [site] lie before [page]. */
    internal fun within(site: TileSite, page: Float): Float = loop.wrapped(page - firstPageOf(site), middle = postsOf(site).lastIndex / 2f)

    internal fun lapAndIndex(): Pair<Int, Int> = loop.lap(heading) to loop.index(heading)

    // A post that comes or goes moves every lap, so the pager is put back on the page it stood on.
    internal fun standsOn(key: String, was: Pair<Int, Int>) {
        val pages = path?.pages ?: return
        val index = pages.indexOfFirst { it.key == key }.takeIf { it >= 0 } ?: was.second.coerceAtMost(pages.lastIndex)
        val page = loop.page(was.first, index)
        if (page != pager.currentPage) pager.requestScrollToPage(page)
    }

    internal val position: Float get() = standsAt + pager.currentPageOffsetFraction

    internal val moving: Boolean get() = paging || phase is ViewerPhase.Opening || phase is ViewerPhase.Closing || flight.pull.value != Offset.Zero

    internal val friends: List<TileSite> get() = path?.friends ?: listOf(onlySite)

    internal val friendAt: Float by derivedStateOf { path?.friendAt(position) ?: 0f }

    internal fun friendIn(slot: Int): TileSite = friends[slot.mod(friends.size)]

    internal fun friendsBeside(site: TileSite): FriendsBeside? {
        val at = friends.indexOf(site)
        if (at < 0 || friends.size < 2) return null
        return FriendsBeside(friendIn(at - 1).owner ?: return null, friendIn(at + 1).owner ?: return null)
    }

    internal fun shownAndBeside(): List<TileSite> = friends.indexOf(tile).let { at -> listOf(tile, friendIn(at + 1), friendIn(at - 1)).distinct() }

    /** How far [site] stands from the shown friend, the shortest way round; of two equal ways, ahead. */
    internal fun away(site: TileSite): Float? = friends.indexOf(site).takeIf { it >= 0 }?.let { -PageLoop(friends.size).wrapped(friendAt - it) }

    internal fun siteOf(friend: FriendPosts?): TileSite = path?.siteOf(friend) ?: tile

    internal fun siteWith(id: String?): TileSite = path?.siteWith(id) ?: tile

    internal fun postsOf(site: TileSite): List<SeriesItem> = path?.postsOf(site) ?: items()

    internal fun postsBeside(id: String?): List<SeriesItem> = path?.run { siteWith(id)?.let(::postsOf).orEmpty() } ?: items()

    internal fun firstPageOf(site: TileSite): Int = path?.firstPageOf(site) ?: 0

    internal fun placeBeside(id: String): Int = indexOf(id).let { if (it < 0) it else it - firstPageOf(siteWith(id)) }

    internal fun shownIn(site: TileSite): SeriesItem? = when {
        site === tile -> shown
        (away(site) ?: 0f) > 0f -> postsOf(site).firstOrNull()
        else -> postsOf(site).lastOrNull()
    }

    internal fun hasLeft(site: TileSite): Boolean = path != null && (site !== tile || site.viewed?.series?.items?.none { it.id == shown?.id } == true)

    internal fun turnsTo(friend: TileSite, by: Int) {
        if (friend === tile && phase.takesPaging) flipToFriend(by)
    }

    internal fun flipToFriend(by: Int) {
        val from = tile
        val page = generateSequence(heading + by) { it + by }.take(items().size).firstOrNull { siteAt(it) !== from } ?: return
        zoom.reset()
        scope.launch { pager.animateScrollToPage(page, animationSpec = LandingSpring) }
    }

    internal fun leadsToGone(): Boolean = path != null && position.let { listOf(floor(it), ceil(it)) }.any { page ->
        page.toInt() != heading && path.pages.getOrNull(loop.index(page.toInt()))?.gone == true
    }

    internal suspend fun turnBack(page: Int = showsAt) = pager.animateScrollToPage(page, animationSpec = LandingSpring)

    // The zoomed media moves on to the next item as the pager commits, so the still sliding off takes over its pose.
    private var leftZoomed by mutableStateOf<Pair<String, MediaZoomPose>?>(null)

    internal fun leftPose(id: String): MediaZoomPose? = leftZoomed?.takeIf { it.first == id && !flying }?.second

    internal fun resetZoom(leaving: String?) {
        val back = shown?.id?.let { leftPose(it) }
        val left = leaving?.takeIf { paging && zoom.zoomed && it != shown?.id }?.let { it to zoom.pose }
        leftZoomed = left ?: leftZoomed?.takeIf { paging && it.first != shown?.id }
        zoom.reset(back ?: MediaZoomPose())
    }

    internal val coming: SeriesItem? get() = if (paging) itemAt(heading) else null

    internal fun leaves(id: String): Boolean = paging && itemAt(heading)?.id != id || landed?.id != id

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
        left.take()
        stack.reset()
        place = offeredPlace
    }

    private fun rise() {
        host?.closeOthers(this)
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
        if (!paging) leftZoomed = null
        move(if (paging) ViewerEvent.PageMoving(heading) else ViewerEvent.PageSettled(at))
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
        pickable(page)?.let(::flipTo)
    }

    internal fun fadeInPlace(page: Int) {
        val to = within(page)
        if (to == (left.picked ?: heading) || !phase.takesPaging) return
        if (stacked) fadeToPicked(to) else left.leaveFor(to)
    }

    internal fun showPicked() {
        left.take()?.let(::fadeToPicked)
    }

    private fun fadeToPicked(page: Int) {
        zoom.reset()
        fadeTo(page, Motion.pageFade)
    }

    private fun within(page: Int): Int = page.coerceIn(0, (count - 1).coerceAtLeast(0))

    private fun pickable(page: Int): Int? = within(page).takeIf { it != heading && phase.takesPaging }

    internal fun flipTo(page: Int) {
        zoom.reset()
        when {
            stacked -> fadeTo(page)
            abs(page - pager.targetPage) == 1 -> scope.launch { pager.animateScrollToPage(page, animationSpec = LandingSpring) }
            else -> goTo(page)
        }
    }

    private fun fadeTo(page: Int, spec: FiniteAnimationSpec<Float> = LandingSpring) {
        val pager = pager
        if (stacked) {
            stack.slide(landed = landedPage, from = heading, to = page, pitch = pager.restPitch)
        } else {
            stack.fade(landed = landedPage, way = pager.restPitch, spec)
        }
        if (pager.isScrollInProgress) scope.launch(start = CoroutineStart.UNDISPATCHED) { pager.endsDragAt(page) }
        pager.requestScrollToPage(page)
    }

    // requestScrollToPage stops a scroll with the default priority, which a drag and its fling outrank.
    private suspend fun PagerState.endsDragAt(page: Int) = scroll(MutatePriority.UserInput) { updateTargetPage(page) }

    internal fun drawnPages(): Map<Int, Float> = stack.drawn.mapKeys { (id, _) -> pageOf(id) }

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
    series: ViewedSeries? = null,
    items: () -> List<SeriesItem>,
): MediaViewerState {
    val host = LocalMediaScreen.current
    val scope = host?.scope ?: rememberCoroutineScope()
    val restSlop = with(LocalDensity.current) { PageRestSlop.toPx() }
    val viewer = remember(key) {
        Snapshot.withoutReadObservation {
            series?.series?.friend?.viewer
                ?: series?.takeIf { host?.pathFor(it, place) == true }?.let { host?.viewerOf(it, restSlop, initial = initial()) }
                ?: MediaViewerState(page, initial(), scope, items, restSlop, host, place)
        }
    }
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
    eachStill: @Composable (item: SeriesItem) -> Modifier = { Modifier },
    stillZoom: (item: SeriesItem) -> Float = { 1f },
) {
    val side = opening.stillSide()
    SeriesPages(opening, pager, gap, modifier) { item ->
        // The shown item's still stays composed under its media, so it is decoded by the time a step hands its page back to the pager.
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = if (item.id == shownId() || !neighbours) 0f else 1f },
            contentAlignment = Alignment.Center,
        ) {
            SeriesStill(item, cropped, side, eachStill(item), shape.atZoom(stillZoom(item)), live = item.id != shownId() && neighbours)
        }
    }
}

@Composable
internal fun SeriesPages(opening: TileOpening, pager: PagerState, gap: Dp, modifier: Modifier = Modifier, page: @Composable (item: SeriesItem) -> Unit) {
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
                key = { opening.viewer?.keyAt(it) ?: opening.items.getOrNull(it)?.id ?: it },
            ) { at -> opening.pageAt(at)?.let { page(it) } }
        }
    }
}

private fun TileOpening.pageAt(page: Int): SeriesItem? = viewer?.let { it.itemAt(page) } ?: pages.getOrNull(page)

internal fun PagerState.pagesAway(opening: TileOpening, id: String): Float? {
    val page = opening.viewer?.pageOf(id) ?: opening.pages.indexOfFirst { it.id == id }
    return page.takeIf { it >= 0 }?.let { it - position }
}

private val TileOpening.stack: PictureStack? get() = viewer?.takeIf { it.stacked }?.stack

/** How much of the frame [id] has: by the pictures over each other in the card viewer and in a fade, elsewhere by how far its page stands. */
internal fun PagerState.shareOf(opening: TileOpening, id: String): Float =
    opening.viewer?.takeIf { it.stacked || it.stack.fading }?.stack?.let { it.drawn[id] ?: 0f } ?: (1f - abs(pagesAway(opening, id) ?: 1f)).coerceAtLeast(0f)

internal fun Modifier.onPage(pager: PagerState?, opening: TileOpening?, id: String, drawnInFlight: () -> Boolean = { false }): Modifier =
    if (pager == null || opening == null || opening.pages.none { it.id == id }) {
        this
    } else {
        graphicsLayer {
            val away = pager.pagesAway(opening, id)
            val inFlight = drawnInFlight()
            val over = opening.stack.takeUnless { inFlight }
            alpha = when {
                over != null -> pager.shareOf(opening, id)
                away == null && !inFlight -> 0f
                else -> 1f
            }
            translationX = if (away == null || inFlight || over != null) 0f else away * pager.restPitch
        }
    }

internal fun Modifier.fadesOffPage(pager: PagerState?, opening: TileOpening, id: String): Modifier = if (pager == null || opening.pages.none { it.id == id }) {
    this
} else {
    graphicsLayer { alpha = pager.shareOf(opening, id) }
}
