package app.fresence.card.media

import androidx.compose.animation.core.SpringSpec
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.tile.SeriesItem
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.position
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import app.fresence.uikit.theme.restingWithin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal val StripThumb = 40.dp
internal val StripThumbWide = 60.dp
private val StripGap = 4.dp
private const val STRIP_REST = 0.02f
private val Coast = Motion.tileStrip.restingWithin(STRIP_REST)
private val CoastSeconds = 1f / sqrt(Coast.stiffness)

internal fun stripLength(count: Int): Dp = if (count == 0) 0.dp else (StripThumb + StripGap) * count - StripGap + StripThumbWide - StripThumb

internal class StripShift(val at: Int, val slots: Float)

internal class StripRow(private val count: Int, private val room: Float, density: Density) {
    private val thumb = with(density) { StripThumb.toPx() }
    private val wide = with(density) { StripThumbWide.toPx() }
    private val gap = with(density) { StripGap.toPx() }
    private val pitch = thumb + gap
    private val length = with(density) { stripLength(count).toPx() }
    private val last = (count - 1).coerceAtLeast(0)
    private val scrolls = length > room

    fun grown(at: Int, position: Float): Float = (1f - abs(position - at)).coerceIn(0f, 1f)

    fun posts(dx: Float): Float = if (scrolls) -dx / pitch else dx / pitch

    fun cell(at: Int, position: Float, shift: StripShift? = null): Rect {
        val pushed = if (shift != null && at >= shift.at) shift.slots * pitch else 0f
        val left = start(position, shift) + reach(at, position) + pushed
        return Rect(left, 0f, left + width(at, position), thumb)
    }

    fun hole(position: Float, shift: StripShift): Rect {
        val left = start(position, shift) + reach(shift.at, position)
        return Rect(left, 0f, left + thumb * shift.slots, thumb)
    }

    fun at(x: Float, position: Float): Int = (0..last).firstOrNull { x < cell(it, position).right + gap / 2 } ?: last

    fun seen(position: Float): IntRange {
        val first = (-start(position, null) / pitch).toInt() - 1
        return first.coerceIn(0, last)..(first + (room / pitch).toInt() + 3).coerceIn(0, last)
    }

    private fun width(at: Int, position: Float) = lerp(thumb, wide, grown(at, position))

    private fun reach(at: Int, position: Float): Float {
        val low = position.toInt()
        val before = (if (low < at) grown(low, position) else 0f) + if (low + 1 < at) grown(low + 1, position) else 0f
        return at * pitch + before * (wide - thumb)
    }

    private fun start(position: Float, shift: StripShift?): Float {
        val whole = length + (shift?.slots ?: 0f) * pitch
        if (whole <= room) return (room - whole) / 2
        val low = position.toInt().coerceIn(0, last)
        val high = (low + 1).coerceAtMost(last)
        val middle = lerp(middle(low, position), middle(high, position), position - low)
        return (room / 2 - middle).coerceIn(room - whole, 0f)
    }

    private fun middle(at: Int, position: Float) = reach(at, position) + width(at, position) / 2
}

@Stable
internal class PostReel(private val viewer: MediaViewerState, private val friend: TileSite, private val scope: CoroutineScope, private val haptics: Haptics) {
    private val hand = Settle(0f, scope, Coast)
    private val lead = Settle(0f, scope, Motion.panel(STRIP_REST))
    private val change = Settle(0f, scope, Motion.panel(STRIP_REST))
    private var coasting: Job? = null
    private var leads by mutableStateOf(false)
    private var turnsPages by mutableStateOf(false)
    private var fingerDown by mutableStateOf(false)
    private var changedAt by mutableIntStateOf(0)
    private var held = emptyList<SeriesItem>()
    private var leaving by mutableStateOf<SeriesItem?>(null)

    private val last get() = viewer.postsOf(friend).lastIndex.coerceAtLeast(0).toFloat()

    private val paged get() = viewer.within(friend, viewer.position).coerceIn(0f, last)

    val heading: Int get() = viewer.within(friend, viewer.heading.toFloat()).roundToInt().coerceIn(0, last.toInt())

    private fun pageOfPost(at: Int): Int = viewer.heading + at - viewer.within(friend, viewer.heading.toFloat()).roundToInt()

    val position: Float get() = (if (leads) hand.value else paged + lead.value).coerceIn(0f, last)

    val scrubbing: Boolean by derivedStateOf { leads && turnsPages && (fingerDown || abs(hand.value - hand.target) >= 0.5f) }

    val gone: SeriesItem? by derivedStateOf { leaving?.takeIf { change.value > 0f } }

    val shift: StripShift?
        get() = change.value.let { slots ->
            when {
                slots == 0f -> null
                leaving != null -> StripShift(changedAt, slots)
                else -> StripShift(changedAt + 1, slots)
            }
        }

    fun presence(id: String): Float = when {
        leaving?.id == id -> change.value.coerceIn(0f, 1f)
        leaving == null && held.getOrNull(changedAt)?.id == id -> (1f + change.value).coerceIn(0f, 1f)
        else -> 1f
    }

    fun holeIn(row: StripRow): Rect = shift?.let { row.hole(position, it) } ?: Rect.Zero

    fun shows(items: List<SeriesItem>) {
        val was = held
        held = items
        val left = was.filterNot { item -> items.any { it.id == item.id } }
        val joined = items.filterNot { item -> was.any { it.id == item.id } }
        if (was.isEmpty() || items.isEmpty() || left.size + joined.size != 1) return change.follow(0f)
        leaving = left.singleOrNull()
        changedAt = leaving?.let { was.indexOf(it) } ?: items.indexOf(joined.single())
        change.follow(if (leaving != null) 1f else -1f)
    }

    fun closeUp() {
        if (change.value != 0f) change.settle(0f)
    }

    fun take() {
        val from = position
        coasting?.cancel()
        hand.follow(from)
        leads = true
        turnsPages = true
        fingerDown = true
    }

    fun move(posts: Float) = hand.follow((hand.value + posts).coerceIn(0f, last))

    fun letGo(postsPerSecond: Float) {
        if (!fingerDown) return
        fingerDown = false
        coast((hand.value + postsPerSecond * CoastSeconds).coerceIn(0f, last).roundToInt(), postsPerSecond, Coast)
    }

    fun pick(at: Int) {
        val from = position
        if (abs(at - from) > 1f) {
            hand.follow(from)
            leads = true
            turnsPages = false
            coast(at, 0f, Motion.panel(STRIP_REST))
        }
        viewer.pick(pageOfPost(at))
    }

    // The strip gives way to the pager once it has come to rest, or as soon as the pager leaves the page the strip brought it to.
    private fun coast(to: Int, speed: Float, spec: SpringSpec<Float>) {
        coasting?.cancel()
        hand.settle(to.toFloat(), speed, spec = spec)
        coasting = scope.launch {
            var arrived = false
            snapshotFlow { hand.running to (viewer.within(friend, viewer.position) == to.toFloat()) }.first { (running, there) ->
                val pagedAway = arrived && !there
                arrived = arrived || there
                pagedAway || !running
            }
            lead.follow(position - paged)
            lead.settle(0f)
            leads = false
        }
    }

    suspend fun turnPages() = snapshotFlow { if (leads && turnsPages) position.roundToInt() else null }.filterNotNull().collect { page ->
        if (page == heading) return@collect
        haptics.play(Haptic.SCRUB_STEP)
        viewer.goTo(pageOfPost(page))
    }
}
