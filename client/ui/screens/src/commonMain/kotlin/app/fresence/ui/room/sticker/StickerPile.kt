package app.fresence.ui.room.sticker

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import app.fresence.ui.room.clip.flying
import app.fresence.ui.room.clip.on
import app.fresence.ui.room.clip.slot
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okio.ByteString
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.tanh

internal const val PILE_STAGGER_MS = 40
internal const val PILE_PROGRESS_REST = 0.0002f
private const val PILE_REST_PX = 0.5f
private const val PILE_REST_DEG = 0.1f
private const val PILE_REST_LISTED = 0.002f
private const val PILE_SPAN_DP = 420f
private const val PILE_EDGE_DP = 10f
private const val PILE_GAP_DP = 8f
private const val PILE_ROW_GAP_DP = 42f
private const val PILE_FRONT_DP = 250f
private const val PILE_FRONT_Y_DP = 205f
private const val PILE_ROW0_Y_DP = 480f
private const val PILE_VIEW_TOP_DP = 395f
private const val PILE_VIEW_BOTTOM_DP = 14f
private const val PILE_TAIL_DP = 30f
private const val PILE_LABEL_GAP_DP = 14f
private const val PILE_FOOT_DP = 72f
private const val PILE_REFUSED_FOOT_DP = 152f
private const val PILE_UPWARD_TOP_DP = 28f
private const val PILE_UPWARD_GAP_DP = 18f
private const val PILE_UPWARD_ROW_GAP_DP = 10f
private const val PILE_COLUMNS = 3
private const val FRONT_TILT = 0.25f
private const val LIST_TILT = 0.35f
private const val BUMP = 0.05f
private const val SLOP_DP = 6f
private const val RUBBER_DP = 10f
private const val FADE_BAND = 0.6f
private const val SEEN_ALPHA = 0.4f
private const val HIT_SHARE = 0.95f
private const val FLING_FRICTION = 1.6f
private const val GRAB_DP = 44f
private const val TEAR_DP = 260f
private const val RESIST = 0.55f
private const val GLUE = 0.3f
private const val TICK_DP = 12f
private const val MIN_FLING = 400f
private const val FLY_REACH = 0.9f
private const val THROW_LEAD_SECONDS = 1f / 120f
private const val FLY_TURN = 30f
private const val FLY_SPIN_BASE = 0.6f
private const val FLY_FLOOR_DP = 1200f
private const val FLY_CAP_DP = 2400f
private const val FADE_DELAY_MS = 260
private const val TICK_TIGHT = 0.4f
private const val TUG_DP = 16f
private const val TUG_SPAN_DP = 120f
private const val LOOSE_FOLLOW = 0.6f
private const val HOMEWARD_COS = 0.7f
private const val SEAT = 0.5f
private const val SEAT_DAMPING = 0.5f
private const val LIFT_REST = 0.001f

internal fun <T> pileArrive(rest: T? = null): SpringSpec<T> = Motion.arrive(rest)

internal class Pose(val centre: Offset, val size: Float, val rotation: Float)

private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

internal fun blend(a: Pose, b: Pose, t: Float) = Pose(a.centre + (b.centre - a.centre) * t, lerpF(a.size, b.size, t), lerpF(a.rotation, b.rotation, t))

internal class PileGrid(val width: Float, val height: Float, private val d: Float, private val upward: Boolean = true, footDp: Float = PILE_FOOT_DP) {
    private val span = min(width / d, PILE_SPAN_DP)
    private val left = (width / d - span) / 2f
    private val cell = (span - 2f * PILE_EDGE_DP - 2f * PILE_GAP_DP) / PILE_COLUMNS
    val cellSide = cell * d
    val frontSide = min(PILE_FRONT_DP, span * 0.64f) * d
    val frontCentre = Offset(width / 2f, if (upward) height - footDp * d - frontSide / 2f else PILE_FRONT_Y_DP * d)
    private val frontTop = frontCentre.y - frontSide / 2f
    val viewTop = (if (upward) PILE_UPWARD_TOP_DP else PILE_VIEW_TOP_DP) * d
    val viewBottom = if (upward) frontTop else height - PILE_VIEW_BOTTOM_DP * d
    val labelY = frontCentre.y + frontSide / 2f + PILE_LABEL_GAP_DP * d

    fun cellCentre(rank: Int): Offset {
        val column = rank % PILE_COLUMNS
        val row = rank / PILE_COLUMNS
        val x = left + PILE_EDGE_DP + cell / 2f + (cell + PILE_GAP_DP) * (if (upward) PILE_COLUMNS - 1 - column else column)
        val y = if (upward) {
            frontTop / d - PILE_UPWARD_GAP_DP - cell / 2f - (cell + PILE_UPWARD_ROW_GAP_DP) * row
        } else {
            PILE_ROW0_Y_DP + (cell + PILE_ROW_GAP_DP) * row
        }
        return Offset(x * d, y * d)
    }

    fun withFoot(footDp: Float) = PileGrid(width, height, d, upward, footDp)

    fun scrollRange(listed: Int): ClosedFloatingPointRange<Float> {
        if (listed <= 0) return 0f..0f
        val last = cellCentre(listed - 1).y
        val reach = (cell / 2f + PILE_TAIL_DP) * d
        return if (upward) (last - reach - viewTop).coerceAtMost(0f)..0f else 0f..(last + reach - viewBottom).coerceAtLeast(0f)
    }

    fun edgeFade(along: Float, band: Float, toFront: Boolean): Float {
        val low = if (toFront && !upward) 1f else ((along - viewTop) / band).coerceIn(0f, 1f)
        val high = if (toFront && upward) 1f else ((viewBottom - along) / band).coerceIn(0f, 1f)
        return low * high
    }

    companion object {
        val None = PileGrid(1f, 1f, 1f)
    }
}

internal enum class PileMode { IDLE, PEEL, RUBBER, SCROLL }

internal class PileTouch(val id: ByteString?, val tip: Boolean) {
    var travelled = 0f
    var armed = false
    var last = Offset.Zero
    var mode = PileMode.IDLE
    var scroll0 = 0f
}

@Stable
internal class PileNote(
    val id: ByteString,
    val tilt: Float,
    val edge: StickerEdge,
    start: Pose,
    listed: Float,
    revealed: Boolean,
    private val tears: () -> Tears,
) {
    val centre = Animatable(start.centre, Offset.VectorConverter)
    val size = Animatable(start.size)
    val rot = Animatable(start.rotation)
    val listed = Animatable(listed)
    val t = Animatable(if (revealed) 1f else 0f)
    val drag = Animatable(Offset.Zero, Offset.VectorConverter)
    val peel = Animatable(Offset.Zero, Offset.VectorConverter)
    val bump = Animatable(0f)
    val pos = Animatable(Offset.Zero, Offset.VectorConverter)
    val turn = Animatable(0f)
    val alpha = Animatable(1f)
    val lift = Animatable(0f)
    var riseAlpha by mutableStateOf<Float?>(null)
    val free: Boolean get() = tears().isTorn(id)
    var freeSize = 0f
    var freeRot = 0f
    var row by mutableStateOf(Pose(Offset.Zero, 1f, 0f))
    var flight: Job? = null
}

@Stable
internal class StickerPile(
    private val scope: CoroutineScope,
    private val motion: MotionScheme,
    private val d: Float,
    private val ids: () -> List<ByteString>,
    private val canTear: (ByteString) -> Boolean = { false },
    private val onTear: suspend (ByteString) -> Boolean = { false },
    private val haptics: () -> Haptics? = { null },
    private val limit: () -> Float = { 1f },
    private val refused: (ByteString) -> Boolean = { false },
    private val onMove: (event: PileEvent, old: PileState, new: PileState) -> Unit = { _, _, _ -> },
    initialOrder: List<ByteString> = emptyList(),
) {
    private var page by mutableStateOf(PileGrid.None)
    var order by mutableStateOf(initialOrder)
    var state: PileState by mutableStateOf(PileState.Open())
        private set
    val flying: List<ByteString> get() = state.tears.flying
    val shown by derivedStateOf { order.filter { it in ids() && !state.tears.isTorn(it) } }
    private val footed by derivedStateOf { if (front()?.let(refused) == true) page.withFoot(PILE_REFUSED_FOOT_DP) else page }
    var grid: PileGrid
        get() = footed
        set(value) {
            page = value
        }
    var revealed = false
        private set
    val scroll = Animatable(0f)
    private val notes = HashMap<ByteString, PileNote>()

    fun note(id: ByteString, tilt: Float, paper: Paper, shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED): PileNote = notes.getOrPut(id) {
        val (pose, listed) = target(id, tilt)
        PileNote(id, tilt, stickerEdge(paper, shape), pose, listed, revealed) { state.tears }
    }

    fun send(event: PileEvent) {
        val old = state
        val new = old.on(event)
        if (new == old) return
        state = new
        onMove(event, old, new)
    }

    fun isBusy() = flying.isNotEmpty() || !state.settled

    fun front(): ByteString? = shown.lastOrNull()

    fun isFront(id: ByteString) = front() == id

    fun listedIds(): List<ByteString> {
        val all = ids()
        return shown.dropLast(1).sortedBy { all.indexOf(it) }
    }

    fun tearable(id: ByteString) = canTear(id)

    private fun scrollRange() = grid.scrollRange(shown.size - 1)

    fun target(id: ByteString, tilt: Float = notes[id]?.tilt ?: 0f): Pair<Pose, Float> {
        if (id == front()) return Pose(grid.frontCentre, grid.frontSide, tilt * FRONT_TILT) to 0f
        val rank = listedIds().indexOf(id).coerceAtLeast(0)
        return Pose(grid.cellCentre(rank), grid.cellSide, tilt * LIST_TILT) to 1f
    }

    fun progress(note: PileNote) = min(note.t.value, limit()).coerceAtLeast(0f)

    fun folded(note: PileNote) = if (note.free) 1f else progress(note)

    fun pose(note: PileNote): Pose {
        if (note.free) return Pose(note.pos.value, note.freeSize, note.freeRot + note.turn.value)
        val slot = Pose(note.centre.value + Offset(0f, -scroll.value) * note.listed.value, note.size.value, note.rot.value)
        val p = blend(note.row, slot, progress(note))
        return Pose(p.centre + note.drag.value, p.size * (1f + BUMP * note.bump.value), p.rotation)
    }

    fun alphaOf(note: PileNote): Float {
        if (note.free) return note.alpha.value
        note.riseAlpha?.let { return lerpF(1f, it, note.listed.value.coerceIn(0f, 1f)) }
        val weight = note.listed.value.coerceIn(0f, 1f) * note.t.value.coerceIn(0f, 1f)
        if (weight == 0f) return 1f
        val (cell, listed) = target(note.id, note.tilt)
        val toFront = listed == 0f
        val along = (if (toFront) note.centre.value.y else cell.centre.y) - scroll.value
        val band = note.size.value * FADE_BAND
        return lerpF(1f, grid.edgeFade(along, band, toFront), weight)
    }

    fun touch(point: Offset): PileTouch {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { scroll.stop() }
        val frontNote = front()?.let { notes[it] }
        val grabbable = state.interactive && !state.tears.sequencing
        val tip = grabbable && frontNote != null && tearable(frontNote.id) && (tipStage(frontNote) - point).getDistance() <= GRAB_DP * d
        val id = if (tip) {
            frontNote.id
        } else {
            shown.asReversed().firstOrNull {
                val note = notes[it] ?: return@firstOrNull false
                val p = pose(note)
                alphaOf(note) > SEEN_ALPHA && (point - p.centre).getDistance() <= p.size / 2f * HIT_SHARE
            }
        }
        return PileTouch(id, tip).also { it.scroll0 = scroll.value }
    }

    fun drag(touch: PileTouch, pull: Offset) {
        val note = touch.id?.let { notes[it] }
        if (!state.interactive || note?.free == true) return
        if (touch.mode == PileMode.IDLE && pull.getDistance() >= SLOP_DP * d) {
            touch.mode = when {
                touch.tip -> PileMode.PEEL
                touch.id != null && isFront(touch.id) -> PileMode.RUBBER
                else -> PileMode.SCROLL
            }
        }
        when (touch.mode) {
            PileMode.PEEL -> note?.let { peelTo(touch, it, pull) }
            PileMode.RUBBER -> note?.let { scope.launch(start = CoroutineStart.UNDISPATCHED) { it.drag.snapTo(rubber(pull)) } }
            PileMode.SCROLL -> scrollTo(touch, pull)
            PileMode.IDLE -> Unit
        }
    }

    fun release(touch: PileTouch, velocity: Offset, cancelled: Boolean = false) {
        val note = touch.id?.let { notes[it] }
        if (note != null && !note.free) {
            if (!cancelled && tearsOnLift(touch, velocity)) return tear(note, touch.last, velocity)
            springBack(touch, note)
        }
        if (!state.interactive || cancelled) return
        when {
            touch.mode == PileMode.IDLE && touch.id == null -> send(PileEvent.Dismissed)
            touch.mode == PileMode.IDLE && note != null -> toFront(note)
            touch.mode == PileMode.SCROLL -> fling(velocity)
        }
    }

    private fun tearsOnLift(touch: PileTouch, velocity: Offset) = touch.armed && state.interactive && !thrownBack(touch.last, velocity)

    private fun springBack(touch: PileTouch, note: PileNote) {
        if (touch.mode == PileMode.RUBBER || touch.mode == PileMode.PEEL) scope.launch { note.drag.animateTo(Offset.Zero, pileArrive()) }
        if (touch.mode == PileMode.PEEL) scope.launch { note.peel.animateTo(Offset.Zero, pileArrive(Offset(PILE_REST_PX, PILE_REST_PX))) }
    }

    fun toFront(note: PileNote) {
        if (state.tears.sequencing) return
        scope.launch {
            note.bump.animateTo(1f, pileArrive())
            note.bump.animateTo(0f, pileArrive())
        }
        if (!isFront(note.id)) order = order.filterNot { it == note.id } + note.id
    }

    fun tipStage(note: PileNote): Offset {
        val p = pose(note)
        return p.centre + turned(note.edge.restTip(p.size) + note.peel.value, p.rotation)
    }

    private fun peelTo(touch: PileTouch, note: PileNote, pull: Offset) {
        val length = pull.getDistance()
        val limit = TEAR_DP * d
        val share = (length / limit).coerceIn(0f, 1f)
        val give = RESIST * (1f - GLUE * share * share)
        val held = if (length > limit) pull * (limit / length) else pull
        scope.launch(start = CoroutineStart.UNDISPATCHED) { note.peel.snapTo(turned(held * give, -pose(note).rotation)) }
        scope.launch(start = CoroutineStart.UNDISPATCHED) { note.drag.snapTo(tug(held) + (pull - held) * LOOSE_FOLLOW) }
        val armed = length >= limit
        if (armed != touch.armed) haptics()?.play(if (armed) Haptic.SWIPE_ARMED else Haptic.SWIPE_DISARMED)
        touch.armed = armed
        touch.travelled += (pull - touch.last).getDistance()
        touch.last = pull
        val step = TICK_DP * d * lerpF(1f, TICK_TIGHT, share * share)
        if (touch.travelled >= step) {
            touch.travelled %= step
            if (!armed) haptics()?.play(Haptic.STICKER_PEEL_TICK)
        }
    }

    private fun thrownBack(pull: Offset, velocity: Offset): Boolean {
        val homeward = -(velocity.x * pull.x + velocity.y * pull.y)
        return velocity.getDistance() >= MIN_FLING && homeward >= HOMEWARD_COS * velocity.getDistance() * pull.getDistance()
    }

    private fun tug(pull: Offset): Offset {
        val length = pull.getDistance()
        if (length == 0f) return pull
        return pull * (TUG_DP * d * tanh(length / (TUG_SPAN_DP * d)) / length)
    }

    private fun tear(note: PileNote, pull: Offset, velocity: Offset) {
        val p = pose(note)
        note.freeSize = p.size
        note.freeRot = p.rotation
        val speed = velocity.getDistance()
        val heading = if (speed >= MIN_FLING) velocity / speed else pull / pull.getDistance()
        val pace = speed.coerceIn(FLY_FLOOR_DP * d, FLY_CAP_DP * d)
        val reach = (grid.width + grid.height) * FLY_REACH
        note.flight?.cancel()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            note.pos.snapTo(p.centre)
            note.turn.snapTo(0f)
            note.alpha.snapTo(1f)
            note.drag.snapTo(Offset.Zero)
        }
        send(PileEvent.TearStarted(note.id))
        haptics()?.play(Haptic.STICKER_TORN)
        val spin = FLY_TURN * (if (heading.x == 0f) 1f else heading.x.sign) * (FLY_SPIN_BASE + (speed / (FLY_CAP_DP * d)).coerceAtMost(1f))
        note.flight = scope.launch {
            launch { note.lift.animateTo(1f, Motion.arrive(LIFT_REST)) }
            launch { throwOff(note, p.centre, heading, pace, reach) }
            launch { note.turn.animateTo(spin, Motion.flyOff()) }
            delay(FADE_DELAY_MS.toLong())
            note.alpha.animateTo(0f, motion.slowEffectsSpec())
            send(PileEvent.TearFaded(note.id))
        }
        scope.launch {
            val ok = onTear(note.id)
            send(PileEvent.TearAnswered(note.id, ok))
            if (!ok) restore(note)
        }
        scope.launch {
            val next = front()?.let { notes[it] }
            coroutineScope {
                launch { regroup(rising = next?.id) }
                if (next != null) {
                    next.riseAlpha = alphaOf(next)
                    settle(next.id)
                    next.riseAlpha = null
                    haptics()?.play(Haptic.STICKER_LANDED)
                    scope.launch {
                        next.bump.animateTo(-SEAT, Motion.arrive())
                        next.bump.animateTo(0f, Motion.pendulum(SEAT_DAMPING))
                    }
                }
            }
            send(PileEvent.TearSequenced)
        }
    }

    private suspend fun throwOff(note: PileNote, from: Offset, heading: Offset, pace: Float, reach: Float) {
        val lead = pace * THROW_LEAD_SECONDS
        note.pos.snapTo(from + heading * lead)
        val millis = ((reach - lead) / pace * 1000f).toInt().coerceAtLeast(1)
        note.pos.animateTo(from + heading * reach, Motion.constantPace(millis))
    }

    private fun restore(note: PileNote) {
        note.flight?.cancel()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            note.peel.snapTo(Offset.Zero)
            note.lift.snapTo(0f)
        }
    }

    private fun rubber(pull: Offset): Offset {
        val length = pull.getDistance()
        if (length == 0f) return pull
        val reach = RUBBER_DP * d
        return pull * (reach * tanh(length / reach) / length)
    }

    private fun scrollTo(touch: PileTouch, pull: Offset) {
        val target = (touch.scroll0 - (pull.y - pull.y.sign * SLOP_DP * d)).coerceIn(scrollRange())
        scope.launch(start = CoroutineStart.UNDISPATCHED) { scroll.snapTo(target) }
    }

    private fun fling(velocity: Offset) {
        val range = scrollRange()
        scope.launch {
            scroll.updateBounds(range.start, range.endInclusive)
            scroll.animateDecay(-velocity.y, exponentialDecay(frictionMultiplier = FLING_FRICTION))
        }
    }

    suspend fun regroup(rising: ByteString? = null) = coroutineScope {
        val range = scrollRange()
        shown.forEach { id -> if (id != rising) launch { settle(id) } }
        if (scroll.value !in range) launch { scroll.animateTo(scroll.value.coerceIn(range), pileArrive()) }
    }

    private suspend fun settle(id: ByteString) {
        val note = notes[id] ?: return
        val (pose, listed) = target(id)
        coroutineScope {
            launch { note.centre.animateTo(pose.centre, pileArrive(Offset(PILE_REST_PX, PILE_REST_PX))) }
            launch { note.size.animateTo(pose.size, pileArrive(PILE_REST_PX)) }
            launch { note.rot.animateTo(pose.rotation, pileArrive(PILE_REST_DEG)) }
            launch { note.listed.animateTo(listed, pileArrive(PILE_REST_LISTED)) }
        }
    }

    suspend fun open() {
        revealed = true
        val ids = shown
        coroutineScope {
            ids.forEachIndexed { pos, id ->
                launch {
                    delay(PILE_STAGGER_MS * (ids.lastIndex - pos).toLong())
                    notes[id]?.t?.animateTo(1f, pileArrive(PILE_PROGRESS_REST))
                }
            }
        }
    }

    suspend fun close() {
        val ids = shown
        coroutineScope {
            notes.values.filterNot { it.free }.forEach { note ->
                launch { note.peel.animateTo(Offset.Zero, pileArrive()) }
                launch { note.drag.animateTo(Offset.Zero, pileArrive()) }
            }
            ids.forEachIndexed { pos, id ->
                launch {
                    delay(PILE_STAGGER_MS * pos.toLong())
                    notes[id]?.t?.animateTo(0f, pileArrive(PILE_PROGRESS_REST))
                }
            }
        }
    }

    suspend fun reopen() = coroutineScope {
        notes.values.forEach { launch { it.t.animateTo(1f, pileArrive(PILE_PROGRESS_REST)) } }
    }

    fun take(value: Float) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            notes.values.forEach { it.t.snapTo(min(it.t.value, value)) }
        }
    }

    fun stop() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { notes.values.forEach { it.t.stop() } }
    }
}
