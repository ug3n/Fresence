package app.fresence.ui.room.sticker

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okio.ByteString
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private const val DESK_HIT_SHARE = 1.05f
private const val MS_PER_S = 1000f
private const val NANOS_PER_S = 1_000_000_000f
private const val HOME_REST_PX = 0.5f
private const val HOME_REST_DEG = 0.1f

@Stable
internal class DeskReturn {
    private val shift = Animatable(Offset.Zero, Offset.VectorConverter)
    private val size = Animatable(0f)
    private val turn = Animatable(0f)
    private var anchor by mutableStateOf<Float?>(null)
    var flight: Job? = null

    private val settled get() = shift.value == Offset.Zero && size.value == 0f && turn.value == 0f

    fun added(rest: Pose, progress: Float): Pose {
        val k = weight(progress)
        return Pose(rest.centre + shift.value * k, rest.size + size.value * k, rest.rotation + turn.value * k)
    }

    fun away(progress: Float): Float = shift.value.getDistance() * weight(progress)

    fun fadeWith(progress: Float) {
        flight?.cancel()
        if (anchor == null) anchor = progress
    }

    fun holdFull() {
        anchor = null
    }

    suspend fun startFrom(pose: Pose, rest: Pose) {
        shift.snapTo(pose.centre - rest.centre)
        size.snapTo(pose.size - rest.size)
        turn.snapTo(wrapDegrees(pose.rotation - rest.rotation))
    }

    suspend fun clear() {
        shift.snapTo(Offset.Zero)
        size.snapTo(0f)
        turn.snapTo(0f)
        anchor = null
    }

    suspend fun land() {
        if (settled) return
        coroutineScope {
            launch { shift.animateTo(Offset.Zero, Motion.deskReturn(Offset(HOME_REST_PX, HOME_REST_PX))) }
            launch { size.animateTo(0f, Motion.deskReturn(HOME_REST_PX)) }
            launch { turn.animateTo(0f, Motion.deskReturn(HOME_REST_DEG)) }
        }
    }

    private fun weight(progress: Float): Float {
        val from = anchor ?: return 1f
        return if (from <= 0f) 0f else (progress / from).coerceIn(0f, 1f)
    }
}

@Stable
internal class PileDesk(
    private val scope: CoroutineScope,
    private val d: Float,
    private val grid: () -> PileGrid,
    private val notes: () -> List<PileNote>,
    private val resting: (PileNote) -> Pose,
    private val progress: (PileNote) -> Float,
    private val haptics: () -> Haptics?,
) {
    private var layers by mutableStateOf(emptyList<ByteString>())
    private var moving by mutableStateOf(false)
    private var returning by mutableIntStateOf(0)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val world = DeskWorld(d) { haptics()?.play(Haptic.STICKER_DESK_BUMP) }
    private var loop: Job? = null
    private val spread: Boolean get() = loop != null
    val busy: Boolean get() = moving || returning > 0
    val regathering: Boolean get() = returning > 0

    fun layer(id: ByteString): Int = layers.indexOf(id).let { if (it < 0) layers.size else it } + 1

    fun scatter() {
        val fromTop = notes().asReversed()
        layers = notes().map { it.id }
        haptics()?.play(Haptic.STICKER_DESK)
        val targets = deskPoses(fromTop.size, grid(), d)
        val stagger = stagger(fromTop.size) / MS_PER_S
        fromTop.forEachIndexed { rank, note ->
            note.home.flight?.cancel()
            note.body.place(resting(note).let { note.home.added(it, progress(note)) })
            note.body.flyTo(targets[rank], world.clock + rank * stagger)
            note.body.on = true
            scope.launch(start = CoroutineStart.UNDISPATCHED) { note.home.clear() }
        }
        loop = scope.launch { run() }
    }

    fun shake(heading: Offset) {
        world.jolt(bodies(), heading)
        wake.trySend(Unit)
    }

    fun hit(point: Offset): PileNote? {
        val shown = notes().associateBy { it.id }
        return layers.asReversed().mapNotNull { shown[it] }.firstOrNull {
            it.body.on && (point - Offset(it.body.x, it.body.y)).getDistance() <= it.body.radius * DESK_HIT_SHARE
        }
    }

    fun grab(note: PileNote, point: Offset) {
        val b = note.body
        if (b.flying) return
        val c = cos(b.rot)
        val s = sin(b.rot)
        val dx = point.x - b.x
        val dy = point.y - b.y
        b.gx = dx * c + dy * s
        b.gy = -dx * s + dy * c
        b.dragging = true
        layers = layers - note.id + note.id
        haptics()?.play(Haptic.STICKER_DESK_BUMP)
        follow(note, point)
    }

    fun follow(note: PileNote, point: Offset) {
        note.body.fx = point.x
        note.body.fy = point.y
        wake.trySend(Unit)
    }

    fun drop(note: PileNote) {
        note.body.dragging = false
        wake.trySend(Unit)
    }

    fun admitNew() {
        if (!spread) return
        notes().filterNot { it.body.on }.forEach { note ->
            val slot = resting(note)
            note.body.place(Pose(slot.centre, DESK_SIZE_DP * d, slot.rotation))
            note.body.on = true
            layers = layers - note.id + note.id
        }
        wake.trySend(Unit)
    }

    fun regather() {
        val back = notes().asReversed().filter { it.body.on }
        end()
        back.forEachIndexed { rank, note ->
            note.home.flight?.cancel()
            returning++
            note.home.flight =
                scope.launchAfter(stagger(back.size) * rank) { note.home.land() }.also { flight -> flight.invokeOnCompletion { returning-- } }
        }
    }

    fun handToRow(all: Collection<PileNote>) {
        end()
        all.forEach { it.home.fadeWith(progress(it)) }
    }

    suspend fun landAll(note: PileNote) {
        note.home.holdFull()
        returning++
        try {
            note.home.land()
        } finally {
            returning--
        }
    }

    private fun end() {
        if (!spread) return
        haptics()?.play(Haptic.STICKER_DESK)
        loop?.cancel()
        loop = null
        moving = false
        notes().forEach { handOff(it) }
    }

    private fun handOff(note: PileNote) {
        val b = note.body
        if (!b.on) return
        val from = b.pose()
        b.on = false
        b.dragging = false
        scope.launch(start = CoroutineStart.UNDISPATCHED) { note.home.startFrom(from, resting(note)) }
    }

    private fun bodies(): List<DeskBody> = notes().map { it.body }.filter { it.on }

    private fun stagger(count: Int) = min(DESK_STAGGER_MS, DESK_STAGGER_CAP_MS / count.coerceAtLeast(1))

    private suspend fun run() {
        var last = -1L
        while (true) {
            val bodies = bodies()
            if (world.quiet(bodies)) {
                moving = false
                last = -1L
                wake.receive()
                continue
            }
            val now = withFrameNanos { it }
            var left = if (last < 0L) DESK_FIRST_FRAME_S else ((now - last) / NANOS_PER_S).coerceIn(0f, DESK_MAX_FRAME_S)
            last = now
            moving = true
            while (left > 0f) {
                val step = min(left, DESK_MAX_STEP_S)
                world.step(bodies, grid(), step)
                left -= step
            }
        }
    }
}
