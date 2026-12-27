package app.fresence.card.sky

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

internal const val DRIFT_LEVEL = 0.62f
internal const val FIR_X = -0.42f
internal const val GLASS = 0.97f
internal const val BACK_DEPTH = 0.4f
internal const val FLAKE_TURN = 140f
internal const val GRAIN_ROUNDNESS = 0.6f
internal const val KICK = 0.35f
private const val STEP_S = 0.004f
private const val LONGEST_ADVANCE_S = 0.1f
private const val LANDING_AGE_S = 0.25f
private const val CALM_VORTEX = 0.05f
private const val COLUMNS = 48
private const val GRAIN_HEIGHT = 0.004f
private const val MAX_PILE = 26
private const val MIN_GRAIN = 0.035f
private const val MAX_GRAIN = 0.07f
private const val MEAN_GRAIN = (MIN_GRAIN + MAX_GRAIN) / 2
private const val EDDY_CORE = 0.18f
private const val REST_DISTANCE = 0.0008f
private const val REST_SPEED = 0.005f
private const val GRAINS = 300
private const val LIFT_SHARE = 0.4f
private const val LIFT_S = 0.35f
private const val LIFT = 1.1f
private const val FALL = 0.16f
private const val DRAG = 6f
private const val SWIRL = 0.45f
private const val SWIRL_MAX = 0.9f
private const val SWIRL_TAU = 1.6f
private const val EDDIES = 4
private const val EDDY = 0.16f
private const val EDDY_TAU = 1.8f
private const val SLOSH = 0.45f
private const val SLOSH_MAX = 1.1f
private const val SLOSH_HZ = 1.1f
private const val SLOSH_DAMP = 0.22f
private const val CHURN = 0.45f
private const val CHURN_TAU = 0.6f
private const val FLUTTER = 0.1f
private const val SEED = 7

internal class FlakeSpot(val x: Float, val y: Float, val size: Float, val turn: Float)

internal val GlobeFlakes = listOf(
    FlakeSpot(-0.76f, -0.08f, 0.16f, 10.8f),
    FlakeSpot(0.76f, 0f, 0.16f, 79.2f),
    FlakeSpot(0.24f, 0.32f, 0.14f, 55.8f),
    FlakeSpot(0.32f, -0.8f, 0.12f, 59.4f),
)

private fun quad(a: Offset, b: Offset, e: Offset, t: Float) = a * ((1 - t) * (1 - t)) + b * (2 * t * (1 - t)) + e * (t * t)

internal val DriftLine: List<Offset> = run {
    val l = DRIFT_LEVEL
    val start = Offset(-1f, l)
    val mid = Offset(0.3f, l - 0.02f)
    val end = Offset(1f, l - 0.08f)
    (0..32).map { quad(start, Offset(-0.2f, l - 0.16f), mid, it / 32f) } + (1..32).map { quad(mid, Offset(0.7f, l + 0.06f), end, it / 32f) }
}

internal fun driftAt(x: Float): Float {
    val i = DriftLine.indexOfFirst { it.x >= x }.coerceIn(1, DriftLine.lastIndex)
    val a = DriftLine[i - 1]
    val b = DriftLine[i]
    return a.y + (b.y - a.y) * ((x - a.x) / (b.x - a.x)).coerceIn(0f, 1f)
}

internal class Mote(var x: Float, var y: Float, val size: Float, val phase: Float, val depth: Float = 1f, val spin: Float = 0f, val spot: FlakeSpot? = null) {
    var vx = 0f
    var vy = 0f
    var age = 0f
    var angle = phase
    var churnX = 0f
    var churnY = 0f
}

private class Eddy(val x: Float, val y: Float, var gamma: Float)

// Coordinates are in globe radii from the centre, y down; one step is 4 ms so a replay matches frame by frame.
internal class Snowstorm(seed: Int = SEED) {
    private val random = Random(seed)
    val grains = mutableListOf<Mote>()
    val flakes = GlobeFlakes.map { Mote(it.x, it.y, it.size, it.turn / 10, spot = it) }
    var tick by mutableIntStateOf(0)
        private set
    private val pile = IntArray(COLUMNS)
    private val eddies = mutableListOf<Eddy>()
    private var vortex = 0f
    private var wave = Offset.Zero
    private var waveV = Offset.Zero
    private var seconds = 0f
    private var pending = 0f
    private var toLift = 0f
    private var liftDir = Offset.Zero
    private val diggable = (0 until COLUMNS).filter { i ->
        val x = columnX(i)
        abs(x - FIR_X) > 0.22f && driftAt(x) < sqrt(GLASS * GLASS - x * x) - 0.05f
    }

    val moving: Boolean
        get() = grains.isNotEmpty() || toLift >= 1 || eddies.isNotEmpty() || vortex != 0f || waveV != Offset.Zero ||
            flakes.any { it.vx != 0f || it.vy != 0f }

    val dug: Int get() = pile.sum()

    private fun columnX(i: Int) = -1 + (i + 0.5f) * 2 / COLUMNS

    private fun column(x: Float) = ((x + 1) / 2 * COLUMNS).toInt().coerceIn(0, COLUMNS - 1)

    private fun depthAt(i: Int) = (pile[(i - 1).coerceAtLeast(0)] + 2 * pile[i] + pile[(i + 1).coerceAtMost(COLUMNS - 1)]) / 4f * GRAIN_HEIGHT

    fun dig(x: Float): Float {
        val f = ((x + 1) / 2 * COLUMNS - 0.5f).coerceIn(0f, COLUMNS - 1f)
        val i = f.toInt().coerceAtMost(COLUMNS - 2)
        val t = f - i
        return depthAt(i) * (1 - t) + depthAt(i + 1) * t
    }

    private fun surface(x: Float) = driftAt(x) + dig(x)

    fun shake(dx: Float, dy: Float) {
        (grains + flakes).forEach {
            it.vx += dx * KICK * 0.6f
            it.vy += dy * KICK * 0.6f
        }
        liftDir = Offset(dx, dy)
        toLift = min(toLift + GRAINS * LIFT_SHARE, (GRAINS - grains.size).toFloat())
        val turn = if (vortex != 0f) {
            sign(vortex)
        } else if (dx >= 0) {
            1f
        } else {
            -1f
        }
        vortex = (vortex + turn * SWIRL).coerceIn(-SWIRL_MAX, SWIRL_MAX)
        repeat(EDDIES) {
            val a = random.nextFloat() * 2 * PI.toFloat()
            val d = 0.2f + random.nextFloat() * 0.4f
            eddies += Eddy(cos(a) * d, sin(a) * d - 0.1f, if (random.nextBoolean()) EDDY else -EDDY)
        }
        waveV += Offset(dx, dy) * SLOSH
        val speed = waveV.getDistance()
        if (speed > SLOSH_MAX) waveV *= SLOSH_MAX / speed
        tick++
    }

    private fun lift(count: Int) = repeat(count) {
        val i = diggable.filter { pile[it] < MAX_PILE }.randomOrNull(random) ?: return@repeat
        pile[i]++
        val x = columnX(i) + (random.nextFloat() - 0.5f) * 2f / COLUMNS
        val size = MIN_GRAIN + random.nextFloat() * (MAX_GRAIN - MIN_GRAIN)
        grains += Mote(x, surface(x) - 0.01f, size, random.nextFloat() * 6.3f, random.nextFloat(), (random.nextFloat() - 0.5f) * 5f).apply {
            val speed = LIFT * (0.5f + random.nextFloat() * 0.5f)
            vx = liftDir.x * speed * 0.6f + (random.nextFloat() - 0.5f) * LIFT * 0.4f
            vy = -speed * (0.3f + random.nextFloat())
        }
    }

    fun advance(by: Float) {
        pending += by.coerceAtMost(LONGEST_ADVANCE_S)
        while (pending >= STEP_S) {
            pending -= STEP_S
            seconds += STEP_S
            step(STEP_S)
        }
        if (!moving) pending = 0f
        tick++
    }

    private fun flow(x: Float, y: Float): Offset {
        val wall = (1 - x * x - y * y).coerceAtLeast(0f)
        var ux = -y * vortex * wall
        var uy = x * vortex * wall
        eddies.forEach { e ->
            val ex = x - e.x
            val ey = y - e.y
            val d2 = ex * ex + ey * ey + 1e-4f
            val k = e.gamma * (1 - exp(-d2 / (EDDY_CORE * EDDY_CORE))) / d2
            ux -= ey * k
            uy += ex * k
        }
        val reach = 0.4f + 0.6f * wall
        return Offset(ux + waveV.x * reach, uy + waveV.y * reach)
    }

    private fun settle(m: Mote) {
        val home = column(m.x)
        val i = (0 until COLUMNS).filter { pile[it] > 0 }.minByOrNull { abs(it - home) } ?: return
        pile[i]--
    }

    private fun gauss() = (random.nextFloat() + random.nextFloat() + random.nextFloat() - 1.5f) * 2f

    private fun step(dt: Float) {
        if (toLift >= 1) {
            val n = max(1f, GRAINS * LIFT_SHARE * dt / LIFT_S).coerceAtMost(toLift).toInt()
            lift(n)
            toLift -= n
        }
        vortex = (vortex * exp(-dt / SWIRL_TAU)).takeIf { abs(it) > CALM_VORTEX } ?: 0f
        eddies.forEach { it.gamma *= exp(-dt / EDDY_TAU) }
        eddies.removeAll { abs(it.gamma) < 0.005f }
        val w = 2 * PI.toFloat() * SLOSH_HZ
        waveV += (wave * (-w * w) - waveV * (2 * SLOSH_DAMP * w)) * dt
        wave += waveV * dt
        if (wave.getDistance() + waveV.getDistance() < 1e-3f) {
            wave = Offset.Zero
            waveV = Offset.Zero
        }
        val stirred = abs(vortex) + eddies.sumOf { abs(it.gamma).toDouble() }.toFloat() * 4 + waveV.getDistance()
        val calm = exp(-stirred * 3)
        val churn = CHURN * min(1f, stirred) * sqrt(2 * dt / CHURN_TAU)
        grains.forEach {
            it.churnX += -it.churnX / CHURN_TAU * dt + churn * gauss()
            it.churnY += -it.churnY / CHURN_TAU * dt + churn * gauss()
            move(it, dt, DRAG * FALL * (0.6f + 0.4f * it.size / MEAN_GRAIN), flutter = FLUTTER * it.size / MEAN_GRAIN)
            it.angle += it.spin * dt
        }
        val landed = grains.filter { it.age > LANDING_AGE_S && it.vy > 0 && it.y >= surface(it.x) }
        landed.forEach(::settle)
        grains.removeAll(landed)
        val left = grains.size / GRAINS.toFloat()
        flakes.forEach { flake ->
            val home = flake.spot!!
            val pull = calm * (1 - left) * 6f
            val toHome = Offset((home.x - flake.x) * pull, (home.y - flake.y) * pull)
            move(flake, dt, DRAG * FALL * 0.55f * (1 - calm), toHome, FLUTTER * (left + 1 - calm).coerceAtMost(1f))
            val still = abs(flake.x - home.x) + abs(flake.y - home.y) < REST_DISTANCE && abs(flake.vx) + abs(flake.vy) < REST_SPEED
            if (still && grains.isEmpty() && stirred == 0f) {
                flake.x = home.x
                flake.y = home.y
                flake.vx = 0f
                flake.vy = 0f
            }
        }
    }

    private fun move(m: Mote, dt: Float, gravity: Float, pull: Offset = Offset.Zero, flutter: Float) {
        m.age += dt
        val fluid = flow(m.x, m.y)
        val flowX = fluid.x + m.churnX + flutter * sin(seconds * (0.8f + m.phase * 0.15f) + m.phase)
        m.vx += (DRAG * (flowX - m.vx) + pull.x) * dt
        m.vy += (DRAG * (fluid.y + m.churnY - m.vy) + gravity + pull.y) * dt
        m.x += m.vx * dt
        m.y += m.vy * dt
        val d = sqrt(m.x * m.x + m.y * m.y)
        val limit = GLASS - m.size / 2
        if (d > limit) {
            val nx = m.x / d
            val ny = m.y / d
            m.x = nx * limit
            m.y = ny * limit
            val out = m.vx * nx + m.vy * ny
            if (out > 0) {
                m.vx -= out * nx
                m.vy -= out * ny
            }
        }
    }
}
