package app.fresence.client.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

private const val UNANSWERED_CEILING = 0.95

// Of the way to the chunk end, the share covered by the time the answer is expected; the rest is for a late one.
private const val ON_TIME_SHARE = 0.7

// Of the whole size per second, however fast the last chunk went.
private const val MAX_SHARE_PER_SECOND = 0.30

// Just under a 220 kbit/s uplink.
private const val COLD_BYTES_PER_SECOND = 24.0 * 1024

private const val TRUSTED_BYTES = 512 * 1024
private val TRUSTED_TIME = 2.seconds

// Where the line stands while a chunk has no answer yet. The socket takes a body in lumps, so written bytes say
// nothing about delivery: the line is a function of time, paced by the speed of earlier answers.
internal class UploadLine(size: Long, private val from: Long, chunkEnd: Long, chunkBytes: Int, bytesPerSecond: Double) {
    private val way = (minOf(chunkEnd.toDouble(), UNANSWERED_CEILING * size) - from).coerceAtLeast(0.0)
    private val expected = maxOf(chunkBytes / bytesPerSecond, ON_TIME_SHARE * way / (MAX_SHARE_PER_SECOND * size))

    // Keeps the slope unbroken at the expected time.
    private val slowing = ON_TIME_SHARE / ((1 - ON_TIME_SHARE) * expected)

    fun at(elapsed: Duration): Long {
        val seconds = elapsed.toDouble(DurationUnit.SECONDS)
        val share = if (seconds <= expected) {
            ON_TIME_SHARE * seconds / expected
        } else {
            1 - (1 - ON_TIME_SHARE) / sqrt(1 + 2 * slowing * (seconds - expected))
        }
        return from + (way * share).toLong()
    }
}

// The speed of the last answered chunk. A small quick sample is mostly round trip, so it is only a lower bound of the
// speed and may raise it, never lower it.
internal class UploadSpeed {
    private val bytesPerSecond = MutableStateFlow(COLD_BYTES_PER_SECOND)

    fun of(): Double = bytesPerSecond.value

    fun answered(bytes: Int, time: Duration) {
        if (!time.isPositive()) return
        val sample = bytes / time.toDouble(DurationUnit.SECONDS)
        val trusted = bytes >= TRUSTED_BYTES || time >= TRUSTED_TIME
        bytesPerSecond.update { if (trusted) sample else maxOf(it, sample) }
    }

    fun forget() {
        bytesPerSecond.value = COLD_BYTES_PER_SECOND
    }
}
