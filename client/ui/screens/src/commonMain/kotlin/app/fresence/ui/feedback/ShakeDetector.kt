package app.fresence.ui.feedback

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.card.tile.Shakes
import app.fresence.ui.platform.AccelerometerSample
import app.fresence.ui.platform.ShakeToReport
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.time.Duration

private const val SHAKE_COOLDOWN_MS = 3_000L
private const val CHARGE_STEPS = 4
private const val FIRST_FELT_STEP = 2

data class ShakeTuning(val acceleration: Float = 13f, val windowMs: Long = 500L, val shareAbove: Float = 0.75f) {
    val minSpanMs: Long get() = windowMs / 2
}

class ShakeCharge(val step: Int) {
    val steps: Int get() = CHARGE_STEPS
    val shake: Boolean get() = step >= CHARGE_STEPS
}

private class Reading(val atMs: Long, val above: Boolean)

class ShakeDetector(private val tuning: ShakeTuning = ShakeTuning()) {
    private val window = ArrayDeque<Reading>()
    private var above = 0
    private var step = 0
    private var lastShakeMs: Long? = null

    fun sample(sample: AccelerometerSample): ShakeCharge? {
        val atMs = sample.atMs
        if (lastShakeMs?.let { atMs - it < SHAKE_COOLDOWN_MS } == true) return null
        val reading = Reading(atMs, sample.magnitudeSquared > tuning.acceleration * tuning.acceleration)
        window.addLast(reading)
        if (reading.above) above++
        while (atMs - window.first().atMs > tuning.windowMs) if (window.removeFirst().above) above--
        val share = above.toFloat() / window.size / tuning.shareAbove
        val span = (atMs - window.first().atMs).toFloat() / tuning.minSpanMs
        val reached = (min(share, span) * CHARGE_STEPS).toInt().coerceAtMost(CHARGE_STEPS)
        if (reached <= step) {
            step = reached
            return null
        }
        step = reached
        val charge = ShakeCharge(step)
        if (charge.shake) {
            window.clear()
            above = 0
            step = 0
            lastShakeMs = atMs
        }
        return charge
    }
}

fun Flow<AccelerometerSample>.shakeCharges(tuning: ShakeTuning = ShakeTuning()): Flow<ShakeCharge> = flow {
    val detector = ShakeDetector(tuning)
    collect { sample -> detector.sample(sample)?.let { emit(it) } }
}

fun Haptics.feel(charge: ShakeCharge) {
    if (charge.step >= FIRST_FELT_STEP) play(if (charge.shake) Haptic.SHAKE_DONE else Haptic.SHAKE_STEP)
}

private const val CURSOR_SHAKE_REVERSALS = 4
private const val CURSOR_SHAKE_WINDOW_MS = 1_000L

class CursorShakeDetector(private val minTravel: Float) {
    private val reversals = ArrayDeque<Long>()
    private var direction = 0
    private var extreme = Float.NaN

    fun move(x: Float, atMs: Long): Boolean {
        if (extreme.isNaN()) extreme = x
        val travel = x - extreme
        when {
            direction == 0 -> if (abs(travel) >= minTravel) {
                direction = if (travel > 0) 1 else -1
                extreme = x
            }
            travel * direction > 0 -> extreme = x
            -travel * direction >= minTravel -> {
                direction = -direction
                extreme = x
                return reversed(atMs)
            }
        }
        return false
    }

    fun reset() {
        reversals.clear()
        direction = 0
        extreme = Float.NaN
    }

    private fun reversed(atMs: Long): Boolean {
        while (reversals.isNotEmpty() && atMs - reversals.first() > CURSOR_SHAKE_WINDOW_MS) reversals.removeFirst()
        reversals.addLast(atMs)
        if (reversals.size < CURSOR_SHAKE_REVERSALS) return false
        reset()
        return true
    }
}

private const val JERK_ACCELERATION = 12f
private const val JERK_GAP_MS = 150L
private const val GRAVITY_KEEP = 0.8f

fun Flow<AccelerometerSample>.jerks(): Flow<Offset> = flow {
    var gx = 0f
    var gy = 0f
    var gz = 0f
    var settled = false
    var lastMs: Long? = null
    collect { s ->
        if (!settled) {
            gx = s.x
            gy = s.y
            gz = s.z
            settled = true
            return@collect
        }
        gx = gx * GRAVITY_KEEP + s.x * (1 - GRAVITY_KEEP)
        gy = gy * GRAVITY_KEEP + s.y * (1 - GRAVITY_KEEP)
        gz = gz * GRAVITY_KEEP + s.z * (1 - GRAVITY_KEEP)
        val lx = s.x - gx
        val ly = s.y - gy
        val lz = s.z - gz
        val flat = sqrt(lx * lx + ly * ly)
        if (sqrt(flat * flat + lz * lz) < JERK_ACCELERATION || lastMs?.let { s.atMs - it < JERK_GAP_MS } == true) return@collect
        lastMs = s.atMs
        emit(if (flat > 0f) Offset(lx / flat, -ly / flat) else Offset(0f, -1f))
    }
}

class ShakeClaim {
    private var listeners = 0
    val held: Boolean get() = listeners > 0

    fun <T> heldWhileCollected(flow: Flow<T>): Flow<T> = flow.onStart { listeners++ }.onCompletion { listeners-- }
}

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
fun rememberShakes(
    samples: ((maxReportLatency: Duration) -> Flow<AccelerometerSample>)?,
    byCursor: Boolean,
    claim: ShakeClaim = remember { ShakeClaim() },
): Shakes {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return remember(samples, byCursor, lifecycle, claim) {
        val jerks = samples?.invoke(Duration.ZERO)?.let { device ->
            lifecycle.currentStateFlow
                .map { it.isAtLeast(Lifecycle.State.RESUMED) }
                .distinctUntilChanged()
                .flatMapLatest { resumed -> if (resumed) claim.heldWhileCollected(device.jerks()) else emptyFlow() }
        }
        Shakes(jerks ?: emptyFlow(), byTouch = byCursor)
    }
}

@Composable
fun ShakeToReport.enabledState(): State<Boolean> = produceState(remember(this) { enabled.value }, this) { enabled.collect { value = it } }
