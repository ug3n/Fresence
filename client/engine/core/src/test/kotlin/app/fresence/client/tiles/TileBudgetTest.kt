package app.fresence.client.tiles

import kotlinx.coroutines.test.runTest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val NOW = 1_794_312_000_000L
private const val BUSY_THREADS_A_CORE = 2

class TileBudgetTest {
    private val wide = TileInput(4, 2, NOW)
    private val heavy = resource("reference.js").replace("i < 400", "i < 1800")

    private fun code(name: String) = TileGuide.example(name, newApi = false) ?: checkNotNull(javaClass.getResource("/tiles/$name.js")).readText()

    private suspend fun ratio(name: String, code: String): Double {
        val runner = TileRunner(name, code)
        assertIs<TileResult.Ok<*>>(runner.render(wide), name)
        return runner.budget(NOW).use { it.ratio(wide) }
    }

    private suspend fun <T> onBusyMachine(block: suspend () -> T): T {
        val done = AtomicBoolean(false)
        val burners = List(BUSY_THREADS_A_CORE * Runtime.getRuntime().availableProcessors()) {
            thread(isDaemon = true) {
                var spun = 0L
                while (!done.get()) spun++
            }
        }
        return try {
            block()
        } finally {
            done.set(true)
            burners.forEach { it.join() }
        }
    }

    @Test
    fun `the verdict is the same on a free machine and on a busy one`() = runTest {
        suspend fun verdicts(names: List<String>) = names.associateWith { ratio(it, code(it)) } to ratio("heavy", heavy)

        for ((accepted, over) in listOf(verdicts(TileGuide.examples), onBusyMachine { verdicts(listOf("trip", "commits")) })) {
            assertTrue(accepted.values.all { it < DRAWING_BUDGET / 2 }, "$accepted")
            assertTrue(over > DRAWING_BUDGET, "$over")
        }
    }

    @Test
    fun `a check names only the drawing that is over the budget`() = runTest {
        val runner = TileRunner("heavy", heavy.replace("render: () => {", "render: ({ cols }) => { if (cols < 4) return [];"))
        runner.budget(NOW).use { budget ->
            val drawn = listOf(TileInput(2, 1, NOW), wide).map { input ->
                val before = runner.used
                assertIs<TileResult.Ok<*>>(runner.render(input))
                TileBudget.Drawn(input.cols, input, runner.used - before)
            }
            assertEquals(setOf(4), budget.over(drawn).keys)
        }
    }

    @Test
    fun `a program that never ends is stopped on a busy machine too`() = runTest {
        val endless = TileRunner("endless", "tile({ sample: {}, render: () => { for (;;) {} } });")
        assertEquals(TileResult.Failed(TileProblem.Timeout), onBusyMachine { endless.render(wide) })
    }
}
