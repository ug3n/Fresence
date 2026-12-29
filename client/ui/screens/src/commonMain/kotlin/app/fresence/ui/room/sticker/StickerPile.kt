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
import app.fresence.card.sticker.StickerMechanic
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.theme.Motion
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
private const val PEEL_TRAVEL = 0.62f
private const val PEEL_ARMED_POP = 0.1f
private const val PEEL_SWAY = 38f
private const val PEEL_SWAY_FROM_DP = 60f
private const val TICK_DP = 12f
private const val MIN_FLING = 400f
private const val FLY_REACH = 0.9f
private const val THROW_LEAD_SECONDS = 1f / 120f
private const val FLY_TURN = 7.5f
private const val FLY_SPIN_BASE = 0.6f
private const val FLY_FLOOR_DP = 1200f
private const val FLY_CAP_DP = 2400f
private const val FADE_DELAY_MS = 260
private const val TICK_TIGHT = 0.4f
private const val TUG_DP = 16f
private const val TUG_SPAN_DP = 120f
private const val DISARM_SHARE = 0.8f
private const val HOMEWARD_COS = 0.7f
private const val SCATTER_AFTER_MS = 500
private const val GATHER_TAP_MS = 300
private const val LIFT_REST = 0.001f

internal fun CoroutineScope.launchAfter(millis: Int, block: suspend CoroutineScope.() -> Unit): Job = launch {
    delay(millis.toLong())
    block()
}

internal fun <T> pileArrive(rest: T? = null): SpringSpec<T> = Motion.arrive(rest)

internal class Pose(val centre: Offset, val size: Float, val rotation: Float)

private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

internal fun blend(a: Pose, b: Pose, t: Float) = Pose(a.centre + (b.centre - a.centre) * t, lerpF(a.size, b.size, t), lerpF(a.rotation, b.rotation, t))

internal enum class PileMode { IDLE, PEEL, RUBBER, SCROLL }

internal class PileTouch(val id: ByteString?, val tip: Boolean) {
    var travelled = 0f
    var armed = false
    var last = Offset.Zero
    var mode = PileMode.IDLE
    var scroll0 = 0f
    var hold: Job? = null
    var squeezed = false
    var played = false
    var deskAt: Offset? = null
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
    val depth = Animatable(0f)
    val sway = Animatable(0f)
    val pop = Animatable(0f)
    val bump = Animatable(0f)
    val pos = Animatable(Offset.Zero, Offset.VectorConverter)
    val turn = Animatable(0f)
    val alpha = Animatable(1f)
    val lift = Animatable(0f)
    val squash = Animatable(0f)
    val squeeze = Animatable(1f)
    val body = DeskBody()
    val home = DeskReturn()
    var riseAlpha by mutableStateOf<Float?>(null)
    val free: Boolean get() = tears().isTorn(id)
    var freeSize = 0f
    var freeRot = 0f
    var row by mutableStateOf(Pose(Offset.Zero, 1f, 0f))
    var flight: Job? = null

    fun peel(): Offset = turned(edge.dir * -(depth.value * (1f + PEEL_ARMED_POP * pop.value)), sway.value)

    fun CoroutineScope.unfold() {
        launch { depth.animateTo(0f, pileArrive(PILE_REST_PX)) }
        launch { sway.animateTo(0f, pileArrive(PILE_REST_DEG)) }
        launch { pop.animateTo(0f, pileArrive()) }
    }

    suspend fun flatten() {
        depth.snapTo(0f)
        sway.snapTo(0f)
        pop.snapTo(0f)
    }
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
    private val acted: (ByteString) -> Boolean = { false },
    private val onTap: (ByteString) -> Unit = {},
    private val onMove: (event: PileEvent, old: PileState, new: PileState) -> Unit = { _, _, _ -> },
    initialOrder: List<ByteString> = emptyList(),
) {
    private var page by mutableStateOf(PileGrid.None)
    var order by mutableStateOf(initialOrder)
    var state: PileState by mutableStateOf(PileState.Open())
        private set
    val flying: List<ByteString> get() = state.tears.flying
    val shown by derivedStateOf { order.filter { it in ids() && !state.tears.isTorn(it) } }
    private val footed by derivedStateOf { if (front()?.let(acted) == true) page.withFoot(PILE_ACTIONS_FOOT_DP) else page }
    var grid: PileGrid
        get() = footed
        set(value) {
            page = value
        }
    var revealed = false
        private set
    val scroll = Animatable(0f)
    private val notes = HashMap<ByteString, PileNote>()
    private val desk = PileDesk(scope, d, { grid }, { shown.mapNotNull { notes[it] } }, ::resting, ::progress, haptics)
    private val poke = PilePoke(scope, haptics)
    val poking: Boolean get() = poke.busy
    val deskBusy: Boolean get() = desk.busy

    fun note(id: ByteString, tilt: Float, shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED, mechanic: StickerMechanic? = null): PileNote =
        notes.getOrPut(id) {
            val (pose, listed) = target(id, tilt)
            PileNote(id, tilt, stickerEdge(shape, mechanic), pose, listed, revealed) { state.tears }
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

    fun pose(note: PileNote): Pose = when {
        note.free -> Pose(note.pos.value, note.freeSize, note.freeRot + note.turn.value)
        note.body.on -> note.body.pose()
        else -> note.home.added(resting(note), progress(note))
    }

    private fun resting(note: PileNote): Pose {
        val slot = Pose(note.centre.value + Offset(0f, -scroll.value) * note.listed.value, note.size.value, note.rot.value)
        val p = blend(note.row, slot, progress(note))
        return Pose(p.centre + note.drag.value, p.size * (1f + BUMP * note.bump.value), p.rotation)
    }

    fun layer(note: PileNote, at: Int, top: Boolean): Int = when {
        note.free -> notes.size + shown.size
        state.scattered || desk.regathering -> desk.layer(note.id)
        else -> at + if (top) shown.size else 0
    }

    fun labelShare(): Float {
        val front = front()?.let { notes[it] } ?: return 1f
        if (!front.body.on && !desk.regathering) return 1f
        return ((pose(front).size - DESK_SIZE_DP * d) / (grid.frontSide - DESK_SIZE_DP * d)).coerceIn(0f, 1f)
    }

    fun alphaOf(note: PileNote): Float {
        if (note.free) return note.alpha.value
        if (note.body.on) return 1f
        val away = (note.home.away(progress(note)) / (DESK_AWAY_DP * d)).coerceIn(0f, 1f)
        return lerpF(gridAlpha(note), 1f, away)
    }

    private fun gridAlpha(note: PileNote): Float {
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
        if (state.scattered) return touchDesk(point)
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
        return PileTouch(id, tip).also {
            it.scroll0 = scroll.value
            if (id == null) it.scatterWhenHeld() else pokeFront(it, id)
        }
    }

    private fun touchDesk(point: Offset): PileTouch {
        val note = desk.hit(point)
        return PileTouch(note?.id, tip = false).also { touch ->
            touch.deskAt = point
            if (note != null) {
                desk.grab(note, point)
            } else {
                touch.hold = scope.launchAfter(GATHER_TAP_MS) { touch.played = true }
            }
        }
    }

    private fun PileTouch.scatterWhenHeld() {
        hold = scope.launchAfter(SCATTER_AFTER_MS) { played = scatter() }
    }

    private fun scatter(): Boolean {
        if (!state.interactive || state.scattered || shown.isEmpty()) return false
        send(PileEvent.Scattered)
        if (!state.scattered) return false
        desk.scatter()
        return true
    }

    fun shake(heading: Offset) {
        if (!scatter() && state.scattered) desk.shake(heading)
    }

    private fun regather() {
        send(PileEvent.Gathered)
        desk.regather()
    }

    fun leaveDesk() {
        send(PileEvent.Gathered)
        desk.handToRow(notes.values)
    }

    private fun pokeFront(touch: PileTouch, id: ByteString) {
        if (!state.interactive || state.tears.sequencing || !isFront(id)) return
        notes[id]?.let { note -> poke.start(touch, note, held = { state.interactive && !note.free }) }
    }

    private fun letGo(touch: PileTouch) = poke.end(touch, touch.id?.let { notes[it] })

    private fun dragDesk(touch: PileTouch, from: Offset, pull: Offset) {
        val note = touch.id?.let { notes[it] }
        if (note != null) {
            desk.follow(note, from + pull)
        } else if (pull.getDistance() >= SLOP_DP * d) {
            touch.mode = PileMode.SCROLL
            letGo(touch)
        }
    }

    private fun modeOf(touch: PileTouch) = when {
        touch.tip -> PileMode.PEEL
        touch.id != null && isFront(touch.id) -> PileMode.RUBBER
        else -> PileMode.SCROLL
    }

    private fun releaseDesk(touch: PileTouch, cancelled: Boolean) {
        letGo(touch)
        val note = touch.id?.let { notes[it] }
        if (note != null) {
            desk.drop(note)
        } else if (state.scattered && touch.mode == PileMode.IDLE && !touch.played && !cancelled) {
            regather()
        }
    }

    fun drag(touch: PileTouch, pull: Offset) {
        touch.deskAt?.let { return dragDesk(touch, it, pull) }
        val note = touch.id?.let { notes[it] }
        if (!takesTouches() || note?.free == true) return
        if (touch.mode == PileMode.IDLE && pull.getDistance() >= SLOP_DP * d) {
            touch.mode = modeOf(touch)
            letGo(touch)
        }
        when (touch.mode) {
            PileMode.PEEL -> note?.let { peelTo(touch, it, pull) }
            PileMode.RUBBER -> note?.let { scope.launch(start = CoroutineStart.UNDISPATCHED) { it.drag.snapTo(rubber(pull)) } }
            PileMode.SCROLL -> scrollTo(touch, pull)
            PileMode.IDLE -> Unit
        }
    }

    fun release(touch: PileTouch, velocity: Offset, cancelled: Boolean = false) {
        if (touch.deskAt != null) return releaseDesk(touch, cancelled)
        letGo(touch)
        val note = touch.id?.let { notes[it] }
        if (note != null && !note.free) {
            if (!cancelled && tearsOnLift(touch, velocity)) return tear(note, touch.last, velocity)
            springBack(touch, note)
        }
        if (!takesTouches() || touch.played || cancelled) return
        if (touch.mode == PileMode.SCROLL) {
            fling(velocity)
        } else if (touch.mode == PileMode.IDLE) {
            tap(note)
        }
    }

    private fun takesTouches() = state.interactive && !state.scattered

    private fun tap(note: PileNote?) {
        if (note == null) {
            send(PileEvent.Dismissed)
        } else if (!isFront(note.id)) {
            toFront(note)
        } else {
            onTap(note.id)
        }
    }

    private fun tearsOnLift(touch: PileTouch, velocity: Offset) = touch.armed && takesTouches() && !thrownBack(touch.last, velocity)

    private fun springBack(touch: PileTouch, note: PileNote) {
        if (touch.mode == PileMode.RUBBER || touch.mode == PileMode.PEEL) scope.launch { note.drag.animateTo(Offset.Zero, pileArrive()) }
        if (touch.mode == PileMode.PEEL) {
            scope.launch { note.lift.animateTo(0f, pileArrive(LIFT_REST)) }
            with(note) { scope.unfold() }
        }
    }

    fun toFront(note: PileNote) {
        if (state.tears.sequencing || state.scattered) return
        scope.launch {
            note.bump.animateTo(1f, pileArrive())
            note.bump.animateTo(0f, pileArrive())
        }
        if (!isFront(note.id)) order = order.filterNot { it == note.id } + note.id
    }

    fun tipStage(note: PileNote): Offset {
        val p = pose(note)
        return p.centre + turned(note.edge.restTip(p.size) + note.peel(), p.rotation)
    }

    private fun peelTo(touch: PileTouch, note: PileNote, pull: Offset) {
        val length = pull.getDistance()
        val limit = TEAR_DP * d
        val share = (length / limit).coerceIn(0f, 1f)
        val pose = pose(note)
        val inward = -note.edge.dir
        val local = turned(pull, -pose.rotation)
        val aside = if (length == 0f) 0f else (inward.x * local.y - inward.y * local.x) / length
        val sway = PEEL_SWAY * aside * (length / (PEEL_SWAY_FROM_DP * d)).coerceAtMost(1f)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { note.depth.snapTo(PEEL_TRAVEL * pose.size * (1f - (1f - share) * (1f - share))) }
        scope.launch(start = CoroutineStart.UNDISPATCHED) { note.sway.animateTo(sway, Motion.peelSway) }
        scope.launch(start = CoroutineStart.UNDISPATCHED) { note.drag.snapTo(tug(pull)) }
        val armed = length >= if (touch.armed) limit * DISARM_SHARE else limit
        if (armed != touch.armed) {
            haptics()?.play(if (armed) Haptic.SWIPE_ARMED else Haptic.SWIPE_DISARMED)
            val held = if (armed) 1f else 0f
            scope.launch { note.pop.animateTo(held, Motion.peelArm) }
            scope.launch { note.lift.animateTo(held, pileArrive(LIFT_REST)) }
        }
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
            with(note) { unfold() }
            launchAfter(FADE_DELAY_MS) {
                note.alpha.animateTo(0f, motion.slowEffectsSpec())
                send(PileEvent.TearFaded(note.id))
            }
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
            note.flatten()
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
        desk.admitNew()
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
        notes.values.forEach { it.home.holdFull() }
        val ids = shown
        coroutineScope {
            ids.forEachIndexed { pos, id ->
                launchAfter(PILE_STAGGER_MS * (ids.lastIndex - pos)) {
                    notes[id]?.t?.animateTo(1f, pileArrive(PILE_PROGRESS_REST))
                }
            }
        }
    }

    suspend fun close() {
        val ids = shown
        desk.handToRow(notes.values)
        coroutineScope {
            notes.values.filterNot { it.free }.forEach { note ->
                launch { note.squeeze.animateTo(1f, Motion.pokeRelease) }
                with(note) { unfold() }
                launch { note.drag.animateTo(Offset.Zero, pileArrive()) }
            }
            ids.forEachIndexed { pos, id ->
                launchAfter(PILE_STAGGER_MS * pos) {
                    notes[id]?.t?.animateTo(0f, pileArrive(PILE_PROGRESS_REST))
                }
            }
        }
    }

    suspend fun reopen() = coroutineScope {
        notes.values.forEach { note ->
            launch {
                note.t.animateTo(1f, pileArrive(PILE_PROGRESS_REST))
                desk.landAll(note)
            }
        }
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
