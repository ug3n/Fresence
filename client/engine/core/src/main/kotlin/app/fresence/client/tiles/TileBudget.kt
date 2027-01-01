package app.fresence.client.tiles

import kotlinx.coroutines.CoroutineDispatcher
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/**
 * What one drawing may cost, in drawings of `reference.js`. The dearest accepted program takes 0.7. For the slowest phone,
 * a Redmi, a reference is estimated, not measured, at 110 ms; by that estimate a program at the budget ends within
 * `RunTimeout` there.
 */
internal const val DRAWING_BUDGET = 2.0
private const val CLEARLY_CHEAP = DRAWING_BUDGET / 2
private const val ROUNDS = 5
private const val DEAREST_MEASURED = 3

/**
 * Measures drawings against a reference program, so that the verdict does not depend on the machine or on what else it
 * does. The two run in turn and are counted in time of their thread: in real time the ratio of one program moved from 0.39
 * to 0.83 on a loaded machine, in time of the thread from 0.61 to 0.66.
 */
internal class TileBudget(private val runner: TileRunner, thread: CoroutineDispatcher, private val now: Long) : AutoCloseable {
    private val reference = TileEngine("reference", resource("reference.js"), thread = thread)

    class Drawn<P>(val place: P, val input: TileInput, val cost: Duration)

    /** The time all the drawings of one object may take together. */
    suspend fun allowance(): Duration {
        referenceCost()
        return List(ROUNDS) { referenceCost() }.min() * DRAWING_BUDGET
    }

    /** The places of `drawn` over the budget with their cost in drawings of the reference. */
    suspend fun <P> over(drawn: List<Drawn<P>>): Map<P, Double> {
        val dearest = drawn.sortedByDescending { it.cost }.take(DEAREST_MEASURED)
        if (dearest.isEmpty()) return emptyMap()
        referenceCost()
        val unit = List(ROUNDS) { referenceCost() }.min()
        if (dearest.first().cost < unit * CLEARLY_CHEAP) return emptyMap()
        return dearest.associate { it.place to ratio(it.input) }.filterValues { it > DRAWING_BUDGET }
    }

    suspend fun ratio(input: TileInput): Double = List(ROUNDS) {
        val unit = referenceCost()
        val before = runner.used
        runner.render(input)
        (runner.used - before) / unit
    }.sorted()[ROUNDS / 2]

    private suspend fun referenceCost(): Duration {
        val before = reference.used
        check(reference.render(TileInput(1, 1, now)) is TileResult.Ok) { "the reference program did not run" }
        return (reference.used - before).coerceAtLeast(1.nanoseconds)
    }

    override fun close() = reference.close()
}

/** The time the calling thread has run for. The class that tells it differs on Android and a desktop, and neither has both. */
internal object ThreadTime {
    private val read: () -> Long = onAndroid() ?: onDesktop() ?: System::nanoTime

    fun now(): Duration = read().nanoseconds

    private fun onAndroid(): (() -> Long)? = try {
        val method = Class.forName("android.os.Debug").getMethod("threadCpuTimeNanos");
        { method.invoke(null) as Long }
    } catch (_: ReflectiveOperationException) {
        null
    }

    private fun onDesktop(): (() -> Long)? = try {
        val threads = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val method = Class.forName("java.lang.management.ThreadMXBean").getMethod("getCurrentThreadCpuTime");
        { method.invoke(threads) as Long }.takeIf { it() >= 0 }
    } catch (_: ReflectiveOperationException) {
        null
    }
}
