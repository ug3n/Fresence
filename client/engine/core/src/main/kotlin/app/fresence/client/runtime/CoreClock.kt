package app.fresence.client.runtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

interface CoreClock {
    fun now(): Instant

    // Time since an arbitrary origin that never jumps back; only differences mean something.
    fun monotonic(): Duration
}

object SystemClock : CoreClock {
    override fun now(): Instant = Clock.System.now()

    override fun monotonic(): Duration = System.nanoTime().nanoseconds
}

private val SAMPLE_WINDOW = 10.minutes
private val CLOCK_STEP = 5.seconds

// Server time: local monotonic time plus an offset learned from Heartbeats. The server stamps a heartbeat before it
// travels and waits behind the messages ahead of it, so a sample only reads the server clock late: the offset is the
// highest sample of the last SAMPLE_WINDOW, a stored offset counting as one at start. A sample lower by more than
// CLOCK_STEP is a clock that moved, not a late heartbeat, and replaces the others.
class ServerClock(private val clock: CoreClock, initialOffset: Duration? = null) {
    private class Sample(val at: Duration, val offset: Duration)

    private val wallAtStart = clock.now()
    private val monotonicAtStart = clock.monotonic()
    private val samples = MutableStateFlow(listOfNotNull(initialOffset?.let { Sample(monotonicAtStart, it) }))

    private val mutableOffset = MutableStateFlow(initialOffset ?: Duration.ZERO)

    val offset: StateFlow<Duration> = mutableOffset.asStateFlow()

    private val mutableSampled = MutableStateFlow(initialOffset != null)

    val sampled: StateFlow<Boolean> = mutableSampled.asStateFlow()

    fun now(): Instant = local() + mutableOffset.value

    fun at(monotonic: Duration): Instant = now() - (clock.monotonic() - monotonic)

    fun learn(serverTime: Instant) {
        val at = clock.monotonic()
        val sample = Sample(at, serverTime - local())
        val kept = samples.updateAndGet { all ->
            val recent = all.filter { at - it.at < SAMPLE_WINDOW }
            val best = recent.maxOfOrNull { it.offset }
            if (best != null && sample.offset < best - CLOCK_STEP) listOf(sample) else recent + sample
        }
        mutableOffset.value = kept.maxOf { it.offset }
        // After the offset: whoever sees it reads server time.
        mutableSampled.value = true
    }

    private fun local(): Instant = wallAtStart + (clock.monotonic() - monotonicAtStart)
}
