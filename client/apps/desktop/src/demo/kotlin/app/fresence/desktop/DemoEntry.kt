package app.fresence.desktop

import androidx.compose.runtime.Composable
import app.fresence.client.tiles.localTiles
import app.fresence.demo.DebugAction
import app.fresence.demo.DebugPanelHost
import app.fresence.demo.DemoClock
import app.fresence.demo.DemoFault
import app.fresence.demo.DemoPickerScreen
import app.fresence.demo.FaultedAgent
import app.fresence.demo.studio.STUDIO_STATE_PART
import app.fresence.demo.studio.StudioPick
import app.fresence.demo.studio.tileStudioApp
import app.fresence.demo.underFaults
import app.fresence.ui.app.AppState
import app.fresence.ui.app.DemoPicker
import app.fresence.ui.onboarding.sample.DemoScenario
import app.fresence.ui.onboarding.sample.sampleExchanges
import app.fresence.ui.onboarding.sample.withSampleExchange
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.platform.Platform
import app.fresence.uikit.DynamicColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.ByteString
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

private val TickEvery = 1.seconds

internal fun demoEntry(scope: CoroutineScope, version: String, enter: (AppState) -> Unit): DemoPicker? = { onClose ->
    DemoPickerScreen(
        onBack = onClose,
        onStudio = {
            enter(tileStudioApp(scope, version, start = null))
            onClose()
        },
        onPick = { scenario ->
            enter(startDemo(scope, scenario, version))
            onClose()
        },
    )
}

private const val PROP_DEMO = "fresence.demo"
private const val PROP_FAULT = "fresence.demo-fault"
private const val PROP_STUDIO = "fresence.studio"

internal fun demoStart(scope: CoroutineScope, version: String): AppState? {
    val name = System.getProperty(PROP_DEMO) ?: return null
    if (name == STUDIO_STATE_PART) return tileStudioApp(scope, version, System.getProperty(PROP_STUDIO)?.let(StudioPick::parse))
    val scenario = DemoScenario.entries.first { it.name.equals(name, ignoreCase = true) }
    return startDemo(scope, scenario, version, demoFaults())
}

internal fun Platform.demoFaulted(): Platform = underFaults(demoFaults())

private fun demoFaults(): Set<DemoFault> = DemoFault.parse(System.getProperty(PROP_FAULT))

private fun startDemo(scope: CoroutineScope, scenario: DemoScenario, version: String, faults: Set<DemoFault> = emptySet()): AppState {
    val clock = DemoClock(Clock.System.now())
    val model = scenario.model(clock.now()).withSampleExchange(clock.now())
    val agent = FaultedAgent(
        clock,
        model,
        faults,
        servesAgent = true,
        readFile = { path -> withContext(Dispatchers.IO) { File(path).readBytes() } },
        tileEngine = localTiles(scope, model.me?.device?.bytes ?: ByteString.EMPTY),
    )
    scope.launch {
        while (true) {
            delay(TickEvery)
            agent.advance(TickEvery)
        }
    }
    return AppState(agent, version, scope, ownSeenMedia = MemorySeenMedia(), sampleExchanges = scope.sampleExchanges()) {}
}

@Composable
internal fun DebugTools(dynamicColors: DynamicColors?, onDemo: (() -> Unit)?, inDemo: Boolean, content: @Composable () -> Unit) =
    DebugPanelHost(dynamicColors, listOfNotNull(onDemo?.let { DebugAction("groups", "Demos", run = it) }), shown = inDemo, content = content)
