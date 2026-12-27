package app.fresence.uikit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

enum class Awaited { Drawn, LaidOut, PlayerReady, Settled }

class Signal {
    private val raised = MutableStateFlow(false)

    val isRaised: Boolean get() = raised.value

    fun raise() {
        raised.value = true
    }

    fun lower() {
        raised.value = false
    }

    suspend fun await() {
        raised.first { it }
    }
}

class Signals {
    private val signals = Awaited.entries.associateWith { Signal() }

    operator fun get(kind: Awaited): Signal = signals.getValue(kind)

    suspend fun await(vararg kinds: Awaited) {
        kinds.forEach { get(it).await() }
    }

    fun lowerAll() {
        signals.values.forEach(Signal::lower)
    }
}

@Composable
fun rememberSignals(): Signals = remember { Signals() }

@Composable
fun Signal.raisedWhen(condition: Boolean) {
    LaunchedEffect(condition) {
        if (condition) raise() else lower()
    }
}

fun Modifier.raisesWhenLaidOut(signal: Signal): Modifier = onGloballyPositioned {
    if (it.size.width > 0 && it.size.height > 0) signal.raise()
}

val SlowFrame: Duration = 1.seconds / 30

private const val MAX_FRAME_STEP_S = 0.1f
private const val NANOS_PER_SECOND = 1_000_000_000f

fun frameStepSeconds(fromNanos: Long, toNanos: Long): Float = ((toNanos - fromNanos) / NANOS_PER_SECOND).coerceIn(0f, MAX_FRAME_STEP_S)

private suspend fun <T> nextFrame(step: (nanos: Long) -> T): T = withFrameNanos(step)

private suspend fun nextFrame(): Long = nextFrame { it }

suspend fun frameAfter(wait: Duration, step: (nanos: Long) -> Unit) {
    delay(wait)
    nextFrame(step)
}

suspend fun awaitDrawn(frames: Int = 1) {
    repeat(frames) { nextFrame() }
}

suspend fun eachFrame(running: () -> Boolean, step: (nanos: Long) -> Unit) {
    var last = nextFrame()
    while (running()) {
        nextFrame { at ->
            step(at - last)
            last = at
        }
    }
}

/**
 * Frames of a slow decoration. Every one of them is due at the same multiple of [every] on the frame clock, so many
 * decorations share a frame and the screen rests in between.
 */
suspend fun eachSlowFrame(every: Duration = SlowFrame, running: () -> Boolean = { true }, step: (nanos: Long) -> Unit) {
    while (running()) {
        val at = nextFrame { nanos ->
            step(nanos)
            nanos
        }.nanoseconds
        delay(every - (at.inWholeNanoseconds % every.inWholeNanoseconds).nanoseconds)
    }
}

suspend fun awaitUntil(timeout: Duration, condition: () -> Boolean): Boolean {
    val start = nextFrame()
    var now = start
    while (!condition()) {
        if (now - start >= timeout.inWholeNanoseconds) return false
        now = nextFrame()
    }
    return true
}

suspend fun awaitSteadyFrames(count: Int, maxFrame: Duration, within: Duration): Duration {
    val first = nextFrame()
    var last = first
    var steady = 0
    while (steady < count && last - first < within.inWholeNanoseconds) {
        val frame = nextFrame()
        steady = if (frame - last <= maxFrame.inWholeNanoseconds) steady + 1 else 0
        last = frame
    }
    return last.nanoseconds
}
