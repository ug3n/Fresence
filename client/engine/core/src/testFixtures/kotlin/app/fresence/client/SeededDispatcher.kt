package app.fresence.client

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import org.junit.runners.BlockJUnit4ClassRunner
import org.junit.runners.model.FrameworkMethod
import org.junit.runners.model.Statement
import java.util.PriorityQueue
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random

private const val SEED_ENV = "FRESENCE_SEED"
private const val PRESUBMIT_SEEDS = 5L

@OptIn(InternalCoroutinesApi::class)
private class ShuffledDispatcher(private val under: CoroutineDispatcher, seed: Long) :
    CoroutineDispatcher(),
    Delay by (under as Delay) {
    private class Task(val context: CoroutineContext, val block: Runnable, val place: Double)

    private val random = Random(seed)
    private val ready = PriorityQueue<Task>(compareBy { it.place })

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        synchronized(ready) { ready += Task(context, block, random.nextDouble()) }
        askForATurn(context)
    }

    // The context of a turn tells the scheduler whether it is background work, so a turn that ran a task of another
    // context is asked for again: a foreground task never waits on background turns only.
    private fun askForATurn(context: CoroutineContext): Unit = under.dispatch(context) {
        val task = synchronized(ready) { ready.poll() }
        if (task != null) {
            if (task.context !== context) askForATurn(context)
            task.block.run()
        }
    }
}

private class SeededRun(private val seed: Long) {
    private var made: Pair<TestCoroutineScheduler, CoroutineDispatcher>? = null
    val wasAsked get() = made != null

    fun on(scheduler: TestCoroutineScheduler): CoroutineDispatcher = made?.takeIf { it.first === scheduler }?.second
        ?: ShuffledDispatcher(StandardTestDispatcher(scheduler), seed).also { made = scheduler to it }
}

private val running = ThreadLocal<SeededRun?>()

fun TestScope.testDispatcher(): CoroutineDispatcher = running.get()?.on(testScheduler) ?: StandardTestDispatcher(testScheduler)

class SeededRunner(type: Class<*>) : BlockJUnit4ClassRunner(type) {
    override fun methodBlock(method: FrameworkMethod): Statement = object : Statement() {
        override fun evaluate() {
            // A method that never asked for the seeded dispatcher has no order to vary: one run.
            for (seed in seeds()) if (!runSeed(seed, method)) break
        }
    }

    private fun runSeed(seed: Long, method: FrameworkMethod): Boolean {
        val run = SeededRun(seed)
        running.set(run)
        try {
            super.methodBlock(method).evaluate()
            return run.wasAsked
        } catch (e: Throwable) {
            throw AssertionError("seed $seed failed, $SEED_ENV=$seed repeats its order: $e", e)
        } finally {
            running.remove()
        }
    }

    private fun seeds(): LongRange = System.getenv(SEED_ENV)?.toLong()?.let { it..it }
        ?: 1L..(System.getProperty("fresence.chaos.seeds")?.toLong() ?: PRESUBMIT_SEEDS)
}
