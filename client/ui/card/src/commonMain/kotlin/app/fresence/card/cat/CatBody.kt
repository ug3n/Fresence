package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

internal enum class Eyes { OPEN, WIDE, HALF, CLOSED, HAPPY, SQUEEZED }

internal enum class Mouth { FLAT, SMILE, O, WAVY }

internal val PAW_REST = Offset(-23f, 2f)
internal const val UNDER = -34f
internal const val EAR_TIPS = -3f
internal const val EYES_UP = 37f
internal const val CHIN_UP = 47f
internal const val SEATED = 92f

internal data class Look(
    val up: Float = UNDER,
    val x: Float = 0f,
    val lean: Float = 0f,
    val gaze: Offset = Offset.Zero,
    val earL: Float = 0f,
    val earR: Float = 0f,
    val eyes: Eyes = Eyes.OPEN,
    val mouth: Mouth = Mouth.FLAT,
    val paws: Float = 0f,
    val paw: Offset = PAW_REST,
    val squash: Float = 0f,
    val facing: Float = 1f,
)

private class Muscle(val pull: Float, val damping: Float, val lag: Float, val target: (Look) -> Float)

private enum class Part(pull: Float, damping: Float, lag: Float, target: (Look) -> Float) {
    UP(14f, 0.8f, 0.045f, { it.up }),
    X(14f, 0.9f, 0.045f, { it.x }),
    LEAN(11f, 0.75f, 0.06f, { it.lean }),
    GAZE_X(24f, 1f, 0.015f, { it.gaze.x }),
    GAZE_Y(24f, 1f, 0.015f, { it.gaze.y }),
    TURN_X(11f, 0.9f, 0.07f, { it.gaze.x }),
    TURN_Y(11f, 0.9f, 0.07f, { it.gaze.y }),
    EAR_L(17f, 0.6f, 0.03f, { it.earL }),
    EAR_R(17f, 0.6f, 0.03f, { it.earR }),
    PAW_L(13f, 1f, 0.03f, { it.paws }),
    PAW_R(13f, 1f, 0.08f, { it.paws }),
    PAW_X(20f, 0.85f, 0.03f, { it.paw.x }),
    PAW_Y(20f, 0.85f, 0.03f, { it.paw.y }),
    SQUASH(18f, 0.65f, 0.025f, { it.squash }),
    FACING(10f, 1f, 0.05f, { it.facing }),
    ;

    val muscle = Muscle(pull, damping, lag, target)
}

private val muscles = Part.entries.map { it.muscle } +
    Eyes.entries.map { shape -> Muscle(22f, 1f, 0.02f) { if (it.eyes == shape) 1f else 0f } } +
    Mouth.entries.map { shape -> Muscle(18f, 1f, 0.03f) { if (it.mouth == shape) 1f else 0f } }

private val EYES_FROM = Part.entries.size
private val MOUTH_FROM = EYES_FROM + Eyes.entries.size

internal class Pose(private val at: FloatArray, breath: Float, drag: Float, stretch: Float, val shut: Float) {
    private operator fun get(part: Part) = at[part.ordinal]

    val up = this[Part.UP] + breath
    val x = this[Part.X]
    val lean = this[Part.LEAN]
    val gaze = Offset(this[Part.GAZE_X], this[Part.GAZE_Y])
    val turn = Offset(this[Part.TURN_X], this[Part.TURN_Y])
    val earL = this[Part.EAR_L] + drag
    val earR = this[Part.EAR_R] + drag
    val pawL = this[Part.PAW_L].coerceIn(0f, 1f)
    val pawR = this[Part.PAW_R].coerceIn(0f, 1f)
    val paw = Offset(this[Part.PAW_X], this[Part.PAW_Y])
    val squash = this[Part.SQUASH] - stretch
    val facing = this[Part.FACING].coerceIn(0f, 1f)

    fun eyes(shape: Eyes) = at[EYES_FROM + shape.ordinal]

    fun mouth(shape: Mouth) = at[MOUTH_FROM + shape.ordinal]
}

internal const val TICK = 0.001f
private const val EAR_DRAG = 0.0011f
private const val EAR_DRAG_LAG = 0.05f
private const val FULL_STRETCH = 0.3f
private const val STRETCH_SPEED = 260f
private const val BREATH = 0.6f
private const val BREATH_MS = 460f
private const val LONG_AGO = -10_000
private const val GLANCE_MS = 1_100
private const val GLANCE_FULL = 40f

private val Down = Look()

internal class CatBody(start: Look = Look()) {
    private var look = start
    private var pace = 1f
    private val aim = FloatArray(muscles.size)
    private val ease = FloatArray(muscles.size)
    private val goal = FloatArray(muscles.size)
    private val place = FloatArray(muscles.size)
    private val speed = FloatArray(muscles.size)
    private var drag = 0f
    private var ms = 0
    private var blinkedAt = LONG_AGO
    private var glance: Offset? = null
    private var glancedAt = LONG_AGO

    init {
        hide(start)
    }

    val paws: Float get() = place[Part.PAW_L.ordinal].coerceIn(0f, 1f)
    val up: Float get() = place[Part.UP.ordinal]

    fun turn(pace: Float = 1f, change: Look.() -> Look) = aimAt(look.change(), pace)

    fun blink() {
        blinkedAt = ms
    }

    fun glance(towards: Offset) {
        glance = towards / maxOf(towards.getDistance(), GLANCE_FULL)
        glancedAt = ms
        aimAt(look, pace)
    }

    fun hide(next: Look) {
        glance = null
        aimAt(next, pace = 1f)
        drag = 0f
        aim.copyInto(goal)
        aim.copyInto(place)
        speed.fill(0f)
    }

    private fun aimAt(next: Look, pace: Float) {
        look = next
        this.pace = pace
        val seen = glance?.let { next.copy(gaze = it) } ?: next
        muscles.forEachIndexed { i, muscle ->
            aim[i] = muscle.target(seen)
            ease[i] = 1f - exp(-TICK * pace / muscle.lag)
        }
    }

    fun tick() {
        ms++
        if (glance != null && ms - glancedAt >= GLANCE_MS) {
            glance = null
            aimAt(look, pace)
        }
        muscles.forEachIndexed { i, muscle ->
            val pull = muscle.pull * pace
            goal[i] += (aim[i] - goal[i]) * ease[i]
            speed[i] += ((goal[i] - place[i]) * pull * pull - 2f * muscle.damping * pull * speed[i]) * TICK
            place[i] += speed[i] * TICK
        }
        drag += ((speed[Part.UP.ordinal] * EAR_DRAG).coerceIn(-0.15f, 0.4f) - drag) * TICK / EAR_DRAG_LAG
    }

    fun pose(sunk: Float = 0f): Pose {
        val rise = speed[Part.UP.ordinal]
        val stretch = FULL_STRETCH * rise * rise / (rise * rise + STRETCH_SPEED * STRETCH_SPEED)
        return Pose(place.copyOf().also { it.sink(sunk) }, BREATH * sin(ms / BREATH_MS), drag, stretch, lid(ms - blinkedAt))
    }

    private fun FloatArray.sink(share: Float) {
        if (share == 0f) return
        for (part in arrayOf(Part.UP, Part.PAW_L, Part.PAW_R, Part.PAW_X, Part.PAW_Y)) {
            val i = part.ordinal
            this[i] += (part.muscle.target(Down) - this[i]) * share
        }
    }

    private fun lid(since: Int) = smooth(since / 80f) * (1f - smooth((since - 105) / 150f))
}

internal class Wobble(period: Float, decay: Float) {
    private val swing = 2 * PI.toFloat() / period
    private val drag = 1f / decay
    private var speed = 0f
    var at = 0f
        private set

    fun kick(size: Float) {
        speed += size * swing
    }

    fun tick() {
        speed -= (swing * swing + drag * drag) * at + 2f * drag * speed
        at += speed
    }
}

internal fun smooth(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
