package app.fresence.ui.app

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import app.fresence.media.Live
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.ClosedAfterFlow
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.runDesktopComposeUiTest
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.withoutPixels
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import androidx.compose.ui.test.runComposeUiTest as runComposeUiTestV1

abstract class MainClockTest {
    private lateinit var models: ClosedAfterFlow

    @BeforeTest
    fun noteOpenModels() {
        models = openModelsFlow()
    }

    @AfterTest
    fun parkMainDispatcher() {
        Dispatchers.setMain(ParkedMain)
        models.assertClosed("the test closed every view model it made, through closing(...) or by clearing its store")
    }
}

// Dispatchers.Main picks its delegate at each dispatch, so work a test left on Main moves to whatever is set next. A test scheduler
// set here would be adopted by the next runComposeUiTest, whose final advanceUntilIdle then spins on a left ticker forever.
private object ParkedMain : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
}

internal fun openModelsFlow() = ClosedAfterFlow(Live.entries.filter { it != Live.ViewModel && it != Live.Scope }.associateWith { Int.MAX_VALUE })

@OptIn(ExperimentalTestApi::class)
fun runOnMainClock(
    effectContext: CoroutineContext = EmptyCoroutineContext,
    testTimeout: Duration = 60.seconds,
    block: suspend ComposeUiTest.() -> Unit,
): TestResult {
    val scheduler = TestCoroutineScheduler()
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
    return closedAfterScene { runComposeUiTest(effectContext = scheduler + effectContext, testTimeout = testTimeout, block = { closingAtEnd { block() } }) }
}

@OptIn(ExperimentalTestApi::class)
@Suppress("DEPRECATION")
fun runEagerOnMainClock(
    effectContext: CoroutineContext = EmptyCoroutineContext,
    testTimeout: Duration = 60.seconds,
    block: suspend ComposeUiTest.() -> Unit,
): TestResult {
    val scheduler = TestCoroutineScheduler()
    Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))
    return closedAfterScene {
        runComposeUiTestV1(effectContext = scheduler + effectContext, testTimeout = testTimeout, block = { withoutPixels { closingAtEnd { block() } } })
    }
}

@OptIn(ExperimentalTestApi::class)
fun runSkikoOnMainClock(
    size: Size? = null,
    effectContext: CoroutineContext = EmptyCoroutineContext,
    testTimeout: Duration = 60.seconds,
    block: suspend ComposeUiTest.() -> Unit,
): TestResult {
    val scheduler = TestCoroutineScheduler()
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
    return closedAfterScene {
        if (size == null) {
            runSkikoComposeUiTest(effectContext = scheduler + effectContext, testTimeout = testTimeout, block = { closingAtEnd { block() } })
        } else {
            runSkikoComposeUiTest(size, effectContext = scheduler + effectContext, testTimeout = testTimeout, block = { closingAtEnd { block() } })
        }
    }
}

private fun <R> closedAfterScene(scene: () -> R): R {
    takeLeaseOptOut()
    val closed = ClosedAfterFlow()
    val result = scene()
    val optOut = takeLeaseOptOut()
    closed.assertClosed("the scene ended with its composition disposed and its view models cleared", optOut?.stillOpen.orEmpty())
    return result
}

private val closeAtEnd = mutableListOf<() -> Unit>()
private val endedAtEnd = mutableListOf<UiViewModel>()

private suspend fun closingAtEnd(body: suspend () -> Unit) {
    try {
        body()
    } finally {
        val closed = endedAtEnd.toList()
        closeAtEnd.forEach { it() }
        closeAtEnd.clear()
        endedAtEnd.clear()
        closed.forEach { it.awaitWorkEnded() }
    }
}

fun <R> closingAfter(body: () -> R): R = try {
    body()
} finally {
    closeAtEnd.forEach { it() }
    closeAtEnd.clear()
    endedAtEnd.clear()
}

fun <T : UiViewModel> closing(model: T): T = model.also {
    closeAtEnd += it::close
    endedAtEnd += it
}

fun clearingAtEnd(store: ViewModelStore): ViewModelStore = store.also { closeAtEnd += it::clear }

fun storeOwnerClearedAtEnd(): ViewModelStoreOwner {
    val store = clearingAtEnd(ViewModelStore())
    return object : ViewModelStoreOwner {
        override val viewModelStore = store
    }
}

@OptIn(ExperimentalTestApi::class)
fun runDesktopOnMainClock(
    width: Int,
    height: Int,
    effectContext: CoroutineContext = EmptyCoroutineContext,
    testTimeout: Duration = 60.seconds,
    block: suspend ComposeUiTest.() -> Unit,
): TestResult {
    val scheduler = TestCoroutineScheduler()
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
    return closedAfterScene {
        runDesktopComposeUiTest(width, height, effectContext = scheduler + effectContext, testTimeout = testTimeout, block = { closingAtEnd { block() } })
    }
}

fun runTestOnMain(block: suspend TestScope.() -> Unit): TestResult {
    Dispatchers.setMain(StandardTestDispatcher())
    return closedAfterScene { runTest { closingAtEnd { block() } } }
}
