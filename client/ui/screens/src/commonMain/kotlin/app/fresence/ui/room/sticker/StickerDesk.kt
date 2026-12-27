package app.fresence.ui.room.sticker

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

internal const val DESK_STAGGER_MS = 45
internal const val DESK_STAGGER_CAP_MS = 250
internal const val DESK_SIZE_DP = 124f
internal const val DESK_AWAY_DP = 100f
internal const val DESK_MAX_STEP_S = 0.002f
internal const val DESK_MAX_FRAME_S = 0.05f
internal const val DESK_FIRST_FRAME_S = 1f / 60f
private const val RADIUS_SHARE = 0.46f
private const val FLY_K = 300f
private const val FLY_ZETA = 0.95f
private const val FLY_NEAR_DP = 0.25f
private const val FLY_NEAR_RAD = 0.002f
private const val FLY_SLOW_DP = 2f
private const val FLY_SLOW_RAD = 0.05f
private const val GRAB_K = 1500f
private const val GRAB_C = 70f
private const val DRAG_SPIN_DAMP = 3f
private const val VISCOUS = 2.2f
private const val COULOMB_DP = 220f
private const val SPIN_VISCOUS = 2.4f
private const val MAX_SPIN = 14f
private const val WALL_SIDE_DP = 6f
private const val WALL_TOP_DP = 56f
private const val WALL_BOTTOM_DP = 32f
private const val WALL_E = 0.45f
private const val HIT_E = 0.5f
private const val SPIN_GAIN = 0.012f
private const val HIT_TICK_DP = 90f
private const val WALL_TICK_DP = 140f
private const val TICK_GAP_S = 0.07f
private const val QUIET_DP = 2f
private const val QUIET_SPIN = 0.02f
private const val ANCHOR_LEFT = 0.27f
private const val ANCHOR_RIGHT = 0.73f
private const val ANCHOR_TOP = 0.18f
private const val ANCHOR_BOTTOM = 0.78f
private const val ANCHOR_STAGGER = 0.06f
private const val ANCHOR_JITTER_DP = 14f
private const val ANCHOR_TURN_DEG = 12f
private const val ANCHOR_SEED = 11
private const val JOLT_DP = 900f
private const val JOLT_SPREAD = 0.6f
private const val JOLT_EASE = 0.35f
private const val JOLT_SPIN = 6f
private const val DEGREES = (180.0 / PI).toFloat()
private const val FULL_TURN = (2.0 * PI).toFloat()

@Stable
internal class DeskBody {
    var on by mutableStateOf(false)
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
    var size by mutableFloatStateOf(0f)
    var rot by mutableFloatStateOf(0f)
    var vx = 0f
    var vy = 0f
    var vs = 0f
    var w = 0f
    var flying = false
    var wakeAt = 0f
    var tx = 0f
    var ty = 0f
    var ts = 0f
    var tr = 0f
    var dragging = false
    var gx = 0f
    var gy = 0f
    var fx = 0f
    var fy = 0f

    val radius get() = size * RADIUS_SHARE
    val degrees get() = rot * DEGREES

    fun pose() = Pose(Offset(x, y), size, degrees)

    fun place(pose: Pose) {
        x = pose.centre.x
        y = pose.centre.y
        size = pose.size
        rot = pose.rotation / DEGREES
        vx = 0f
        vy = 0f
        vs = 0f
        w = 0f
        dragging = false
    }

    fun flyTo(pose: Pose, at: Float) {
        tx = pose.centre.x
        ty = pose.centre.y
        ts = pose.size
        tr = pose.rotation / DEGREES
        rot = tr + wrapRadians(rot - tr)
        wakeAt = at
        flying = true
        dragging = false
    }
}

internal fun wrapRadians(angle: Float): Float {
    var v = angle
    while (v > PI) v -= FULL_TURN
    while (v < -PI) v += FULL_TURN
    return v
}

internal fun wrapDegrees(angle: Float): Float = wrapRadians(angle / DEGREES) * DEGREES

internal fun deskPoses(count: Int, grid: PileGrid, d: Float): List<Pose> {
    val random = Random(ANCHOR_SEED)
    val rows = (count + 1) / 2
    val side = DESK_SIZE_DP * d
    val half = side * RADIUS_SHARE
    val bounds = DeskBounds(grid, d)
    return List(count) { k ->
        val row = k / 2
        val right = k % 2 == 1
        val along = if (rows <= 1) (ANCHOR_TOP + ANCHOR_BOTTOM) / 2f else ANCHOR_TOP + (ANCHOR_BOTTOM - ANCHOR_TOP - ANCHOR_STAGGER) * row / (rows - 1)
        val x = grid.width * (if (right) ANCHOR_RIGHT else ANCHOR_LEFT) + (random.nextFloat() * 2f - 1f) * ANCHOR_JITTER_DP * d
        val y = grid.height * (along + if (right) ANCHOR_STAGGER else 0f) + (random.nextFloat() * 2f - 1f) * ANCHOR_JITTER_DP * d
        val turn = (random.nextFloat() * 2f - 1f) * ANCHOR_TURN_DEG
        Pose(Offset(bounds.insideX(x, half), bounds.insideY(y, half)), side, turn)
    }
}

internal class DeskBounds(grid: PileGrid, d: Float) {
    val left = WALL_SIDE_DP * d
    val right = grid.width - WALL_SIDE_DP * d
    val top = WALL_TOP_DP * d
    val bottom = grid.height - WALL_BOTTOM_DP * d

    fun insideX(x: Float, half: Float) = x.coerceIn(left + half, max(right - half, left + half))

    fun insideY(y: Float, half: Float) = y.coerceIn(top + half, max(bottom - half, top + half))
}

internal class DeskWorld(private val d: Float, private val bumped: () -> Unit) {
    var clock = 0f
        private set
    private var lastHit = -1f
    private var lastWall = -1f
    private val random = Random(ANCHOR_SEED)

    fun quiet(bodies: List<DeskBody>): Boolean = bodies.all {
        !it.flying && !it.dragging && abs(it.vx) + abs(it.vy) < QUIET_DP * d && abs(it.w) < QUIET_SPIN
    }

    fun jolt(bodies: List<DeskBody>, heading: Offset) {
        for (b in bodies) {
            if (b.flying || b.dragging) continue
            val push = turned(heading, (random.nextFloat() * 2f - 1f) * JOLT_SPREAD * DEGREES) * (JOLT_DP * d * (1f - JOLT_EASE * random.nextFloat()))
            b.vx += push.x
            b.vy += push.y
            b.w += (random.nextFloat() * 2f - 1f) * JOLT_SPIN
        }
    }

    fun step(bodies: List<DeskBody>, grid: PileGrid, dt: Float) {
        clock += dt
        val bounds = DeskBounds(grid, d)
        for (b in bodies) if (b.flying) fly(b, dt) else free(b, bounds, dt)
        collide(bodies)
        for (b in bodies) {
            if (b.flying || b.dragging) continue
            b.x = bounds.insideX(b.x, b.radius)
            b.y = bounds.insideY(b.y, b.radius)
        }
    }

    private fun fly(b: DeskBody, dt: Float) {
        if (clock < b.wakeAt) return
        val c = 2f * FLY_ZETA * sqrt(FLY_K)
        b.vx += (-FLY_K * (b.x - b.tx) - c * b.vx) * dt
        b.vy += (-FLY_K * (b.y - b.ty) - c * b.vy) * dt
        b.vs += (-FLY_K * (b.size - b.ts) - c * b.vs) * dt
        b.w += (-FLY_K * (b.rot - b.tr) - c * b.w) * dt
        b.x += b.vx * dt
        b.y += b.vy * dt
        b.size += b.vs * dt
        b.rot += b.w * dt
        val reach = FLY_NEAR_DP * d
        val near = abs(b.x - b.tx) < reach && abs(b.y - b.ty) < reach && abs(b.size - b.ts) < reach && abs(b.rot - b.tr) < FLY_NEAR_RAD
        val slow = abs(b.vx) + abs(b.vy) + abs(b.vs) < FLY_SLOW_DP * d && abs(b.w) < FLY_SLOW_RAD
        if (near && slow) {
            b.x = b.tx
            b.y = b.ty
            b.size = b.ts
            b.rot = b.tr
            b.vx = 0f
            b.vy = 0f
            b.vs = 0f
            b.w = 0f
            b.flying = false
        }
    }

    private fun free(b: DeskBody, bounds: DeskBounds, dt: Float) {
        val mass = mass(b)
        val inertia = 0.5f * mass * b.radius * b.radius
        var fx = 0f
        var fy = 0f
        var torque = 0f
        if (b.dragging) {
            val c = cos(b.rot)
            val s = sin(b.rot)
            val ax = b.gx * c - b.gy * s
            val ay = b.gx * s + b.gy * c
            val pvx = b.vx - b.w * ay
            val pvy = b.vy + b.w * ax
            fx = mass * (GRAB_K * (b.fx - (b.x + ax)) - GRAB_C * pvx)
            fy = mass * (GRAB_K * (b.fy - (b.y + ay)) - GRAB_C * pvy)
            torque = ax * fy - ay * fx
        }
        b.vx += fx / mass * dt
        b.vy += fy / mass * dt
        b.w += torque / inertia * dt - (if (b.dragging) DRAG_SPIN_DAMP else 0f) * b.w * dt
        val damp = exp(-VISCOUS * dt)
        b.vx *= damp
        b.vy *= damp
        b.w *= exp(-SPIN_VISCOUS * dt)
        if (!b.dragging) {
            val speed = sqrt(b.vx * b.vx + b.vy * b.vy)
            if (speed > 0f) {
                val keep = max(speed - COULOMB_DP * d * dt, 0f) / speed
                b.vx *= keep
                b.vy *= keep
            }
            if (abs(b.w) < QUIET_SPIN && speed < QUIET_DP * d) b.w = 0f
        }
        b.w = b.w.coerceIn(-MAX_SPIN, MAX_SPIN)
        b.x += b.vx * dt
        b.y += b.vy * dt
        b.rot += b.w * dt
        walls(b, bounds)
    }

    private fun walls(b: DeskBody, bounds: DeskBounds) {
        val r = b.radius
        var speed = 0f
        if (b.x - r < bounds.left) {
            b.x = bounds.left + r
            if (b.vx < 0f) {
                speed = max(speed, -b.vx)
                b.vx = -b.vx * WALL_E
            }
        }
        if (b.x + r > bounds.right) {
            b.x = bounds.right - r
            if (b.vx > 0f) {
                speed = max(speed, b.vx)
                b.vx = -b.vx * WALL_E
            }
        }
        if (b.y - r < bounds.top) {
            b.y = bounds.top + r
            if (b.vy < 0f) {
                speed = max(speed, -b.vy)
                b.vy = -b.vy * WALL_E
            }
        }
        if (b.y + r > bounds.bottom) {
            b.y = bounds.bottom - r
            if (b.vy > 0f) {
                speed = max(speed, b.vy)
                b.vy = -b.vy * WALL_E
            }
        }
        if (speed > WALL_TICK_DP * d && clock - lastWall > TICK_GAP_S) {
            lastWall = clock
            bumped()
        }
    }

    private fun collide(bodies: List<DeskBody>) {
        for (a in bodies.indices) {
            for (c in a + 1 until bodies.size) {
                val p = bodies[a]
                val q = bodies[c]
                if (p.flying || q.flying) continue
                val dx = q.x - p.x
                val dy = q.y - p.y
                val dist = sqrt(dx * dx + dy * dy)
                val reach = p.radius + q.radius
                if (dist >= reach || dist < MIN_DIST) continue
                val nx = dx / dist
                val ny = dy / dist
                val pen = reach - dist
                val ip = 1f / mass(p)
                val iq = 1f / mass(q)
                p.x -= nx * pen * ip / (ip + iq)
                p.y -= ny * pen * ip / (ip + iq)
                q.x += nx * pen * iq / (ip + iq)
                q.y += ny * pen * iq / (ip + iq)
                val vn = (q.vx - p.vx) * nx + (q.vy - p.vy) * ny
                if (vn >= 0f) continue
                val jn = -(1f + HIT_E) * vn / (ip + iq)
                p.vx -= jn * nx * ip
                p.vy -= jn * ny * ip
                q.vx += jn * nx * iq
                q.vy += jn * ny * iq
                val vt = ((q.vx - p.vx) * -ny + (q.vy - p.vy) * nx) / d
                p.w += vt * SPIN_GAIN
                q.w += vt * SPIN_GAIN
                if (-vn > HIT_TICK_DP * d && clock - lastHit > TICK_GAP_S) {
                    lastHit = clock
                    bumped()
                }
            }
        }
    }

    private fun mass(b: DeskBody): Float = (b.size / (DESK_SIZE_DP * d)).let { it * it }.coerceAtLeast(MIN_MASS)

    private companion object {
        const val MIN_DIST = 1e-3f
        const val MIN_MASS = 0.05f
    }
}
