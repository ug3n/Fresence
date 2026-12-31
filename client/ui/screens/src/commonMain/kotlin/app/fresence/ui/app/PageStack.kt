package app.fresence.ui.app

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.node.Ref
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.fresence.card.grid.HeldClock
import app.fresence.card.motion.LocalLivePaused
import app.fresence.card.motion.LocalTilesShown
import app.fresence.card.tile.LocalRoomStill
import app.fresence.card.tile.RoomStillness
import app.fresence.ui.AT_REST
import app.fresence.ui.GONE
import app.fresence.ui.LocalPageContext
import app.fresence.ui.PageContext
import app.fresence.ui.PageDoor
import app.fresence.ui.PageLoad
import app.fresence.ui.layer.drawnWhile
import app.fresence.ui.layer.inertUnless
import app.fresence.ui.layer.rememberCoveredRest
import app.fresence.ui.layer.rememberPageRecording
import app.fresence.uikit.FrameAction
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalPageBack
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.MotionProgress
import app.fresence.uikit.OpenLayers
import app.fresence.uikit.PagePosition
import app.fresence.uikit.movedTo
import app.fresence.uikit.position
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private const val PARALLAX = 0.3f
private const val FADE_SWAP = 0.35f
private const val FADE_FROM_SCALE = 0.985f
private const val NANOS_PER_MILLI = 1_000_000L
private const val NOT_DRAWN = -1L

// A spring for page positions needs this as its visibilityThreshold: the spring default of 0.01 snaps the last 4 dp of a phone width.
const val PAGE_POSITION_THRESHOLD = 0.0005f

// The top page under a back gesture. Its drawn place is the progress plus an offset that takes every step the gesture did not
// make itself (a start away from rest) and decays on the page spec.
@Stable
internal class Swipe<T : PageKey>(val entry: T, from: PagePosition, target: Float, spec: FiniteAnimationSpec<Float>) {
    private val offset = PagePosition(from.value - target).apply {
        mounted = true
        snapTo(from.value - target, from.velocity, from.drawnNanos)
        settle(AT_REST, spec)
    }
    private val floor = minOf(from.value, AT_REST)
    var drawn by mutableFloatStateOf(from.value)
        private set
    var drawnNanos = from.drawnNanos
        private set
    var attached by mutableStateOf(true)
    private val tracker = VelocityTracker1D(isDataDifferential = false)

    fun follow(nanos: Long, target: Float, scale: Float) {
        offset.tick(nanos, scale)
        drawn = (target + offset.value).coerceIn(floor, GONE)
        drawnNanos = nanos
        tracker.addDataPoint(nanos / NANOS_PER_MILLI, drawn)
    }

    fun velocity(): Float = tracker.calculateVelocity()
}

/** A route of a [PageStack]. Routes with one [pageId] are one page: opening another of them swaps its argument in place. */
interface PageKey : NavKey {
    val pageId: Any get() = this
}

private fun <T : PageKey> List<T>.placeOf(page: T): Int = indexOfFirst { it.pageId == page.pageId }

private fun <T : PageKey> List<T>.holds(page: T): Boolean = placeOf(page) >= 0

/**
 * Motion over the Nav3 back stack, no routing here: routes live in `HomeRoute.kt`.
 * The pages of the back stack move root first; a page is in the stack at most once and the root never leaves.
 */
@Stable
class PageStack<T : PageKey>(val backStack: NavBackStack<T>) {
    private var known: List<T> = backStack.toList()

    // Which entries have a page of their own: a list-detail layout draws the rest inside the page under them.
    internal val asPushed: (List<T>) -> List<T> = { it }

    private var paged by mutableStateOf(asPushed)

    internal var relayouts by mutableIntStateOf(0)
        private set

    // Draws an entry of this stack inside a page. The entry keeps its state when a layout gives it a page of its own.
    internal var stackEntry: @Composable (PageKey) -> Unit = { error("no page host") }

    val entries: List<T> get() = backStack.toList()

    val top: T get() = backStack.last()

    private val pages: List<T> get() = paged(entries)

    val topPage: T get() = pages.last()

    // Composed pages bottom to top: the pages of the entries and the popped pages still leaving.
    val layers = mutableStateListOf<T>().apply { addAll(known) }

    private val loads = mutableStateMapOf<Any, PageLoad>()

    private val positions = mutableStateMapOf<Any, PagePosition>().apply {
        known.forEach { put(it.pageId, PagePosition(AT_REST)) }
    }

    var spec: FiniteAnimationSpec<Float> = Motion.route(PAGE_POSITION_THRESHOLD)

    // Pages that fade through in place of the page under them; every other page slides over it.
    internal var fades: (T) -> Boolean = { false }

    // Pages that stay composed after they left, so opening them again only moves them in.
    internal var keeps: (T) -> Boolean = { false }

    internal var kept by mutableStateOf<T?>(null)
        private set

    private var unbuilt: T? = null

    // From a gesture's first frame until its cancelled or completed, also after the top changed under it.
    internal var swipe by mutableStateOf<Swipe<T>?>(null)
        private set

    // A page that settles from a gesture returns or leaves; it is not pushed.
    private var swiped by mutableStateOf<Any?>(null)

    // The tiles gate of each page as it was when a move started, until the frame after every page rests.
    private val held = mutableStateMapOf<Any, Boolean>()

    private val leaving: Boolean get() = layers.any { !pages.holds(it) }

    // The frame that composed a page's body is not a step of its move: the move goes on one frame from where it drew.
    private var lastNanos = NOT_DRAWN
    private var period = 0L

    private var moved: Any = known.last().pageId

    // The page that moved last, pushed or popped, also after it left: 0 away, 1 at rest.
    val motion: MotionProgress = object : MotionProgress {
        override val value: Float get() = GONE - abs(drawnAt(moved))
        override val target: Float get() = if (pages.any { it.pageId == moved }) GONE else AT_REST
    }

    // A pushed page keeps its load until its content is in at rest.
    private val revealing: Boolean get() = loads.isNotEmpty()

    internal val busy: Boolean get() = moving || leaving || revealing || held.isNotEmpty()

    val moving: Boolean get() = swipe != null || layers.any { positions[it.pageId]?.moving == true }

    val swiping: Boolean get() = swipe != null || swiped?.let { positions[it]?.moving } == true

    fun open(page: T) {
        sync()
        val at = known.placeOf(page)
        val path = (if (at >= 0) known.take(at) else known) + page
        if (!layers.holds(page) && !built(page) && paged(path).holds(page)) loads[page.pageId] = PageLoad().apply { body = fades(page) }
        go(path)
    }

    fun door(page: T) = object : PageDoor {
        override fun invoke() = open(page)

        override fun touched() = prepare(page)
    }

    /** Composes a page that is kept anyway before it is opened, out of sight. */
    internal fun prepare(page: T) {
        if (!keeps(page) || kept != null || layers.holds(page)) return
        kept = page
        unbuilt = page
    }

    private fun built(page: T): Boolean = isKept(page) && unbuilt != page

    fun pop() {
        sync()
        if (known.size > 1) go(known.dropLast(1))
    }

    /** Closes the top page together with the entries it draws inside itself. */
    fun popPage() {
        sync()
        val at = known.indexOf(paged(known).last())
        if (at > 0) go(known.take(at))
    }

    // The same stack in other pages, so nothing is seen to move.
    internal fun layOut(rule: (List<T>) -> List<T>) {
        if (rule === paged) return
        sync()
        paged = rule
        Snapshot.withoutReadObservation { relayouts++ }
        val now = rule(known)
        swipe = null
        swiped = null
        held.clear()
        loads.clear()
        positions.keys.retainAll(now.map { it.pageId }.toSet())
        now.forEach { positions.getOrPut(it.pageId) { PagePosition(AT_REST) }.snapTo(AT_REST) }
        layers.clear()
        layers.addAll(now)
        kept = null
        moved = now.last().pageId
        lastNanos = NOT_DRAWN
    }

    fun reset(path: List<T>) {
        sync()
        require(path.firstOrNull() == known.first()) { "a path starts at the root" }
        go(path.distinctBy { it.pageId })
    }

    internal fun sync() {
        val next = backStack.toList()
        if (next != known) go(next)
    }

    private fun go(next: List<T>) {
        val now = paged(next)
        val top = now.last()
        val shown = paged(known).last()
        val pushed = !paged(known).holds(top) && layers.placeOf(top) !in 0..<layers.placeOf(shown)
        hold()
        now.forEach { seat(it, over = it == top) }
        if (pushed) raise(top)
        known = next
        if (backStack.toList() != next) {
            Snapshot.withMutableSnapshot {
                backStack.clear()
                backStack.addAll(next)
            }
        }
        moved = layers.last().pageId
        swipe?.let { if (it.attached && it.entry.pageId != top.pageId) handOff(it) }
        for (page in layers.toList()) {
            val position = positions.getValue(page.pageId)
            when {
                now.holds(page) || pushed && page.pageId == shown.pageId -> position.settle(AT_REST, specOf(page))
                covered(page) -> leave(page)
                else -> position.settle(if (position.value < AT_REST) -GONE else GONE, specOf(page))
            }
        }
    }

    private fun seat(page: T, over: Boolean) {
        if (isKept(page)) kept = null
        positions.getOrPut(page.pageId) { PagePosition(if (over) GONE else AT_REST) }
        val at = layers.placeOf(page)
        when {
            at < 0 -> layers += page
            layers[at] != page -> layers[at] = page
        }
    }

    private fun raise(page: T) {
        if (swiped == page.pageId) swiped = null
        if (layers.last() == page) return
        layers.remove(page)
        layers += page
    }

    private val away: T? get() = kept?.takeUnless { backStack.holds(it) }

    internal val composed: List<T> get() = layers + listOfNotNull(away)

    internal fun routesWith(extra: T?): List<T> {
        val outside = listOfNotNull(extra?.takeUnless { backStack.holds(it) }, away)
        return if (outside.isEmpty()) backStack else entries + outside
    }

    internal fun isKept(page: T): Boolean = kept?.pageId == page.pageId

    private fun leave(page: T) {
        if (keeps(page) && loads[page.pageId]?.composed != false) kept = page
        layers.remove(page)
        positions.remove(page.pageId)
        loads.remove(page.pageId)
        if (swiped == page.pageId) swiped = null
    }

    private fun handOff(swipe: Swipe<T>, leaving: Boolean = false) {
        swipe.attached = false
        val velocity = swipe.velocity().let { if (leaving) max(0f, it) else it }
        positions[swipe.entry.pageId]?.snapTo(swipe.drawn, velocity, swipe.drawnNanos)
        swiped = swipe.entry.pageId
    }

    // A frame of the host; event is the gesture's latest, null with no gesture in progress.
    internal fun tick(nanos: Long, event: NavigationEvent?, animatorScale: Float = 1f) {
        val gap = if (lastNanos == NOT_DRAWN) 0L else nanos - lastNanos
        for (page in layers.toList()) {
            val position = positions[page.pageId]?.takeUnless { awaitsContent(page) } ?: continue
            val load = loads[page.pageId]
            if (load?.mounting == true && pages.holds(page) && position.moving && period > 0L && gap > period) position.holdBack(gap - period)
            load?.before(GONE - abs(position.value))
            val firstStep = pages.holds(page) && position.mounted && position.drawnNanos == NOT_DRAWN && lastNanos != NOT_DRAWN
            if (firstStep && position.moving && gap > Settle.FIRST_STEP_NANOS) position.holdBack(gap - Settle.FIRST_STEP_NANOS)
            position.tick(nanos, animatorScale)
            if (load != null && !position.moving) load.body = true
            if (load != null && load.ready && load.shownWhole && !position.moving && position.value == AT_REST) loads.remove(page.pageId)
            if (!pages.holds(page) && !position.moving && unseen(page, position.value) && load?.fading != true) leave(page)
        }
        if (event != null) {
            val current = swipe ?: startSwipe(event)
            if (current?.attached == true) current.follow(nanos, event.progress, animatorScale)
        }
        for ((page, load) in loads) load.drawn(GONE - abs(drawnAt(page)), gap, animatorScale)
        period = gap
        lastNanos = nanos
    }

    // A fade shows the bare surface between the two pages, so the page under stays whole until the one over it has content.
    private fun awaitsContent(page: T): Boolean =
        pages.holds(page) && fades(page) && positions[page.pageId]?.value == GONE && loads[page.pageId]?.ready == false

    private fun startSwipe(event: NavigationEvent): Swipe<T>? {
        if (pages.size < 2) return null
        hold()
        val top = topPage
        moved = top.pageId
        return Swipe(top, positions.getValue(top.pageId), event.progress, specOf(top)).also { swipe = it }
    }

    private fun hold() {
        val top = paged(known).last().pageId
        for (page in layers) if (page.pageId !in held) held[page.pageId] = page.pageId == top
    }

    // A gate that changed during the moves flips in the first frame with nothing to move, so it costs no moving frame.
    internal fun frame(nanos: Long, event: NavigationEvent?, animatorScale: Float = 1f) {
        if (moving || leaving || revealing || event != null) {
            tick(nanos, event, animatorScale)
        } else {
            held.clear()
            lastNanos = NOT_DRAWN
        }
    }

    internal fun onTop(page: T): Boolean = topPage.pageId == page.pageId

    internal fun live(page: T): Boolean = held[page.pageId] ?: onTop(page)

    internal fun cancelSwipe() {
        val current = swipe ?: return
        swipe = null
        if (!current.attached) return
        handOff(current)
        positions[current.entry.pageId]?.settle(AT_REST, specOf(current.entry))
    }

    // A gesture belongs to the page it started on: a completed after the top changed under it closes nothing.
    internal fun completeSwipe() {
        val current = swipe
        swipe = null
        when {
            current == null -> popPage()
            !current.attached -> Unit
            else -> {
                handOff(current, leaving = true)
                popPage()
            }
        }
    }

    internal fun position(page: T): PagePosition = positions.getValue(page.pageId)

    internal fun mounted(page: T) {
        if (unbuilt == page) unbuilt = null
        positions[page.pageId]?.mounted = true
    }

    internal fun load(page: T): PageLoad? = loads[page.pageId]

    internal fun reveal(page: T, progress: Float): Float? {
        val load = loads[page.pageId] ?: return GONE
        return load.reveal(progress)
    }

    internal fun drawn(page: T): Float = drawnAt(page.pageId)

    private fun drawnAt(pageId: Any): Float = swipe?.takeIf { it.attached && it.entry.pageId == pageId }?.drawn ?: positions[pageId]?.value ?: GONE

    // The page under follows the layer over it nearest to rest, so it moves on without a jump when a leaving page is gone.
    internal fun positionOver(page: T): Float? = over(page)?.let(::drawn)

    internal fun parallax(page: T): Float {
        val over = over(page)?.takeUnless(fades) ?: return AT_REST
        return -PARALLAX * (GONE - abs(drawn(over)))
    }

    internal fun fadingOver(page: T): T? = over(page)?.takeIf(fades)

    internal fun coverOf(page: T): T = fadingOver(page) ?: page

    internal fun shown(page: T): Float = GONE - abs(drawn(page))

    private fun specOf(page: T): FiniteAnimationSpec<Float> = if (fades(page)) Motion.pageFade else spec

    private fun over(page: T): T? = above(page).minByOrNull { abs(drawn(it)) }

    private fun above(page: T): List<T> = layers.drop(layers.placeOf(page) + 1)

    internal fun covered(page: T): Boolean = above(page).any(pages::holds) || buried(page)

    private fun buried(page: T): Boolean = above(page).any { positions[it.pageId]?.value == AT_REST }

    private fun unseen(page: T, at: Float): Boolean = abs(at) == GONE || at == AT_REST && buried(page)

    internal val closable: Boolean get() = pages.size > 1
}

/**
 * How a window of one width holds its pages: which entries get a page of their own, the entry drawn beside the list
 * before it is pushed, and the pages that stay composed after they close.
 */
class PageArrangement<T : PageKey>(
    internal val layout: ((List<T>) -> List<T>)? = null,
    internal val beside: (List<T>) -> T? = { null },
    internal val keeps: (T) -> Boolean = { false },
)

@Composable
fun <T : PageKey> rememberPageStack(backStack: NavBackStack<T>): PageStack<T> = remember(backStack) { PageStack(backStack) }

@Composable
fun <T : PageKey> PageHost(pages: PageStack<T>, spec: FiniteAnimationSpec<Float>, modifier: Modifier = Modifier, page: @Composable (T) -> Unit) {
    PageHost(pages, spec, { route -> NavEntry(route) { page(route) } }, modifier)
}

// Every entry stays composed; a page pushed over another slides in from the right while the one under shifts by the parallax.
// A back gesture moves the top page by its progress; release hands the drawn place and its speed to the page's own spring.
// The host's back handler is composed before the pages, so any handler of the top page outranks it.
// A popped page keeps its decorated entry until its layer leaves: the saved state and the view model store go with the layer.
@Composable
fun <T : PageKey> PageHost(
    pages: PageStack<T>,
    spec: FiniteAnimationSpec<Float>,
    entries: (T) -> NavEntry<T>,
    modifier: Modifier = Modifier,
    color: ColorScheme.(T) -> Color = { surface },
    fades: (T) -> Boolean = { false },
    folds: (T) -> Boolean = { false },
    arrangement: PageArrangement<T> = PageArrangement(),
) {
    pages.layOut(arrangement.layout ?: pages.asPushed)
    val decorators = listOf(rememberSaveableStateHolderNavEntryDecorator<T>(), rememberViewModelStoreNavEntryDecorator<T>())
    val latest by rememberUpdatedState(entries)
    val provider = remember(pages) { { route: T -> NavEntry(route, route.pageId.toString()) { latest(route).Content() } } }
    // An entry a layout draws before it is pushed: the push keeps its state.
    val routes = pages.routesWith(arrangement.beside(pages.backStack))
    val decorated = rememberDecoratedNavEntries(routes, decorators, provider)
    val cache = remember(pages) { mutableMapOf<Any, NavEntry<T>>() }
    routes.zip(decorated).forEach { (route, entry) -> cache[route.pageId] = entry }
    cache.keys.retainAll((pages.layers + routes).map { it.pageId }.toSet())
    val draw = remember(pages) { movingEntries(cache).also { pages.stackEntry = it } }
    val back = rememberNavigationEventState(NavigationEventInfo.None)
    val completed = LocalPageBack.current.acting(pages::completeSwipe)
    NavigationBackHandler(back, isBackEnabled = pages.closable, onBackCancelled = pages::cancelSwipe, onBackCompleted = completed)
    SideEffect {
        pages.spec = spec
        pages.fades = fades
        pages.keeps = arrangement.keeps
    }
    MarkFrames(FrameAction.ROUTE_PUSH, pages.motion) { pages.moving && !pages.swiping }
    MarkFrames(FrameAction.BACK_SWIPE, pages.motion) { pages.swiping }
    val focus = LocalFocusManager.current
    LaunchedEffect(pages, focus) { pages.onPageChange { focus.clearFocus() } }
    LaunchedEffect(pages) { snapshotFlow { pages.backStack.toList() }.collect { pages.sync() } }
    LaunchedEffect(pages, back) {
        val gesture = { (back.transitionState as? NavigationEventTransitionState.InProgress)?.latestEvent }
        while (true) {
            snapshotFlow { pages.busy || gesture() != null }.first { it }
            while (pages.busy || gesture() != null) {
                val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                withFrameNanos { pages.frame(it, gesture(), scale) }
            }
        }
    }
    val relayouts = remember(pages) { { pages.relayouts } }
    Box(modifier.fillMaxSize()) {
        for (entry in pages.composed) {
            key(entry.pageId) {
                SideEffect { pages.mounted(entry) }
                val gate = remember(pages) { PageGate(pages, entry) }
                val load = pages.load(entry)
                PageLayer(
                    tag = "route_${entry.pageName()}",
                    gate = gate,
                    place = { pages.place(entry) },
                    color = { color(entry) },
                    cover = { color(pages.coverOf(entry)) },
                ) {
                    if (load == null || load.body) {
                        CompositionLocalProvider(LocalPageContext provides PageContext(load, relayouts, gate.kept::value)) {
                            // Movable content recomposes whole when the locals around it change, so only a foldable entry is one.
                            if (folds(entry)) draw(entry) else cache[entry.pageId]?.Content()
                        }
                        if (load != null) SideEffect { load.composed = true }
                    }
                }
            }
        }
    }
}

private suspend fun <T : PageKey> PageStack<T>.onPageChange(act: () -> Unit) {
    var shown = relayouts to topPage
    snapshotFlow { relayouts to topPage }.collect { next ->
        if (next.first == shown.first && next.second != shown.second) act()
        shown = next
    }
}

// An entry drawn in a second place while it leaves the first moves there with everything it composed. A popped one that
// is still on screen keeps drawing what it last was.
private fun <T : PageKey> movingEntries(cache: Map<Any, NavEntry<T>>): @Composable (PageKey) -> Unit {
    val moving = mutableMapOf<Any, @Composable (NavEntry<T>) -> Unit>()
    return { route ->
        val last = remember(route.pageId) { Ref<NavEntry<T>>() }
        cache[route.pageId]?.let { last.value = it }
        last.value?.let { moving.getOrPut(route.pageId) { movableContentOf<NavEntry<T>> { entry -> entry.Content() } }(it) }
    }
}

internal fun NavKey.pageName(): String = toString().substringBefore('(')

private fun <T : PageKey> PageStack<T>.place(entry: T): PagePlace {
    if (isKept(entry)) return PagePlace(GONE)
    val shown = shown(entry)
    val under = fadingOver(entry)?.let { fadedOut(shown(it)) } ?: GONE
    val content = minOf(reveal(entry, shown) ?: AT_REST, under)
    if (!fades(entry)) return PagePlace(drawn(entry) + parallax(entry), content)
    val arrived = fadedIn(shown)
    val offset = if (arrived > AT_REST) AT_REST else GONE
    return PagePlace(offset + parallax(entry), minOf(content, arrived), FADE_FROM_SCALE + (GONE - FADE_FROM_SCALE) * arrived)
}

private fun fadedOut(progress: Float): Float = (GONE - progress / FADE_SWAP).coerceAtLeast(AT_REST)

private fun fadedIn(progress: Float): Float = ((progress - FADE_SWAP) / (GONE - FADE_SWAP)).coerceAtLeast(AT_REST)

internal class PagePlace(val offset: Float, private val fade: Float = GONE, private val scale: Float = GONE) {
    val content: Float get() = fade.coerceIn(0f, 1f)

    fun at(page: IntSize) = IntOffset((page.width * offset).roundToInt(), 0)

    fun ContentDrawScope.drawPage(surface: Color, cover: Color) {
        drawRect(surface)
        scale(scale) { this@drawPage.drawContent() }
        if (content < 1f) drawRect(cover, alpha = 1f - content)
    }
}

private class PageGate<T : PageKey>(pages: PageStack<T>, entry: T) {
    val top: State<Boolean> = derivedStateOf { pages.onTop(entry) }

    val live: State<Boolean> = derivedStateOf { pages.live(entry) }

    val kept: State<Boolean> = derivedStateOf { pages.isKept(entry) }

    val drawn: State<Boolean> = derivedStateOf { !kept.value && abs(pages.positionOver(entry) ?: GONE) > AT_REST }

    val moving: () -> Boolean = { pages.moving }
}

// Covered, a page is out of semantics, focus, touches and back; it is drawn only while the page over it is away from rest.
// A covered page is hit under a moving page, and children that read consumed downs would still see them, so a sibling over
// the content takes the hit.
@Composable
private fun PageLayer(
    tag: String,
    gate: PageGate<*>,
    place: () -> PagePlace,
    color: ColorScheme.() -> Color,
    cover: ColorScheme.() -> Color,
    content: @Composable () -> Unit,
) {
    val ticker = LocalNow.current
    val top = gate.top
    val clock = remember(ticker) { HeldClock(ticker, gate.live) }
    val scrolling = LocalLivePaused.current
    val paused = remember(scrolling, gate) { { scrolling() || gate.moving() } }
    val stillness = remember { RoomStillness() }
    LaunchedEffect(stillness, paused, gate) { stillness.watch(paused, gate.live::value) }
    val outer = LocalPageBack.current.layers
    val layers = remember(outer) { OpenLayers(outer) }
    val scheme = MaterialTheme.colorScheme
    val surface = scheme.color()
    Box(
        Modifier
            .fillMaxSize()
            .movedTo { place().at(it) }
            .then(stillness.watcher)
            .testTag(tag)
            .inertUnless(top)
            .drawnWhile(rememberPageRecording(gate.drawn::value, rememberCoveredRest(gate.drawn::value, paused)))
            .drawWithContent { with(place()) { drawPage(surface, scheme.cover()) } }
            .pointerInput(Unit) {},
    ) {
        // Its own layer at alpha 1: the draw above records again in every moving frame, the content is not recorded with it.
        Box(Modifier.fillMaxSize().graphicsLayer()) {
            CompositionLocalProvider(
                LocalNow provides clock,
                LocalTilesShown provides gate.live,
                LocalLivePaused provides paused,
                LocalRoomStill provides stillness,
                LocalPageBack provides LocalPageBack.current.copy(enabled = top.value, layers = layers),
                content = content,
            )
        }
        if (!top.value) Spacer(Modifier.fillMaxSize().pointerInput(Unit) {})
    }
}
