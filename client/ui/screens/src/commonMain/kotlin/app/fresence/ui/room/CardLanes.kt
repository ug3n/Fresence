package app.fresence.ui.room

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.protocol.Key
import app.fresence.ui.platform.laneCount
import app.fresence.ui.platform.laneWidth
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

internal data class LaneSpot(val lane: Int, val top: Int)

internal class LanePacking(val spots: List<LaneSpot>, val height: Int)

internal fun packLanes(
    keys: List<Key>,
    heights: List<Int>,
    laneCount: Int,
    gap: Int,
    held: Map<Key, Int> = emptyMap(),
    aside: Set<Key> = emptySet(),
): LanePacking {
    val bottoms = IntArray(laneCount)
    val besideFirst = if (laneCount > 1) 1 until laneCount else 0 until laneCount
    val spots = keys.mapIndexed { i, key ->
        val lane = held[key]?.takeIf { it < laneCount } ?: (if (key in aside) besideFirst else bottoms.indices).minBy { bottoms[it] }
        LaneSpot(lane, bottoms[lane]).also { bottoms[lane] += heights[i] + gap }
    }
    return LanePacking(closeVacated(spots, held.values), (bottoms.max() - gap).coerceAtLeast(0))
}

private fun closeVacated(spots: List<LaneSpot>, heldLanes: Collection<Int>): List<LaneSpot> {
    val taken = spots.map { it.lane }.toSet()
    val vacated = heldLanes.toSet() - taken
    return spots.map { spot -> spot.copy(lane = spot.lane - vacated.count { it < spot.lane }) }
}

internal fun keptOrder(before: List<Key>, now: List<Key>): Boolean {
    val stayed = now.toSet()
    val known = before.toSet()
    return before.filter { it in stayed } == now.filter { it in known }
}

private class LaneMemory<T>(private val scope: CoroutineScope) {
    val held = LinkedHashMap<Key, Int>()
    var laneCount = 0
    var keys: List<Key> = emptyList()
    val moves = HashMap<Key, Animatable<IntOffset, AnimationVector2D>>()
    val entries = LaneEntries(scope)
    private var last: Map<Key, T> = emptyMap()
    private val exits = LinkedHashMap<Key, Pair<T, Animatable<Float, AnimationVector1D>>>()
    private val exitsDone = mutableIntStateOf(0)

    fun leaving(items: List<T>, keys: List<Key>, leave: (Key) -> Boolean): List<Pair<Key, T>> {
        exitsDone.intValue
        val now = keys.toSet()
        last.filterKeys { it !in now && it !in exits && it in moves && leave(it) }.forEach { (key, item) ->
            val fade = Animatable(1f)
            exits[key] = item to fade
            scope.launch {
                fade.animateTo(0f, Motion.handoffFade)
                exits.remove(key)
                moves.remove(key)
                exitsDone.intValue++
            }
        }
        exits.keys.removeAll(now)
        last = keys.zip(items).toMap()
        return exits.map { (key, exit) -> key to exit.first }
    }

    fun exitAlpha(key: Key): Float = exits[key]?.second?.value ?: 0f
}

internal class LaneEntries(private val scope: CoroutineScope) {
    private val progress = HashMap<Key, Animatable<Float, AnimationVector1D>>()
    private var filled = false

    fun track(keys: List<Key>, wait: Duration, enter: (Key) -> Boolean) {
        progress.keys.retainAll(keys.toSet())
        keys.forEach { key ->
            if (key in progress) return@forEach
            val rises = filled && enter(key)
            val entry = Animatable(if (rises) 0f else 1f)
            progress[key] = entry
            if (rises) {
                scope.launch {
                    delay(wait)
                    entry.animateTo(1f, Motion.settle)
                }
            }
        }
        if (keys.isNotEmpty()) filled = true
    }

    fun entering(key: Key): Boolean = progress[key]?.let { it.isRunning || it.value < 1f } == true

    fun alpha(key: Key): Float = ((progress[key]?.value ?: 1f) / ENTER_FADE_WINDOW).coerceIn(0f, 1f)

    fun rise(key: Key, density: Density): Float = (1f - (progress[key]?.value ?: 1f)) * with(density) { ENTER_RISE.toPx() }
}

private val ENTER_RISE = 24.dp
private val EnterAfterLeave = 160.milliseconds
private const val ENTER_FADE_WINDOW = 0.6f
private const val EXIT_TO_SCALE = 0.94f

private val MoveSpec = Motion.panel(IntOffset.VisibilityThreshold)

@Composable
fun <T> CardLanes(
    items: List<T>,
    keyOf: (T) -> Key,
    minLaneWidth: Dp,
    gap: Dp,
    animateMoves: Boolean,
    modifier: Modifier = Modifier,
    maxLanes: Int = Int.MAX_VALUE,
    enter: (Key) -> Boolean = { true },
    leave: (Key) -> Boolean = { false },
    aside: (T) -> Boolean = { false },
    card: @Composable (T) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val memory = remember { LaneMemory<T>(scope) }
    val held = memory.held
    val moves = memory.moves
    val keys = items.map(keyOf)
    val leaving = memory.leaving(items, keys, leave)
    val besideFirst = items.filter(aside).map(keyOf).toSet()
    val composed = keys.zip(items) + leaving
    Layout({ composed.forEach { (cardKey, item) -> key(cardKey) { card(item) } } }, modifier) { all, constraints ->
        val measurables = all.take(keys.size)
        val gapPx = gap.roundToPx()
        val lanes = laneCount(constraints.maxWidth, minLaneWidth.roundToPx(), gapPx, maxLanes)
        val laneWidth = laneWidth(constraints.maxWidth, lanes, gapPx)
        val placeables = measurables.map { it.measure(Constraints.fixedWidth(laneWidth)) }
        val hold = lanes == memory.laneCount && keptOrder(held.keys.toList(), keys)
        val packing = packLanes(keys, placeables.map { it.height }, lanes, gapPx, if (hold) held.toMap() else emptyMap(), besideFirst)
        memory.laneCount = lanes
        held.clear()
        keys.forEachIndexed { i, k -> held[k] = packing.spots[i].lane }
        moves.keys.retainAll(keys.toSet() + leaving.map { it.first })
        val exiting = all.drop(keys.size).map { it.measure(Constraints.fixedWidth(laneWidth)) }
        memory.entries.track(keys, if (leaving.isEmpty()) Duration.ZERO else EnterAfterLeave, enter)
        val membersChanged = keys != memory.keys
        memory.keys = keys
        layout(constraints.maxWidth, packing.height) {
            placeables.forEachIndexed { i, placeable ->
                val spot = packing.spots[i]
                val target = IntOffset(spot.lane * (laneWidth + gapPx), spot.top)
                val move = moves.getOrPut(keys[i]) { Animatable(target, IntOffset.VectorConverter) }
                if (move.targetValue != target) scope.launch { if (animateMoves || membersChanged) move.animateTo(target, MoveSpec) else move.snapTo(target) }
                val at = if (animateMoves || move.isRunning) move.value else target
                if (memory.entries.entering(keys[i])) {
                    placeable.placeWithLayer(at) {
                        alpha = memory.entries.alpha(keys[i])
                        translationY = memory.entries.rise(keys[i], this)
                    }
                } else {
                    placeable.place(at)
                }
            }
            exiting.forEachIndexed { i, placeable ->
                val key = leaving[i].first
                val at = moves[key]?.value ?: return@forEachIndexed
                placeable.placeWithLayer(at, zIndex = -1f) {
                    val shown = memory.exitAlpha(key)
                    alpha = shown
                    scaleX = lerp(EXIT_TO_SCALE, 1f, shown)
                    scaleY = scaleX
                }
            }
        }
    }
}
