package app.fresence.client.runtime

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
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

// Server time: local monotonic time plus an offset learned from Heartbeats and the answers of ReceiveProvision. The
// server stamps both before they travel, and a heartbeat waits behind the messages ahead of it, so a sample only reads
// the server clock late: the offset is the highest sample of the last SAMPLE_WINDOW, a stored offset counting as one at
// start. A sample lower by more than CLOCK_STEP is a clock that moved, not a late answer, and replaces the others.
class ServerClock(private val clock: CoreClock, initialOffset: Duration? = null) {
    private class Sample(val at: Duration, val offset: Duration)

    private val wallAtStart = clock.now()
    private val monotonicAtStart = clock.monotonic()
    private val samples = MutableStateFlow(listOfNotNull(initialOffset?.let { Sample(monotonicAtStart, it) }))

    val offset: Duration get() = highest(samples.value)

    val offsets: Flow<Duration> = samples.map(::highest).distinctUntilChanged()

    private val mutableSampled = MutableStateFlow(initialOffset != null)
    private val mutableHeard = MutableStateFlow(false)

    val sampled: StateFlow<Boolean> = mutableSampled.asStateFlow()

    // `sampled` without the stored offset, which the local clock may have moved away from since.
    val heard: StateFlow<Boolean> = mutableHeard.asStateFlow()

    fun now(): Instant = local() + offset

    fun at(monotonic: Duration): Instant = now() - (clock.monotonic() - monotonic)

    suspend fun awaitPast(moment: Instant) {
        while (moment > now()) delay(moment - now())
    }

    // Emits when `next` has passed and when the offset moved, which may put a moment on the other side of now.
    @OptIn(ExperimentalCoroutinesApi::class)
    fun passing(next: Flow<Instant?>): Flow<Unit> = combine(next, offsets, ::Pair).transformLatest { (moment, _) ->
        emit(Unit)
        if (moment != null) {
            awaitPast(moment)
            emit(Unit)
        }
    }

    fun learn(serverTime: Instant) {
        val at = clock.monotonic()
        val sample = Sample(at, serverTime - local())
        samples.update { all ->
            val recent = all.filter { at - it.at < SAMPLE_WINDOW }
            val best = recent.maxOfOrNull { it.offset }
            if (best != null && sample.offset < best - CLOCK_STEP) listOf(sample) else recent + sample
        }
        // After the sample: whoever sees it reads server time.
        mutableSampled.value = true
        mutableHeard.value = true
    }

    private fun highest(all: List<Sample>): Duration = all.maxOfOrNull { it.offset } ?: Duration.ZERO

    private fun local(): Instant = wallAtStart + (clock.monotonic() - monotonicAtStart)
}
