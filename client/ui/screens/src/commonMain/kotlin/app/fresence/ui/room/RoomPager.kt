package app.fresence.ui.room

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.card.grid.HeldClock
import app.fresence.card.grid.LocalTileMountPage
import app.fresence.card.grid.TileMountPage
import app.fresence.card.grid.TileMounts
import app.fresence.card.motion.LocalTilesShown
import app.fresence.card.tile.cardList
import app.fresence.protocol.Key
import app.fresence.ui.layer.clearSemanticsWhile
import app.fresence.ui.layer.drawnWhile
import app.fresence.ui.room.clip.fill
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.minute
import app.fresence.uikit.movedTo
import app.fresence.uikit.rememberFedState
import app.fresence.uikit.rememberPageMarks
import app.fresence.uikit.scroll.keyScroll
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private const val ALL_CARDS = Int.MAX_VALUE
private const val UNKNOWN_CARDS = -1
private val WarmAfter = 500.milliseconds
private const val PARTING_ROOMS = 3

@Stable
internal class PagerSlot(private val shownState: State<Boolean>, mounted: Int) {
    val shown: Boolean get() = shownState.value
    var mounted by mutableIntStateOf(mounted)
        private set
    private var cards by mutableIntStateOf(UNKNOWN_CARDS)
    private var scroll: ScrollState? = null

    private val attachedState = mutableStateOf(false)
    val attached: State<Boolean> get() = attachedState

    suspend fun attachUntilRest(drawn: State<Boolean>, resting: () -> Boolean) {
        snapshotFlow { drawn.value to resting() }.collect { (drawn, resting) ->
            attachedState.value = drawn || attachedState.value && !resting
        }
    }

    private suspend fun knownCards() = snapshotFlow { cards }.first { it != UNKNOWN_CARDS }

    private val fillsScreen: Boolean get() = (scroll?.maxValue ?: 0) > 0

    suspend fun show(building: Mutex, tiles: TileMounts, arrived: () -> Boolean) {
        if (mounted == ALL_CARDS) return
        building.withLock {
            knownCards()
            while (mounted < cards) {
                tiles.card { if (!fillsScreen || arrived()) mounted++ }
                if (fillsScreen) snapshotFlow(arrived).first { it }
            }
            mounted = ALL_CARDS
        }
    }

    val filled: Boolean get() = mounted == ALL_CARDS

    val covers: Boolean get() = filled || cards != UNKNOWN_CARDS && mounted >= cards || fillsScreen

    suspend fun hide(building: Mutex, tiles: TileMounts, warm: () -> Boolean, fill: () -> Boolean) {
        coroutineScope {
            launch {
                snapshotFlow(warm).first { it }
                scroll?.scrollTo(0)
            }
            knownCards()
            while (mounted < cards) {
                snapshotFlow(fill).first { it }
                building.withLock {
                    if (fill()) tiles.card { mounted++ }
                }
            }
            mounted = ALL_CARDS
        }
    }

    @Composable
    fun mountedCards(cards: Int, scroll: ScrollState): Int {
        SideEffect {
            this.cards = cards
            this.scroll = scroll
        }
        return mounted
    }
}

internal val SOFT_EDGE = 32.dp
private const val SOFT_EDGE_IN = 0.1f

internal fun softEdgeDepth(offset: Float, full: Float): Float = full * (abs(offset) / SOFT_EDGE_IN).coerceAtMost(1f)

private fun Modifier.pageEdge(offset: () -> Float, bar: Int, layers: ((Size) -> Unit)?): Modifier = this then PageEdgeElement(offset, bar, layers)

private data class PageEdgeElement(val offset: () -> Float, val bar: Int, val layers: ((Size) -> Unit)?) : ModifierNodeElement<PageEdgeNode>() {
    override fun create() = PageEdgeNode(offset, bar, layers)

    override fun update(node: PageEdgeNode) {
        node.offset = offset
        node.bar = bar
        node.layers = layers
    }
}

private class PageEdgeNode(var offset: () -> Float, var bar: Int, var layers: ((Size) -> Unit)?) :
    Modifier.Node(),
    DrawModifierNode {
    private val layerPaint = Paint()

    override fun ContentDrawScope.draw() {
        val at = offset()
        val full = SOFT_EDGE.toPx()
        val depth = softEdgeDepth(at, full)
        if (depth < 1f) {
            drawContent()
            return
        }
        val bottom = at < 0f
        val bandHeight = ceil(full).coerceAtMost(size.height)
        val cut = (bar * depth / full).roundToInt().toFloat()
        val bandTop = if (bottom) size.height - bandHeight else cut
        clipRect(top = if (bottom) 0f else bandTop + bandHeight, bottom = if (bottom) bandTop else size.height) { this@draw.drawContent() }
        val band = Rect(0f, bandTop, size.width, bandTop + bandHeight)
        layers?.invoke(band.size)
        val rampTop = if (bottom) size.height - depth else cut
        val shown = if (bottom) listOf(Color.Black, Color.Transparent) else listOf(Color.Transparent, Color.Black)
        val canvas = drawContext.canvas
        // The layer bounds round out to whole pixels and clip the content there; an antialiased clipRect at the fractional band edge
        // would cover that row half from each side and draw a line, and a mask that only half covers a row keeps half of it.
        canvas.saveLayer(band, layerPaint)
        drawContent()
        val mask = Brush.verticalGradient(shown, startY = rampTop, endY = rampTop + depth)
        drawRect(mask, Offset(0f, band.top - 1f), Size(size.width, band.height + 2f), blendMode = BlendMode.DstIn)
        canvas.restore()
    }
}

@Composable
internal fun RoomScroll(page: PagerSlot, scroll: ScrollState, content: @Composable () -> Unit) {
    PulledScroll(page, scroll)
    val shown = page.shown
    Box(Modifier.keyScroll(scroll, shown).cardList(scroll, shown), propagateMinConstraints = true) { content() }
}

@Composable
internal fun PulledScroll(page: PagerSlot, scroll: ScrollState) {
    val swipe = LocalRoomSwipe.current
    if (page.shown && swipe != null) {
        DisposableEffect(swipe, scroll) {
            swipe.scroll = scroll
            onDispose { if (swipe.scroll === scroll) swipe.scroll = null }
        }
    }
}

@Composable
internal fun RoomPager(
    order: List<Key>,
    selected: () -> Key,
    softEdgeLayers: ((Size) -> Unit)? = null,
    bar: Dp = 0.dp,
    content: @Composable (room: Key, page: PagerSlot) -> Unit,
) {
    val swipe = LocalRoomSwipe.current
    val selectedNow = rememberUpdatedState(selected)
    val orderNow = rememberUpdatedState(order)
    val window = remember(swipe) { derivedStateOf { orderNow.value.windowOf(swipe, selectedNow.value()) } }
    val rooms = rememberRoomPages(swipe, { window.value }, selected)
    val holder = rememberSaveableStateHolder()
    val seam = with(LocalDensity.current) { RoomSeam.roundToPx() }
    val barHeight = with(LocalDensity.current) { bar.roundToPx() }
    Layout(
        content = { WindowPages(swipe, { orderNow.value }, { selectedNow.value() }, { window.value }, rooms, holder, barHeight, softEdgeLayers, content) },
        modifier = Modifier.fillMaxSize().graphicsLayer {
            clip = swipe?.travelling != false
            compositingStrategy = if (swipe.dissolves) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        }.padding(top = bar).onGloballyPositioned {
            swipe?.area = it
            swipe?.seam = seam
            swipe?.height = it.size.height + seam
        },
    ) { measurables, constraints ->
        val page = Constraints.fixed(constraints.maxWidth, constraints.maxHeight + barHeight)
        val placeables = measurables.map { it.measure(page) }
        layout(constraints.maxWidth, constraints.maxHeight) { placeables.forEach { it.place(0, -barHeight) } }
    }
}

@Composable
private fun WindowPages(
    swipe: RoomSwipe?,
    order: () -> List<Key>,
    selected: () -> Key,
    window: () -> List<Key>,
    rooms: RoomPages,
    holder: SaveableStateHolder,
    bar: Int,
    softEdgeLayers: ((Size) -> Unit)?,
    content: @Composable (room: Key, page: PagerSlot) -> Unit,
) {
    val focused = remember { mutableStateMapOf<Key, Boolean>() }
    val composed by remember {
        derivedStateOf(structuralEqualityPolicy()) {
            val destination = swipe?.destination ?: selected()
            val pages = rooms.due(window(), destination)
            val kept = (focused.keys + rooms.parting()).filter { it in order() }
            (pages + kept).distinct().sortedBy { order().indexOf(it) }
        }
    }
    for (room in composed) {
        key(room) {
            val offset = remember { { swipe?.pageOffset(room) ?: window().stepOf(room, selected()).toFloat() } }
            val shift = remember { { swipe?.pageShift(room) ?: offset() } }
            val shown = rememberFedState(swipe, room) { (swipe?.visible ?: selected()) == room }
            val placed = remember {
                Modifier
                    .onFocusChanged { if (it.hasFocus) focused[room] = true else focused -= room }
                    .movedTo(
                        layer = {
                            alpha = swipe?.pageAlpha(room) ?: 1f
                            blendMode = if (swipe.dissolves) BlendMode.Plus else BlendMode.SrcOver
                        },
                    ) { IntOffset(0, (shift() * (it.height - bar + (swipe?.seam ?: 0))).roundToInt()) }
            }
            holder.SaveableStateProvider(room) {
                rooms.Page(room, { shown.value }, offset, shift, bar, placed, softEdgeLayers, content)
            }
        }
    }
}

private val RoomSwipe?.dissolves: Boolean get() = this != null && dissolve.value > 0f

private const val OUT_OF_WINDOW = 2

private fun List<Key>.windowOf(swipe: RoomSwipe?, selected: Key): List<Key> = when (swipe) {
    null -> pagesAround(selected)
    else -> swipe.rooms.filter { it in this }.ifEmpty { listOf(selected) }
}

private fun List<Key>.stepOf(room: Key, selected: Key): Int = indexOf(room).let { if (it < 0) OUT_OF_WINDOW else it - indexOf(selected) }

@Stable
internal class RoomPages(private val swipe: RoomSwipe?) {
    private val built = HashSet<Key>()
    private val slots = mutableStateMapOf<Key, PagerSlot>()
    private val building = Mutex()
    val tiles = TileMounts()
    var warm by mutableStateOf(false)
        private set
    private var rested by mutableStateOf<Key?>(null)

    suspend fun rest(room: Key, window: () -> List<Key>) {
        delay(WarmAfter)
        rested = room
        snapshotFlow { window().all { it in slots } }.first { it }
        warm = true
    }

    fun stir() {
        warm = false
        rested = null
    }

    fun due(window: List<Key>, destination: Key): List<Key> {
        val needed = rested == destination || swipe?.reaching == true
        return if (needed) window else window.filter { it == destination || it in slots }
    }

    fun parting(): List<Key> = if (warm) emptyList() else slots.keys.take(PARTING_ROOMS)

    private fun fills(room: Key): Boolean {
        val swipe = swipe ?: return warm
        val front = swipe.picking ?: swipe.hintTarget
        if (swipe.held || swipe.picking != null) return front == room
        return warm && (front == null || front == room || slots[front]?.filled != false)
    }

    fun covers(room: Key): Boolean = slots[room]?.covers == true

    @Composable
    fun Page(
        room: Key,
        shown: () -> Boolean,
        offset: () -> Float,
        shift: () -> Float,
        bar: Int,
        modifier: Modifier = Modifier,
        softEdgeLayers: ((Size) -> Unit)? = null,
        content: @Composable (room: Key, page: PagerSlot) -> Unit,
    ) {
        val shownState = remember { derivedStateOf(shown) }
        val drawn = remember { derivedStateOf { abs(offset()) < 1f } }
        val minute = minute()
        val page = remember {
            val shown = Snapshot.withoutReadObservation { shownState.value }
            // A page leaving the window is deactivated after the measure that composes the new ones, so a switch past the window still finds it here.
            val switchedPastTheWindow = built.isNotEmpty()
            val mounted = if (Snapshot.withoutReadObservation { swipe.dissolves }) {
                ALL_CARDS
            } else if (!shown) {
                0
            } else if (switchedPastTheWindow) {
                1
            } else {
                ALL_CARDS
            }
            PagerSlot(shownState, mounted)
        }
        DisposableEffect(room) {
            built += room
            slots[room] = page
            onDispose {
                built -= room
                if (slots[room] === page) slots -= room
            }
        }
        LaunchedEffect(page) {
            snapshotFlow { shownState.value }.collectLatest { shown ->
                if (shown) page.show(building, tiles) { swipe?.settled != false } else page.hide(building, tiles, { warm }) { fills(room) }
            }
        }
        LaunchedEffect(page) { page.attachUntilRest(drawn) { warm } }
        val tileMounts = remember(tiles) { TileMountPage(tiles, { shownState.value }) { fills(room) } }
        val ticker = LocalNow.current
        val clock = remember(ticker) { HeldClock(ticker, shownState) }
        val screenShown = LocalTilesShown.current
        val tilesShown = remember(screenShown) { derivedStateOf { shownState.value && screenShown.value } }
        val pageMarks = rememberPageMarks { shownState.value }
        val overscroll = if (swipe != null && swipe.order.size > 1) null else LocalOverscrollFactory.current
        val pageModifier = modifier
            .clearSemanticsWhile { !shownState.value }
            .drawnWhile(drawn, page.attached)
            .pageEdge(shift, bar, softEdgeLayers)
            .testTag("room_page")
        Box(pageModifier, propagateMinConstraints = true) {
            CompositionLocalProvider(
                LocalNow provides clock,
                LocalMinute provides minute,
                LocalTilesShown provides tilesShown,
                LocalFrameMarks provides pageMarks,
                LocalOverscrollFactory provides overscroll,
                LocalTileMountPage provides tileMounts,
            ) {
                content(room, page)
            }
        }
    }
}

@Composable
private fun rememberRoomPages(swipe: RoomSwipe?, window: () -> List<Key>, selected: () -> Key): RoomPages {
    val windowNow = rememberUpdatedState(window)
    val selectedNow = rememberUpdatedState(selected)
    val rooms = remember(swipe) { RoomPages(swipe) }
    DisposableEffect(swipe, rooms) {
        swipe?.arrives = rooms::covers
        onDispose { swipe?.arrives = { true } }
    }
    LaunchedEffect(rooms) { rooms.tiles.run() }
    LaunchedEffect(swipe, if (swipe == null) selected() else null) {
        snapshotFlow { (swipe?.settled != false) to swipe?.visible }.collectLatest { (settled, _) ->
            rooms.stir()
            if (settled) rooms.rest(swipe?.destination ?: selectedNow.value()) { windowNow.value() }
        }
    }
    return rooms
}
