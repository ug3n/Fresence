package app.fresence.card.cat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.fresence.card.motion.PropPose
import kotlin.math.PI
import kotlin.math.cos

private const val PAWS_WEIGHT = 1.2f
private const val PAWS_LAND = 2f
private const val SITTING_WEIGHT = 1.4f
private const val GROOVE_WEIGHT = 0.9f
private const val FLINCH = 1.6f
private const val NANOS_PER_MS = 1_000_000L
private const val LONGEST_GAP = 64 * NANOS_PER_MS
private const val TAP_TAIL_MS = 500
private const val FACE_OUT = 8f
private const val TAIL_MS = 660f
private const val GROOVE_MS = 700f
internal const val QUICK_LEAVE_MS = 220
internal const val LONGEST_VISIT_MS = 30_000
internal const val MUSIC_BEAT_MS = 517

internal interface CatPlace {
    fun isFree(seat: Int): Boolean

    fun aim(seat: Int, at: Offset): Offset?
}

internal class SeatTile {
    private val sink = Wobble(period = 340f, decay = 130f)
    private val lean = Wobble(period = 380f, decay = 190f)
    private var paws = 0f
    private var weight = 0f

    val shift: Float get() = sink.at + weight
    val tilt: Float get() = lean.at

    fun push(by: Float) = sink.kick(by)

    fun tilt(by: Float) = lean.kick(by)

    fun tick(paws: Float, sitting: Float) {
        if (this.paws < 0.5f && paws >= 0.5f) push(PAWS_LAND)
        this.paws = paws
        weight = PAWS_WEIGHT * paws + sitting
        sink.tick()
        lean.tick()
    }
}

internal class Eased(private val lasts: Float) {
    private var from = 0f
    private var to = 0f
    private var ms = 0

    val at: Float get() = from + (to - from) * smooth(ms / lasts)

    fun go(target: Float) {
        if (target == to) return
        from = at
        to = target
        ms = 0
    }

    fun tick() {
        ms++
    }
}

internal fun nod(ms: Int): Float = 0.5f + 0.5f * cos(2 * PI.toFloat() * ms / MUSIC_BEAT_MS)

internal class CatActor(private val aimed: (Offset) -> Offset?) {
    val body = CatBody()
    val prop = PropMotion()
    val tail = Eased(TAIL_MS)
    val groove = Eased(GROOVE_MS)
    var tile = SeatTile()
        private set

    fun aim(at: Offset): Offset? = aimed(at)

    fun moveOver() {
        tile = SeatTile()
    }

    fun flinch() {
        body.blink()
        tile.push(FLINCH)
    }

    fun tick(ms: Int, sits: Boolean) {
        body.tick()
        prop.tick()
        tail.tick()
        groove.tick()
        val sitting = if (sits) (body.up / SEATED).coerceIn(0f, 1f) * SITTING_WEIGHT + GROOVE_WEIGHT * groove.at * nod(ms) else 0f
        tile.tick(body.paws, sitting)
    }
}

internal class CatShot(val pose: Pose, val stance: Stance, val ms: Int, val tail: Float, val groove: Float)

internal class CatVisit(val scene: CatScene, private val place: CatPlace) {
    private val actor = CatActor { place.aim(seat, it) }
    private var stance = scene.first.stance
    private var ms = 0
    private var pending = 0L
    private var tapped: Rect? = null
    private var tappedAt = 0
    private var sunk = 0f

    init {
        scene.first.enters?.let(actor.body::hide)
    }

    var phase: CatPhase by mutableStateOf(CatPhase.Acting(scene, scene.first))
        private set
    var seat = 0
        private set
    var shot = shoot()
        private set
    val shift: Float get() = actor.tile.shift * (1f - sunk)
    val tilt: Float get() = actor.tile.tilt * (1f - sunk)
    val prop: PropPose get() = actor.prop.pose(sunk)
    val scale: Float get() = stance.scale
    val over: Boolean get() = phase == CatPhase.Away && tapTail() == null

    fun sitsOn(seat: Int): Boolean = when (val now = phase) {
        CatPhase.Away -> false
        is CatPhase.Acting -> now.seat == seat
        is CatPhase.Leaving -> now.seat == seat
    }

    fun frame(nanos: Long) {
        pending += nanos.coerceIn(0L, LONGEST_GAP)
        advance((pending / NANOS_PER_MS).toInt())
        pending %= NANOS_PER_MS
    }

    fun advance(by: Int) {
        repeat(by) {
            play()
            ms++
            actor.tick(ms, stance.sits)
            follow()
        }
        shot = shoot()
    }

    fun tapped(at: Rect?) {
        tapped = at
        tappedAt = ms
        val before = phase as? CatPhase.Acting ?: return
        send(CatEvent.Tapped)
        val answered = (phase as? CatPhase.Acting)?.let { it.beat !== before.beat || it.since != before.since } == true
        if (!answered && !before.goingDown && shot.pose.up > FACE_OUT) actor.flinch()
    }

    fun noticed(at: Offset) {
        val acting = phase as? CatPhase.Acting ?: return
        val pose = shot.pose
        if (acting.goingDown || pose.up <= FACE_OUT) return
        actor.flinch()
        actor.body.glance(at - Offset(pose.x, HEAD_TALL / 2 - pose.up))
    }

    fun noLongerFits() = send(CatEvent.NoLongerFits)

    fun disturbed() = send(CatEvent.Disturbed)

    fun tapTail(): Rect? = tapped?.takeIf { ms - tappedAt < TAP_TAIL_MS }

    fun head(edge: Offset, unit: Float): Rect? {
        val pose = shot.pose
        val top = if (pose.up > FACE_OUT) pose.up else pose.up + EARS_TALL
        if (phase !is CatPhase.Acting || top <= FACE_OUT) return null
        val x = edge.x + pose.x * unit
        return Rect(x - HEAD_HALF * unit, edge.y - top * unit, x + HEAD_HALF * unit, edge.y)
    }

    private fun play() {
        val acting = phase as? CatPhase.Acting ?: return
        acting.beat.cues.forEach { if (it.ms == ms - acting.since) it.play(actor) }
    }

    private fun follow() {
        when (val now = phase) {
            CatPhase.Away -> Unit
            is CatPhase.Leaving -> {
                sunk = smooth((ms - now.since) / QUICK_LEAVE_MS.toFloat())
                if (ms - now.since >= QUICK_LEAVE_MS) send(CatEvent.Gone)
            }
            is CatPhase.Acting -> when {
                ms - now.since >= now.beat.lasts -> send(CatEvent.BeatOver(now.beat.then is CatStep.ToNextSeat && place.isFree(now.seat + 1)))
                ms >= LONGEST_VISIT_MS -> noLongerFits()
            }
        }
    }

    private fun send(event: CatEvent) {
        val before = phase as? CatPhase.Acting
        phase = phase.on(event, ms)
        val now = phase as? CatPhase.Acting ?: return
        if (now.beat === before?.beat) return
        if (now.seat != before?.seat) actor.moveOver()
        seat = now.seat
        stance = now.beat.stance
        now.beat.enters?.let(actor.body::hide)
    }

    private fun shoot() = CatShot(actor.body.pose(sunk), stance, ms, actor.tail.at * (1f - sunk), actor.groove.at)
}
