package app.fresence.client.runtime

import app.fresence.client.runtime.Pace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

private const val JITTER = 0.5
private const val MAX_DOUBLINGS = 30
val UNREACHABLE_CAP = 5.minutes

fun backoffDelay(failures: Int, first: Duration, cap: Duration): Duration = minOf(first * (1 shl failures.coerceIn(0, MAX_DOUBLINGS)), cap)

// The backoffDelay curve over the failures counted since the last reset. With jitter each wait is cut by up to half
// at random so clients that failed together do not come back together.
class Backoff(private val first: Duration, private val cap: Duration, private val random: Random = Random.Default, private val jitter: Boolean = true) {
    private var failures = 0

    fun next(atMost: Duration = cap): Duration {
        val wait = backoffDelay(failures, first, minOf(cap, atMost))
        failures = (failures + 1).coerceAtMost(MAX_DOUBLINGS)
        return if (jitter) wait * random.nextDouble(1 - JITTER, 1.0) else wait
    }

    fun reset() {
        failures = 0
    }
}

// Signalled when the device network becomes available or the delivery stream connects. A write loop that waits out a
// backoff after an offline failure reads count before the attempt and waits with it, so a signal that came during
// the attempt cuts the wait too.
class Reconnect(private val pace: Pace = Pace.Real) {
    private val ticks = MutableStateFlow(0)

    val count: StateFlow<Int> get() = ticks

    fun signal() {
        ticks.update { it + 1 }
    }

    suspend fun wait(duration: Duration, since: Int): Boolean = pace.race(duration) { ticks.first { it != since } } != null

    suspend fun backOff(backoff: Backoff, since: Int) {
        if (wait(backoff.next(), since)) backoff.reset()
    }

    fun resetIfSignalled(backoff: Backoff, since: Int) {
        if (ticks.value != since) backoff.reset()
    }
}
