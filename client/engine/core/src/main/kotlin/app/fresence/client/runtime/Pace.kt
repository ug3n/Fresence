package app.fresence.client.runtime

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

// The time retry pauses (backoffs, offline waits) and the upload line pass on. Watchdogs over IO and server-given
// retry-after waits stay on the wall clock.
interface Pace {
    fun now(): Duration

    suspend fun <T> race(wait: Duration, block: suspend () -> T): T?

    object Real : Pace {
        override fun now(): Duration = SystemClock.monotonic()

        override suspend fun <T> race(wait: Duration, block: suspend () -> T): T? = withTimeoutOrNull(wait) { block() }
    }
}

suspend fun Pace.pause(wait: Duration) {
    race(wait) { awaitCancellation() }
}
