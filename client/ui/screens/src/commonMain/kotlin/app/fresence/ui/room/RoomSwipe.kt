@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.ui.room

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.util.lerp
import app.fresence.card.media.SwipeFling
import app.fresence.card.tile.HoldClaims
import app.fresence.card.tile.cardAmbient
import app.fresence.protocol.Key
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.FabDip
import app.fresence.uikit.FingerDrag
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.MotionProgress
import app.fresence.uikit.rememberFed
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.scroll.wheelNotches
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Armed
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.time.Duration.Companion.milliseconds
import androidx.compose.ui.input.key.Key as KeyboardKey

private const val EDGE_NOTCHES = 3f
private const val REST = 0.0005f
private const val COMMIT = 0.5f
private const val FLICK_FROM = COMMIT / 3f
private const val LANDED = 0.1f
private const val CROSS = 0.58f
private const val FAB_BACK_SCALE = 0.8f
private val EdgeIdle = 600.milliseconds
private val PickWait = 100.milliseconds
private val PillPrimeAfter = 1000.milliseconds
private val BothSides = listOf(-1, 1)
internal val RoomSeam = 56.dp

internal enum class Landing { KEPT, NEAREST, FLICKED }

val LocalRoomSwipe = compositionLocalOf<RoomSwipe?> { null }

@Stable
class RoomSwipe internal constructor(private val scope: CoroutineScope, private val claims: HoldClaims) {
    internal var order by mutableStateOf<List<Key>>(emptyList())
        private set
    internal var selected by mutableStateOf<Key?>(null)
        private set
    internal var onSelect: (Key) -> Unit = {}
    internal var haptics: Haptics? = null
    internal var flick = 0f
    internal var height by mutableIntStateOf(0)
    internal var seam by mutableIntStateOf(0)
    internal var outer: LayoutCoordinates? = null
    internal var drum: LayoutCoordinates? = null
    internal var area by mutableStateOf<LayoutCoordinates?>(null)
    internal var scroll by mutableStateOf<ScrollState?>(null)
    internal var fabCamera by mutableStateOf(ClipCamera.FRONT)
    internal var fabLabeled by mutableStateOf(false)
    internal var fabWidth by mutableIntStateOf(0)
    internal var fabHidden by mutableStateOf(false)
    val fabDip = FabDip(scope)
    private var at by mutableStateOf<Key?>(null)
    internal val position = Settle(0f, scope, Motion.panel(REST))
    private var from by mutableIntStateOf(0)
    private var target by mutableIntStateOf(0)
    private var pressed by mutableStateOf(false)
    private var caught = false
    private var scrolledList = false
    internal var fingerDragged = false
    private var heading = 0
    private var pressedAt = 0f
    private var releasing = false
    private var resting: Job? = null
    private var edgeIdle: Job? = null
    private val armed = Armed { haptics?.play(if (it) Haptic.SWIPE_ARMED else Haptic.SWIPE_DISARMED) }
    private var notches = 0f
    private var edgeNotches = 0f
    private var edgeStepped = 0

    private var window by mutableStateOf<List<Key>?>(null)
    internal val lane: List<Key> get() = window ?: order
    internal var picking by mutableStateOf<Key?>(null)
        private set
    private var pick: Job? = null
    private val arrivals = mutableSetOf<Key>()
    internal val dissolve = Settle(0f, scope, Motion.settle)
    internal var arrives: (Key) -> Boolean = { true }
    internal var onRelease: (Landing) -> Unit = {}

    private var wanted by mutableStateOf<Key?>(null)
    private var crossed = 0
    private var travelled by mutableIntStateOf(0)

    internal val travelling: Boolean get() = position.running || position.value != 0f

    internal val progress = object : MotionProgress {
        override val value: Float get() = travelled + position.value
        override val target: Float get() = travelled + position.target
    }

    private val anchor: Key? get() = at ?: selected

    private val jumping: Boolean by derivedStateOf { wanted.let { it != null && it != selected && reach(it) == null } }

    private val visibleStep: Int by derivedStateOf {
        val p = position.value
        if (abs(p - crossed) >= CROSS) crossed = p.roundToInt()
        crossed
    }

    internal val visible: Key? by derivedStateOf { if (jumping) wanted else lane.around(anchor, visibleStep) ?: anchor }

    internal val destination: Key? get() = if (jumping) wanted else lane.around(anchor, target) ?: anchor

    private val center: Key? get() = if (jumping) wanted else anchor

    private val reachable: IntRange get() = if (jumping) -1..1 else minOf(from - 1, target)..maxOf(from + 1, target)

    internal val rooms: List<Key> by derivedStateOf {
        val center = center ?: return@derivedStateOf emptyList()
        reachable.map { lane.around(center, it) ?: center }.distinct()
    }

    internal fun pageOffset(room: Key): Float? = offsetAt(room, position.value)

    internal fun pageAlpha(room: Key): Float = 1f - dissolve.value * abs(pageOffset(room) ?: 1f).coerceAtMost(1f)

    internal fun pageShift(room: Key): Float? = pageOffset(room)?.let { it * (1f - dissolve.value) }

    internal fun titleShown(room: Key): Float = pageOffset(room)?.let { (1f - 2f * abs(it)).coerceAtLeast(0f) } ?: 0f

    internal fun heldTitle(room: Key): Float = lerp(titleShown(room), if (lane.around(anchor, from) == room) 1f else 0f, dissolve.value)

    internal val ends: List<Key?> get() = listOf(lane.around(anchor, from), lane.around(anchor, target))

    private fun offsetAt(room: Key, position: Float): Float? {
        val center = center ?: return null
        val at = if (jumping) 0f else position
        return reachable.filter { (lane.around(center, it) ?: center) == room }.minByOrNull { abs(it - at) }?.let { it - at }
    }

    internal val leg: Float get() = (position.value - from).coerceIn(-1f, 1f)

    internal val settled: Boolean get() = !pressed && !position.running && position.value == 0f && scroll?.isScrollInProgress != true

    internal val reaching: Boolean get() = pressed || position.running || picking != null

    internal val held: Boolean get() = pressed && !position.running

    internal val switching: Boolean get() = travelling || (pressed && leg != 0f)

    internal val scrolling: Boolean get() = scroll?.isScrollInProgress == true

    internal val dragging: Boolean get() = pressed && (scrolledList || leg != 0f)

    internal val commit: Float get() = height * COMMIT

    internal val offset: Float get() = -leg * height

    internal val hinting: Boolean get() = leg != 0f
    private val hintSide: Int get() = if (leg != 0f) leg.sign.toInt() else (target - from).coerceIn(-1, 1)
    internal fun hints(side: Int): Boolean = hinting && hintSide == side
    internal fun armedOn(side: Int): Boolean = hintArmed && hintSide == side
    internal fun targetOn(side: Int): Key? = lane.around(anchor, from + side)
    internal var primed by mutableStateOf<() -> Boolean>({ false })
    private var pickedPrimed by mutableStateOf(false)
    private var restPrimed by mutableStateOf(false)
    internal val pillSides: List<Int> by derivedStateOf {
        val side = hintSide
        when {
            dissolve.value == 1f -> emptyList()
            primed() || pickedPrimed || restPrimed -> BothSides
            side != 0 -> listOf(side)
            else -> emptyList()
        }
    }
    internal val hintUp: Boolean by derivedStateOf { hintSide > 0 }
    internal val landing: Boolean get() = abs(leg) > COMMIT
    internal val hintTarget: Key? by derivedStateOf { hintSide.takeIf { it != 0 }?.let { lane.around(anchor, from + it) } }
    internal val hintArmed: Boolean by derivedStateOf { abs(leg) >= COMMIT }
    internal val pill: Float get() = 1f - abs(1f - abs(leg) / COMMIT)
    internal val pullUp: Float get() = if (hintUp) pill else 0f
    internal val pullDown: Float get() = if (!hintUp && hinting) pill else 0f
    internal val pillGrown: Float get() = if (landing) 1f else pullDown
    internal val fabRolled: Float get() = if (landing) 1f else pullUp
    private val fabBack = Settle(1f, scope, Motion.settle)
    internal val fabShown: Float get() = lerp(if (leg > 0f) 0f else fabBack.value, 1f, dissolve.value)

    init {
        scope.launch {
            var left = false
            snapshotFlow { if (leg <= 0f || dissolve.value == 1f) null else landing }.collect { up ->
                if (up == null && left) fabBack.settle(1f)
                if (up != null) fabBack.follow(if (up) 0f else 1f)
                left = up == true
            }
        }
        scope.launch { snapshotFlow { leg != 0f && dissolve.value != 1f }.collect { if (it) fabDip.lift() } }
        scope.launch {
            snapshotFlow { settled && !restPrimed }.collectLatest { idle ->
                if (!idle) return@collectLatest
                delay(PillPrimeAfter)
                withFrameNanos {}
                restPrimed = true
            }
        }
    }
    internal val seamCenter: Float get() = if (leg < 0f) offset - seam / 2f else height - seam / 2f + offset
    internal fun overStage(point: Offset): Boolean = outer?.takeIf { it.isAttached }?.let { claims.covers(it, point) } == true

    internal fun inDrum(point: Offset): Boolean {
        val outer = outer?.takeIf { it.isAttached } ?: return false
        val drum = drum?.takeIf { it.isAttached } ?: return false
        return outer.localBoundingBoxOf(drum, clipBounds = false).contains(point)
    }

    internal val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (!pulling(source) || available.y == 0f) return Offset.Zero
            if (caught && offset != 0f && available.y * offset < 0f && abs(available.y) >= abs(offset)) {
                val taken = -offset
                pullTo(0f)
                caught = false
                heading = 0
                rest()
                return Offset(0f, taken)
            }
            if (caught) {
                pullTo(offset + available.y)
                return Offset(0f, available.y)
            }
            if (offset == 0f || available.y * offset >= 0f) return Offset.Zero
            val taken = if (abs(available.y) < abs(offset)) available.y else -offset
            pullTo(offset + taken)
            return Offset(0f, taken)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (pressed && fingerDragged && consumed.y != 0f && offset == 0f) scrolledList = true
            if (!pulling(source) || scrolledList || available.y == 0f || lane.around(anchor, 1) == null) return Offset.Zero
            pullTo(offset + available.y)
            return Offset(0f, available.y)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (releasing) {
                release(-available.y / height)
                return available
            }
            return if (settled) Velocity.Zero else available
        }
    }

    private fun pulling(source: NestedScrollSource) = source == NestedScrollSource.UserInput && pressed && fingerDragged && height > 0

    internal fun pullTo(next: Float) {
        if (height <= 0) return
        val leg = (-next / height).coerceIn(-1f, 1f)
        position.follow(from + leg)
        armed.track(leg, COMMIT)
    }

    internal fun pressed(now: Boolean) {
        if (now == pressed) return
        pressed = now
        if (now) {
            resting?.cancel()
            page()
            pick?.cancel()
            picking = null
            scrolledList = false
            if (position.running && abs(target - position.value) < LANDED) rest()
            val p = position.value
            caught = position.running || p != p.roundToInt().toFloat()
            heading = if (position.running) (target - p).sign.toInt() else 0
            if (position.running) position.stop()
            pressedAt = p
            from = p.roundToInt()
            return
        }
        caught = false
        if (position.value == from.toFloat() && position.value == target.toFloat()) return
        releasing = true
        scope.launch {
            withFrameNanos {}
            if (releasing) release(0f)
        }
    }

    private fun release(velocity: Float) {
        releasing = false
        armed.reset()
        val p = position.value
        val travelled = p - pressedAt
        val flicked = abs(velocity) * height >= flick && abs(travelled) >= FLICK_FROM && travelled * velocity > 0f
        val landing = when {
            flicked -> Landing.FLICKED
            heading != 0 && p == pressedAt -> Landing.KEPT
            else -> Landing.NEAREST
        }
        onRelease(landing)
        val next = when (landing) {
            Landing.KEPT -> target
            Landing.NEAREST -> p.roundToInt()
            Landing.FLICKED -> if (velocity > 0f) ceil(p).toInt() else floor(p).toInt()
        }
        moveTo(next, if ((next - p) * velocity > 0f) velocity else 0f)
    }

    private fun page() {
        if (dissolve.target != 0f) dissolve.settle(0f)
    }

    private fun moveTo(next: Int, velocity: Float = position.velocity) {
        target = next
        position.settle(next.toFloat(), velocity)
        resting?.cancel()
        resting = scope.launch {
            if (position.await().arrived) rest()
        }
    }

    private fun rest() {
        val drawn = position.value
        val step = drawn.roundToInt()
        if (drawn == step.toFloat()) dissolve.follow(0f) else page()
        val room = lane.around(anchor, step) ?: anchor
        if (room != anchor) restPrimed = false
        at = room
        travelled += step
        position.follow(drawn - step)
        crossed = 0
        from = 0
        target = 0
        window = null
        picking = null
        pickedPrimed = false
        if (room != null && room != selected) onSelect(room)
    }

    internal fun pick(room: Key): Boolean {
        val visible = visible
        if (room !in order || visible == null || anchor == null) return false
        if (room == visible) return true
        page()
        pickedPrimed = primed()
        reach(room)?.let { step ->
            from = position.value.roundToInt()
            moveTo(step)
            return true
        }
        val dir = if (order.indexOf(room) > order.indexOf(visible)) 1 else -1
        val old = lane
        val rest = old.filter { it != room }
        window = rest.toMutableList().apply { add(rest.indexOf(visible) + if (dir > 0) 1 else 0, room) }
        rebase(old, lane)
        picking = room
        pick?.cancel()
        pick = scope.launch {
            withTimeoutOrNull(PickWait) { snapshotFlow { arrives(room) }.first { it } }
            val step = reach(room)
            if (step == null) {
                jump(room)
                onSelect(room)
                return@launch
            }
            from = position.value.roundToInt()
            moveTo(step)
        }
        return true
    }

    private fun jump(room: Key?) {
        dissolve.follow(0f)
        resting?.cancel()
        pick?.cancel()
        window = null
        picking = null
        pickedPrimed = false
        restPrimed = false
        at = room
        position.follow(0f)
        crossed = 0
        from = 0
        target = 0
    }

    private fun reach(room: Key): Int? {
        val at = at ?: return null
        if (room == lane.around(at, target)) return target
        return (-2..2).firstOrNull { lane.around(at, it) == room && abs(it - position.value) < 2f }
    }

    private val moving: Boolean get() = pressed || position.running || position.value != 0f

    internal fun want(selected: Key?, next: List<Key> = order) {
        val joins = selected !in order && selected in next && anchor in next
        val room = if (joins) this.selected else selected
        if (wanted != room) wanted = room
    }

    internal fun leaving() {
        val room = visible ?: return
        if (moving && room != selected) onSelect(room)
    }

    private fun reorder(next: List<Key>) {
        val old = lane
        order = next
        window = null
        picking = null
        pick?.cancel()
        rebase(old, next)
    }

    private fun rebase(old: List<Key>, next: List<Key>) {
        val at = at ?: return
        if (old.isEmpty() || !moving) return
        val shift = visibleStep
        val room = old.around(at, shift)?.takeIf { it in next } ?: return
        val heading = old.around(at, target)
        val velocity = position.velocity
        val running = position.running
        this.at = room
        crossed -= shift
        travelled += shift
        from -= shift
        position.follow(position.value - shift)
        target = (-2..2).firstOrNull { next.around(room, it) == heading } ?: 0
        if (running) moveTo(target, velocity)
    }

    internal fun sync(order: List<Key>, selected: Key?) {
        if (wanted != selected) wanted = selected
        if (this.order.isNotEmpty()) arrivals += order - this.order.toSet()
        arrivals.retainAll(order.toSet())
        if (order != this.order) reorder(order)
        if (at != null && at !in order) jump(selected)
        if (selected == this.selected) return
        this.selected = selected
        val firstShown = arrivals.remove(selected)
        if (!firstShown) fabDip.lift()
        val at = at
        if (selected == null || at == null) {
            jump(selected)
            return
        }
        val step = reach(selected)
        if (step == null) {
            jump(selected)
            return
        }
        if (step == target) return
        if (firstShown && !moving) dissolve.follow(1f) else page()
        from = position.value.roundToInt()
        moveTo(step)
    }

    internal fun step(dir: Int) {
        if (lane.around(anchor, dir) == null) return
        page()
        edgeNotches = 0f
        val p = position.value
        from = p.roundToInt()
        moveTo((target + dir).coerceIn(floor(p).toInt() - 1, ceil(p).toInt() + 1))
    }

    internal fun wheel(delta: Float) {
        notches = if (notches * delta < 0) delta else notches + delta
        if (abs(notches) < 1f) return
        step(notches.sign.toInt())
        notches = 0f
    }

    internal fun wheelPastEnd(delta: Float) {
        val dir = delta.sign.toInt()
        edgeIdle?.cancel()
        edgeIdle = scope.launch {
            delay(EdgeIdle)
            edgeNotches = 0f
            edgeStepped = 0
        }
        if (edgeStepped == dir) return
        edgeStepped = 0
        val scroll = scroll
        val blocked = if (delta > 0) scroll?.canScrollForward != true else scroll?.canScrollBackward != true
        if (!blocked || lane.around(anchor, 1) == null) return
        edgeNotches = if (edgeNotches * delta < 0) delta else edgeNotches + delta
        if (abs(edgeNotches) < EDGE_NOTCHES) return
        step(dir)
        edgeStepped = dir
    }
}

@Composable
fun rememberRoomSwipe(): RoomSwipe {
    val scope = rememberCoroutineScope()
    val claims = cardAmbient().claims
    return remember(claims) { RoomSwipe(scope, claims) }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun RoomSwipe(
    order: List<Key>,
    selected: () -> Key?,
    onSelect: (Key) -> Unit,
    hint: @Composable (Key) -> Unit,
    hintBottom: Dp = 0.dp,
    hintFab: Dp? = null,
    swipe: RoomSwipe = rememberRoomSwipe(),
    content: @Composable () -> Unit,
) {
    val haptics = rememberHaptics()
    val flick = with(LocalDensity.current) { SwipeFling.toPx() }
    DisposableEffect(swipe) { onDispose { swipe.leaving() } }
    SideEffect {
        swipe.onSelect = onSelect
        swipe.haptics = haptics
        swipe.flick = flick
    }
    SelectedRoom(swipe, order, selected)
    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { swipe.outer = it }
            .trackPointer(swipe)
            .nestedScroll(swipe.connection)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || !event.isCtrlPressed) return@onKeyEvent false
                when (event.key) {
                    KeyboardKey.PageDown -> swipe.step(1)
                    KeyboardKey.PageUp -> swipe.step(-1)
                    else -> return@onKeyEvent false
                }
                true
            },
    ) {
        CompositionLocalProvider(LocalRoomSwipe provides swipe) { content() }
        PullHints(swipe, hint, hintBottom, hintFab)
    }
}

@Composable
private fun SelectedRoom(swipe: RoomSwipe, order: List<Key>, selected: () -> Key?) {
    val room = selected()
    swipe.want(room, order)
    SideEffect { swipe.sync(order, room) }
}

@Composable
private fun PullHints(swipe: RoomSwipe, hint: @Composable (Key) -> Unit, bottom: Dp, fab: Dp?) {
    for (side in rememberFed(swipe) { swipe.pillSides }) key(side) { PullHint(swipe, side, hint, bottom, fab) }
}

fun Modifier.hiddenWhileHinting(swipe: RoomSwipe) = layout { measurable, constraints ->
    val ring = FabRingOutset.roundToPx()
    val placeable = measurable.measure(constraints.offset(2 * ring, 2 * ring))
    layout(constraints.constrainWidth(placeable.width - 2 * ring), constraints.constrainHeight(placeable.height - 2 * ring)) {
        placeable.place(-ring, -ring)
    }
}.graphicsLayer {
    alpha = swipe.fabShown
    scaleX = lerp(FAB_BACK_SCALE, 1f, swipe.fabShown)
    scaleY = scaleX
}.padding(FabRingOutset)

private val FabRingOutset = (FabRingSize - ClipFabSize) / 2

@Composable
internal fun Modifier.roomDrumBounds(): Modifier {
    val swipe = LocalRoomSwipe.current ?: return this
    return onGloballyPositioned { swipe.drum = it }
}

internal fun List<Key>.pagesAround(visible: Key): List<Key> = listOfNotNull(around(visible, -1), visible, around(visible, 1)).distinct()

internal fun List<Key>.around(selected: Key?, step: Int): Key? {
    val at = indexOf(selected)
    if (at < 0 || size < 2) return null
    return this[(at + step).mod(size)]
}

private fun Modifier.trackPointer(swipe: RoomSwipe): Modifier = pointerInput(swipe) {
    val finger = FingerDrag()
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type != PointerEventType.Scroll) {
                if (swipe.dragging) event.changes.forEach { if (it.changedToDown()) it.consume() }
                finger.track(event, viewConfiguration.touchSlop, moving = swipe.scroll?.isScrollInProgress == true)
                swipe.fingerDragged = finger.dragged
                swipe.pressed(event.changes.any { it.pressed })
                continue
            }
            val change = event.changes.firstOrNull() ?: continue
            val delta = change.wheelNotches.y
            if (change.isConsumed || delta == 0f) continue
            if (swipe.inDrum(change.position)) {
                change.consume()
                swipe.wheel(delta)
            } else if (!swipe.overStage(change.position)) {
                swipe.wheelPastEnd(delta)
            }
        }
    }
}
