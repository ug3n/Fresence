package app.fresence.uikit.resources

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertTrue

class LoadStringTest {
    private fun daemon(name: String) = Executors.newSingleThreadExecutor { Thread(it, name).apply { isDaemon = true } }

    @Test
    fun aStringLoadStartedOnTheUiThreadDoesNotFreezeTheNextComposition() {
        val ui = daemon("ui").asCoroutineDispatcher()
        val scenes = daemon("scenes").submit {
            runBlocking {
                val warm = List(WARMERS) { launch(Dispatchers.Default) { while (isActive) loadString(Res.string.action_copy) } }
                repeat(ROUNDS) {
                    val loads = List(LOADS) { launch(ui) { loadString(Res.string.action_retry) } }
                    launch(ui) { runBlocking { getString(Res.string.action_back) } }.join()
                    loads.forEach { it.join() }
                }
                warm.forEach { it.cancelAndJoin() }
            }
        }
        val finished = runCatching { scenes.get(LIMIT_S, TimeUnit.SECONDS) }
        assertTrue(finished.isSuccess, "the ui thread blocks on a string while a load suspended on it owns the resource cache: $finished")
    }
}

private const val WARMERS = 2
private const val LOADS = 8
private const val ROUNDS = 60
private const val LIMIT_S = 10L
