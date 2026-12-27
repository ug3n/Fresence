package app.fresence.desktop.start

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.fresence.client.runtime.Logger
import app.fresence.desktop.DesktopClient
import app.fresence.desktop.MainContent
import app.fresence.model.Agent
import app.fresence.ui.app.AppState
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import java.awt.Dimension
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

internal val AOT_TRAINING = System.getProperty("fresence.aot-training") == "true"

private val TrainedWindow = Dimension(1280, 800)

private enum class TrainedPage { Home, Editor, Settings }

// The release build records the classes this run loads into the AOT cache: a page composed here opens later without reading the jars.
internal suspend fun trainPages(clients: StateFlow<DesktopClient?>, platform: Platform, log: Logger) {
    val client = clients.filterNotNull().first()
    composeTrainedPages(client.core, platform, client.state.version, log) { page, e -> log.error("desktop_page_training_failed", "screen" to page, cause = e) }
    log.info("desktop_pages_trained")
}

internal suspend fun composeTrainedPages(core: Agent, platform: Platform, version: String, log: Logger, onError: (String, Throwable) -> Unit) {
    val sample = MutableStateFlow(sampleModel(Clock.System.now()))
    val agent = readOnly(core) { sample }
    for (page in TrainedPage.entries) {
        val failed = { e: Throwable -> onError(page.name, e) }
        val started = TimeSource.Monotonic.markNow()
        var frame = started
        var longest = Duration.ZERO
        val nextFrame = suspend {
            longest = maxOf(longest, frame.elapsedNow())
            delay(1.milliseconds)
            frame = TimeSource.Monotonic.markNow()
        }
        guarded(failed) {
            composeOffScreen(TrainedWindow, 1f, WARMUP_FRAMES, failed, nextFrame) { scope ->
                when (page) {
                    TrainedPage.Home -> TrainedShell(agent, platform, version, scope)
                    TrainedPage.Editor -> TrainedShell(agent, platform, version, scope, editCards = flowOf(Unit))
                    TrainedPage.Settings -> PageWarmup(agent, platform, version, scope)
                }
            }
        }
        val duration = started.elapsedNow().inWholeMilliseconds
        log.info("desktop_page_composed", "screen" to page.name, "duration_ms" to duration, "max_ms" to longest.inWholeMilliseconds)
    }
}

@Composable
private fun TrainedShell(agent: Agent, platform: Platform, version: String, scope: CoroutineScope, editCards: Flow<Unit> = emptyFlow()) {
    val state = remember { AppState(agent, version, scope) {} }
    MainContent(state, platform, scope, shown = true, editCards = editCards)
}
