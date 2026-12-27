package app.fresence.client

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertTrue

/** Fails the storage write number [at] that a device makes inside [during]. */
class CrashPoint(private val at: Int) {
    private val armed = AtomicBoolean(false)
    private val seen = AtomicInteger()
    private val hit = AtomicBoolean(false)

    val writes: Int get() = seen.get()
    val crashed: Boolean get() = hit.get()

    val hook: () -> Unit = {
        if (armed.get() && seen.incrementAndGet() == at) {
            hit.set(true)
            error("crash")
        }
    }

    suspend fun <T> during(block: suspend () -> T): T {
        armed.set(true)
        return try {
            block()
        } finally {
            armed.set(false)
        }
    }

    override fun toString() = if (at == NEVER) "no crash" else "crash at write $at"

    companion object {
        const val NEVER = Int.MAX_VALUE
    }
}

/**
 * Runs [round] once with no crash, then once for every write that run made. The number of writes differs between runs,
 * because the device also writes in the background, so a round may end with fewer writes than its point and no crash.
 */
suspend fun sweepCrashPoints(atOnce: Int = 1, share: Int = 0, shares: Int = 1, round: suspend (index: Int, point: CrashPoint) -> Unit) =
    sweep(atOnce, share, shares, { it }, round)

suspend fun sweepSampledCrashPoints(atOnce: Int = 1, share: Int = 0, shares: Int = 1, round: suspend (index: Int, point: CrashPoint) -> Unit) =
    sweep(atOnce, share, shares, { if (System.getProperty("fresence.chaos.seeds") != null) it else it.sample() }, round)

private const val SAMPLE_GAPS = 6

private fun List<Int>.sample() = (0..SAMPLE_GAPS).map { this[it * lastIndex / SAMPLE_GAPS] }.distinct()

private suspend fun sweep(atOnce: Int, share: Int, shares: Int, pick: (List<Int>) -> List<Int>, round: suspend (Int, CrashPoint) -> Unit) = coroutineScope {
    val whole = CrashPoint(CrashPoint.NEVER).also { round(0, it) }
    assertTrue(whole.writes > 1, "the work is written in several steps, saw ${whole.writes}")
    val turns = Semaphore(atOnce)
    val mine = (1..whole.writes).filter { it % shares == share }
    val points = pick(mine).map { at -> async { turns.withPermit { CrashPoint(at).also { round(at, it) } } } }.awaitAll()
    val crashes = points.count { it.crashed }
    assertTrue(crashes * 2 > points.size, "only $crashes of ${points.size} crash points were reached")
}
