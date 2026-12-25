@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.fresence.desktop.explore

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.card.tile.globeGlass
import app.fresence.desktop.saveVideo
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import java.io.File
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
import kotlin.test.Test

private const val DRIFT_LEVEL = 0.62f
private const val FIR_X = -0.42f
private const val GLASS = 0.97f
private const val BACK_DEPTH = 0.4f
private const val FLAKE_TURN = 140f
private const val STEP_S = 0.004f
private const val LANDING_AGE_S = 0.25f
private const val CALM_VORTEX = 0.05f
private const val COLUMNS = 48
private const val MAX_PILE = 26
private const val EDDY_CORE = 0.18f
private const val REST_DISTANCE = 0.0008f
private const val REST_SPEED = 0.005f
private const val TURB_TAU = 0.6f
private val FirGreen = Color(0xFF2E7D4F)
private val BulbLit = Color(0xFFFFC94D)

private class FlakeSpot(val x: Float, val y: Float, val size: Float, val turn: Float)

private val GlobeSpots = listOf(
    FlakeSpot(-0.76f, -0.08f, 0.16f, 10.8f),
    FlakeSpot(0.76f, 0f, 0.16f, 79.2f),
    FlakeSpot(0.24f, 0.32f, 0.14f, 55.8f),
    FlakeSpot(0.32f, -0.8f, 0.12f, 59.4f),
)

private fun quad(a: Offset, b: Offset, e: Offset, t: Float) = a * ((1 - t) * (1 - t)) + b * (2 * t * (1 - t)) + e * (t * t)

private val Drift: List<Offset> = run {
    val l = DRIFT_LEVEL
    val start = Offset(-1f, l)
    val mid = Offset(0.3f, l - 0.02f)
    val end = Offset(1f, l - 0.08f)
    (0..32).map { quad(start, Offset(-0.2f, l - 0.16f), mid, it / 32f) } + (1..32).map { quad(mid, Offset(0.7f, l + 0.06f), end, it / 32f) }
}

private fun driftAt(x: Float): Float {
    val i = Drift.indexOfFirst { it.x >= x }.coerceIn(1, Drift.lastIndex)
    val a = Drift[i - 1]
    val b = Drift[i]
    return a.y + (b.y - a.y) * ((x - a.x) / (b.x - a.x)).coerceIn(0f, 1f)
}

// legacy = the shipped D glycerin model: grains shot out at kick speed, eaten by the lower glass, slosh as a fixed cosine.
private class Liquid(
    val name: String,
    val title: String,
    val legacy: Boolean,
    val grains: Int,
    val perJerk: Float,
    val minSize: Float,
    val maxSize: Float,
    val pileHeight: Float,
    val fall: Float,
    val drag: Float,
    val kick: Float,
    val lift: Float,
    val liftMs: Int,
    val swirl: Float,
    val swirlMax: Float,
    val swirlTau: Float,
    val eddy: Float,
    val eddyTau: Float,
    val slosh: Float,
    val sloshMax: Float,
    val sloshHz: Float,
    val sloshDamp: Float,
    val flutter: Float,
    val roundness: Float,
    val stir: Float = 0f,
)

private val ShippedD = Liquid(
    "d-shipped", "D glycerin (now)", legacy = true, grains = 170, perJerk = 1f, minSize = 0.02f, maxSize = 0.05f, pileHeight = 0.006f,
    fall = 0.225f, drag = 4f, kick = 3.4f, lift = 0f, liftMs = 0, swirl = 1.8f, swirlMax = 99f, swirlTau = 2.4f, eddy = 0.25f, eddyTau = 1.6f,
    slosh = 1.2f, sloshMax = 0f, sloshHz = 1.6f, sloshDamp = 0.6f, flutter = 0.18f, roundness = 0.35f,
)

private val Water = Liquid(
    "e-water", "E water", legacy = false, grains = 300, perJerk = 0.4f, minSize = 0.035f, maxSize = 0.07f, pileHeight = 0.004f,
    fall = 0.16f, drag = 6f, kick = 0.35f, lift = 1.1f, liftMs = 350, swirl = 0.45f, swirlMax = 0.9f, swirlTau = 1.6f, eddy = 0.16f, eddyTau = 1.8f,
    slosh = 0.45f, sloshMax = 1.1f, sloshHz = 1.1f, sloshDamp = 0.22f, flutter = 0.1f, roundness = 0.6f, stir = 0.45f,
)

private val Syrup = Liquid(
    "f-syrup", "F thick glycerin", legacy = false, grains = 420, perJerk = 0.35f, minSize = 0.04f, maxSize = 0.085f, pileHeight = 0.003f,
    fall = 0.11f, drag = 7f, kick = 0.25f, lift = 1f, liftMs = 500, swirl = 0.35f, swirlMax = 0.7f, swirlTau = 2f, eddy = 0.13f, eddyTau = 2.4f,
    slosh = 0.35f, sloshMax = 0.8f, sloshHz = 0.8f, sloshDamp = 0.3f, flutter = 0.07f, roundness = 0.7f, stir = 0.35f,
)

private class Grain(var x: Float, var y: Float, val size: Float, val phase: Float, val depth: Float = 1f, val spin: Float = 0f, val spot: FlakeSpot? = null) {
    var vx = 0f
    var vy = 0f
    var age = 0f
    var angle = phase
    var nx = 0f
    var ny = 0f
}

private class Vortex(val x: Float, val y: Float, var gamma: Float)

private class Globe(val style: Liquid) {
    private val random = Random(7)
    val grains = mutableListOf<Grain>()
    val flakes = GlobeSpots.map { Grain(it.x, it.y, it.size, it.turn / 10, spot = it) }
    var tick by mutableIntStateOf(0)
    private val pile = IntArray(COLUMNS)
    private val eddies = mutableListOf<Vortex>()
    private var vortex = 0f
    private var jerk = Offset.Zero
    private var sloshAge = 0f
    private var wave = Offset.Zero
    private var waveV = Offset.Zero
    private var seconds = 0f
    private var toLift = 0f
    private var liftDir = Offset.Zero
    var byGlass = 0
    var bySurface = 0
    private val mean = (style.minSize + style.maxSize) / 2
    private val diggable = (0 until COLUMNS).filter { i ->
        val x = columnX(i)
        abs(x - FIR_X) > 0.22f && driftAt(x) < sqrt(GLASS * GLASS - x * x) - 0.05f
    }

    val still get() = grains.isEmpty() && toLift < 1 && flakes.all { it.vx == 0f && it.vy == 0f }

    private fun columnX(i: Int) = -1 + (i + 0.5f) * 2 / COLUMNS

    private fun column(x: Float) = ((x + 1) / 2 * COLUMNS).toInt().coerceIn(0, COLUMNS - 1)

    private fun depthAt(i: Int) = (pile[(i - 1).coerceAtLeast(0)] + 2 * pile[i] + pile[(i + 1).coerceAtMost(COLUMNS - 1)]) / 4f * style.pileHeight

    fun dig(x: Float): Float {
        val f = ((x + 1) / 2 * COLUMNS - 0.5f).coerceIn(0f, COLUMNS - 1f)
        val i = f.toInt().coerceAtMost(COLUMNS - 2)
        val t = f - i
        return depthAt(i) * (1 - t) + depthAt(i + 1) * t
    }

    private fun surface(x: Float) = driftAt(x) + dig(x)

    fun shake(dx: Float, dy: Float) {
        (grains + flakes).forEach {
            it.vx += dx * style.kick * 0.6f
            it.vy += dy * style.kick * 0.6f
        }
        liftDir = Offset(dx, dy)
        if (style.legacy) {
            toLift = (style.grains - grains.size).toFloat()
            lift(toLift.toInt())
            toLift = 0f
            vortex += style.swirl * if (dx >= 0) 1 else -1
            eddies += Vortex(-dy * 0.4f, dx * 0.4f, style.eddy)
            eddies += Vortex(dy * 0.4f, -dx * 0.4f, -style.eddy)
            jerk = Offset(dx, dy)
            sloshAge = 0f
        } else {
            toLift = min(toLift + style.grains * style.perJerk, (style.grains - grains.size).toFloat())
            val turn = if (vortex != 0f) {
                sign(vortex)
            } else if (dx >= 0) {
                1f
            } else {
                -1f
            }
            vortex = (vortex + turn * style.swirl).coerceIn(-style.swirlMax, style.swirlMax)
            repeat(4) {
                val a = random.nextFloat() * 2 * PI.toFloat()
                val d = 0.2f + random.nextFloat() * 0.4f
                eddies += Vortex(cos(a) * d, sin(a) * d - 0.1f, style.eddy * if (random.nextBoolean()) 1 else -1)
            }
            waveV += Offset(dx, dy) * style.slosh
            val speed = waveV.getDistance()
            if (speed > style.sloshMax) waveV *= style.sloshMax / speed
        }
    }

    private fun lift(count: Int) = repeat(count) {
        val i = diggable.filter { pile[it] < MAX_PILE }.randomOrNull(random) ?: return@repeat
        pile[i]++
        val x = columnX(i) + (random.nextFloat() - 0.5f) * 2f / COLUMNS
        val size = style.minSize + random.nextFloat() * (style.maxSize - style.minSize)
        val (dx, dy) = liftDir
        val spin = (random.nextFloat() - 0.5f) * if (style.legacy) 14f else 5f
        grains += Grain(x, surface(x) - 0.01f, size, random.nextFloat() * 6.3f, random.nextFloat(), spin).apply {
            if (style.legacy) {
                val speed = style.kick * (0.4f + random.nextFloat() * 0.8f)
                vx = dx * speed + (random.nextFloat() - 0.5f) * style.kick * 0.6f
                vy = dy * speed - style.kick * (0.2f + random.nextFloat() * 0.4f)
            } else {
                val speed = style.lift * (0.5f + random.nextFloat() * 0.5f)
                vx = dx * speed * 0.6f + (random.nextFloat() - 0.5f) * style.lift * 0.4f
                vy = -speed * (0.3f + random.nextFloat())
            }
        }
    }

    fun advanceTo(ms: Int) {
        while (seconds + STEP_S <= ms / 1000f) {
            seconds += STEP_S
            step(STEP_S)
        }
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
        if (style.legacy) {
            val fading = style.slosh * exp(-sloshAge / style.sloshDamp)
            val s = if (sloshAge > style.sloshDamp * 6) 0f else fading * cos(2 * PI.toFloat() * style.sloshHz * sloshAge)
            return Offset(ux + jerk.x * s, uy + jerk.y * s)
        }
        val reach = 0.4f + 0.6f * wall
        return Offset(ux + waveV.x * reach, uy + waveV.y * reach)
    }

    private fun settle(m: Grain) {
        val home = column(m.x)
        val i = (0 until COLUMNS).filter { pile[it] > 0 }.minByOrNull { abs(it - home) } ?: return
        pile[i]--
    }

    private fun step(dt: Float) {
        if (toLift >= 1) {
            val n = if (style.liftMs == 0) toLift else max(1f, style.grains * style.perJerk * dt * 1000 / style.liftMs).coerceAtMost(toLift)
            lift(n.toInt())
            toLift -= n.toInt()
        }
        vortex = (vortex * exp(-dt / style.swirlTau)).takeIf { abs(it) > CALM_VORTEX } ?: 0f
        eddies.forEach { it.gamma *= exp(-dt / style.eddyTau) }
        eddies.removeAll { abs(it.gamma) < 0.005f }
        sloshAge += dt
        if (!style.legacy) {
            val w = 2 * PI.toFloat() * style.sloshHz
            waveV += (wave * (-w * w) - waveV * (2 * style.sloshDamp * w)) * dt
            wave += waveV * dt
            if (wave.getDistance() + waveV.getDistance() < 1e-3f) {
                wave = Offset.Zero
                waveV = Offset.Zero
            }
        }
        val stirred = abs(vortex) + eddies.sumOf { abs(it.gamma).toDouble() }.toFloat() * 4 + waveV.getDistance()
        val calm = exp(-stirred * 3)
        val churn = style.stir * min(1f, stirred)
        grains.forEach {
            if (style.stir > 0) {
                it.nx += -it.nx / TURB_TAU * dt + churn * sqrt(2 * dt / TURB_TAU) * gauss()
                it.ny += -it.ny / TURB_TAU * dt + churn * sqrt(2 * dt / TURB_TAU) * gauss()
            }
            val fall = style.fall * (0.6f + 0.4f * it.size / mean)
            move(it, dt, style.drag * fall, flutter = style.flutter * it.size / mean)
            it.angle += it.spin * dt
        }
        fun atGlass(m: Grain) = style.legacy && m.y > 0 && sqrt(m.x * m.x + m.y * m.y) >= GLASS - m.size
        val landed = grains.filter { it.age > LANDING_AGE_S && it.vy > 0 && (it.y >= surface(it.x) || atGlass(it)) }
        landed.forEach {
            if (it.y >= surface(it.x)) bySurface++ else byGlass++
            settle(it)
        }
        grains.removeAll(landed)
        val left = grains.size / style.grains.toFloat()
        flakes.forEach { flake ->
            val home = flake.spot!!
            val pull = calm * (1 - left) * 6f
            val toHome = Offset((home.x - flake.x) * pull, (home.y - flake.y) * pull)
            move(flake, dt, style.drag * style.fall * 0.55f * (1 - calm), toHome, style.flutter * (left + 1 - calm).coerceAtMost(1f))
            val rest = abs(flake.x - home.x) + abs(flake.y - home.y) < REST_DISTANCE && abs(flake.vx) + abs(flake.vy) < REST_SPEED
            if (rest && grains.isEmpty() && stirred == 0f) {
                flake.x = home.x
                flake.y = home.y
                flake.vx = 0f
                flake.vy = 0f
            }
        }
    }

    private fun move(m: Grain, dt: Float, gravity: Float, pull: Offset = Offset.Zero, flutter: Float) {
        m.age += dt
        val fluid = flow(m.x, m.y)
        val hz = if (style.legacy) 2f + m.phase * 0.3f else 0.8f + m.phase * 0.15f
        val flowX = fluid.x + m.nx + flutter * sin(seconds * hz + m.phase)
        m.vx += (style.drag * (flowX - m.vx) + pull.x) * dt
        m.vy += (style.drag * (fluid.y + m.ny - m.vy) + gravity + pull.y) * dt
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
                val bounce = if (style.legacy) 1.3f else 1f
                m.vx -= bounce * out * nx
                m.vy -= bounce * out * ny
            }
        }
    }

    private fun gauss() = (random.nextFloat() + random.nextFloat() + random.nextFloat() - 1.5f) * 2f

    fun speeds(): List<Float> = grains.map { sqrt(it.vx * it.vx + it.vy * it.vy) }.sorted()
}

private fun RoundedPolygon.pathAt(center: Offset, size: Float, degrees: Float = 0f): Path {
    val b = calculateBounds()
    val scale = size / max(b[2] - b[0], b[3] - b[1])
    val cx = (b[0] + b[2]) / 2
    val cy = (b[1] + b[3]) / 2
    val rad = degrees * PI.toFloat() / 180f
    val cs = cos(rad)
    val sn = sin(rad)
    fun at(x: Float, y: Float) = Offset(center.x + ((x - cx) * cs - (y - cy) * sn) * scale, center.y + ((x - cx) * sn + (y - cy) * cs) * scale)
    return Path().apply {
        cubics.forEachIndexed { i, c ->
            if (i == 0) at(c.anchor0X, c.anchor0Y).let { moveTo(it.x, it.y) }
            val p1 = at(c.control0X, c.control0Y)
            val p2 = at(c.control1X, c.control1Y)
            val p3 = at(c.anchor1X, c.anchor1Y)
            cubicTo(p1.x, p1.y, p2.x, p2.y, p3.x, p3.y)
        }
        close()
    }
}

private fun DrawScope.grain(m: Grain, color: Color, p: Offset, r: Float, roundness: Float) {
    val w = r * m.size
    val h = w * (roundness + (1 - roundness) * abs(cos(m.angle)))
    rotate(m.phase * 57.3f, p) { drawOval(color, Offset(p.x - w / 2, p.y - h / 2), Size(w, h)) }
}

private fun DrawScope.fir(color: Color, base: Offset, h: Float) {
    listOf(0f to 1f, 0.28f to 0.8f, 0.52f to 0.6f).forEach { (lift, scale) ->
        drawPath(MaterialShapes.Triangle.pathAt(Offset(base.x, base.y - h * (0.28f + lift)), h * 0.62f * scale), color)
    }
}

@androidx.compose.runtime.Composable
private fun GlobeCell(globe: Globe) {
    val scheme = MaterialTheme.colorScheme
    val glass = scheme.globeGlass
    val snow = scheme.onSurface
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(TILE).clip(RoundedCornerShape(24.dp)).background(scheme.secondaryContainer)) {
            Canvas(Modifier.fillMaxSize().padding(10.dp)) {
                globe.tick
                val r = min(size.width, size.height) * 0.46f
                val c = Offset(size.width / 2, r)
                fun at(x: Float, y: Float) = Offset(c.x + r * x, c.y + r * y)
                val ball = Path().apply { addOval(Rect(c, r)) }
                drawPath(ball, glass)
                clipPath(ball) {
                    drawPath(
                        Path().apply {
                            moveTo(c.x - r, c.y + r)
                            Drift.forEach { p -> at(p.x, p.y + globe.dig(p.x)).let { lineTo(it.x, it.y) } }
                            lineTo(c.x + r, c.y + r)
                            close()
                        },
                        snow,
                    )
                    val round = globe.style.roundness
                    globe.grains.forEach { if (it.depth < BACK_DEPTH) grain(it, lerp(snow, glass, 0.35f), at(it.x, it.y), r * 0.8f, round) }
                    val base = at(FIR_X, DRIFT_LEVEL + 0.04f)
                    fir(FirGreen, base, r * 0.44f)
                    drawPath(MaterialShapes.SoftBurst.pathAt(Offset(base.x, base.y - r * 0.44f), r * 0.12f), BulbLit)
                    globe.grains.forEach { if (it.depth >= BACK_DEPTH) grain(it, snow, at(it.x, it.y), r, round) }
                    globe.flakes.forEach { f ->
                        val home = f.spot!!
                        drawPath(MaterialShapes.Flower.pathAt(at(f.x, f.y), r * f.size, home.turn + (f.x - home.x + f.y - home.y) * FLAKE_TURN), snow)
                    }
                }
                drawRoundRect(scheme.secondary, Offset(c.x - r * 0.7f, c.y + r * 0.86f), Size(r * 1.4f, size.height - c.y - r * 0.86f), CornerRadius(r * 0.16f))
            }
            Row(Modifier.align(Alignment.TopCenter).padding(top = 26.dp), verticalAlignment = Alignment.Bottom) {
                Text("22", color = scheme.onSecondaryContainer, fontSize = 44.sp, fontWeight = FontWeight.Medium)
                val unit = scheme.onSecondaryContainer.copy(alpha = 0.8f)
                Text("days", Modifier.padding(start = 2.dp, bottom = 6.dp), color = unit, style = MaterialTheme.typography.labelMedium)
            }
        }
        Text(globe.style.title, Modifier.padding(top = 6.dp), color = scheme.onSurface, style = MaterialTheme.typography.labelLarge)
    }
}

private val TILE = 170.dp
private const val VIDEO_SCALE = 3f
private const val DURATION_MS = 34_000

private val Jerks = listOf(
    500 to Offset(1f, 0f),
    690 to Offset(-1f, 0f),
    880 to Offset(1f, 0f),
    1070 to Offset(-1f, 0f),
    10_000 to Offset(-1f, 0f),
    10_190 to Offset(1f, 0f),
    10_380 to Offset(-1f, 0f),
)

private fun record(styles: List<Liquid>, slowdown: Int, durationMs: Int) {
    val globes = styles.map(::Globe)
    val width = (TILE.value + 24) * styles.size + 24
    ImageComposeScene((width * VIDEO_SCALE).toInt(), ((TILE.value + 72) * VIDEO_SCALE).toInt(), Density(VIDEO_SCALE)) {
        val scheme = fallbackColorScheme(dark = true)
        MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
            Row(Modifier.fillMaxSize().background(scheme.cardSurface).padding(24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                globes.forEach { GlobeCell(it) }
            }
        }
    }.use { scene ->
        val log = StringBuilder()
        var next = 0
        val rested = arrayOfNulls<Int>(globes.size)
        val suffix = if (slowdown == 1) "real" else "slow$slowdown"
        saveVideo("new-year-tiles/globe-snow/r1-$suffix", scene, durationMs, slowdown) { ms ->
            while (next < Jerks.size && ms >= Jerks[next].first) {
                globes.forEach { it.shake(Jerks[next].second.x, Jerks[next].second.y) }
                next++
            }
            globes.forEachIndexed { i, g ->
                g.advanceTo(ms)
                if (next == Jerks.size && g.still && rested[i] == null) rested[i] = ms - Jerks.last().first
                if (next < Jerks.size) rested[i] = null
            }
            if (slowdown == 1 && ms % 500 < 17) {
                log.append("$ms")
                globes.forEach { g ->
                    val v = g.speeds()
                    val top = g.grains.minOfOrNull { it.y }
                    val v50 = "%.2f".format(v.getOrElse(v.size / 2) { 0f })
                    val v90 = "%.2f".format(v.getOrElse(v.size * 9 / 10) { 0f })
                    log.append(
                        " | ${g.style.name} air=${g.grains.size} v50=$v50 v90=$v90" +
                            " top=${top?.let { "%.2f".format(it) } ?: "-"} glass=${g.byGlass} drift=${g.bySurface}",
                    )
                }
                log.append("\n")
            }
        }
        if (slowdown == 1) {
            File(System.getProperty("render.dir"), "new-year-tiles/globe-snow/r1-summary.txt")
                .writeText(styles.indices.joinToString("\n", postfix = "\n") { "${styles[it].name} rest ${rested[it]} ms after the last jerk" } + log)
        }
    }
}

class GlobeSnowMockups {
    @Test
    fun round1() {
        val styles = listOf(ShippedD, Water, Syrup)
        record(styles, 1, DURATION_MS)
        record(styles, 3, 8_000)
    }
}
