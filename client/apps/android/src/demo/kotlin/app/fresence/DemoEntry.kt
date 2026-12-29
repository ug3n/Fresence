package app.fresence

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import app.fresence.devreport.ReportState
import app.fresence.lab.HapticLabScreen
import app.fresence.platform.newOutgoingFile
import app.fresence.ui.app.AppState
import app.fresence.ui.app.DemoPicker
import app.fresence.ui.onboarding.sample.DemoScenario
import app.fresence.ui.onboarding.sample.SampleImages
import app.fresence.ui.onboarding.sample.sampleExchanges
import app.fresence.ui.onboarding.sample.withSampleExchange
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.uikit.DynamicColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import okio.ByteString
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

private val TickEvery = 1.seconds

private const val EXTRA_DEMO = "demo"
private const val EXTRA_PHOTO = "demo_photo"
private const val EXTRA_FAULT = "demo_fault"
private const val EXTRA_SEASON_DATE = "season_date"
private const val EXTRA_RESTORE = "restore"
private const val DEMO_PHOTO_PREFIX = "demo"

private fun startDemo(scope: CoroutineScope, scenario: DemoScenario, faults: Set<DemoFault>, enter: (AppState) -> Unit) {
    runningDemo = scenario.name.lowercase()
    val clock = DemoClock(Clock.System.now())
    val model = scenario.model(clock.now()).withSampleExchange(clock.now())
    val agent = FaultedAgent(
        clock,
        model,
        faults,
        servesAgent = false,
        readFile = { path -> withContext(Dispatchers.IO) { File(path).readBytes() } },
        tileEngine = localTiles(scope, model.me?.device?.bytes ?: ByteString.EMPTY),
    )
    scope.launch {
        while (true) {
            delay(TickEvery)
            agent.advance(TickEvery)
        }
    }
    enter(AppState(agent, BuildConfig.VERSION_NAME, scope, ownSeenMedia = MemorySeenMedia(), sampleExchanges = scope.sampleExchanges()) {})
}

private fun startStudio(scope: CoroutineScope, start: StudioPick?, enter: (AppState) -> Unit) {
    runningDemo = STUDIO_STATE_PART
    enter(tileStudioApp(scope, BuildConfig.VERSION_NAME, start))
}

internal fun demoEntry(scope: CoroutineScope, enter: (AppState) -> Unit): DemoPicker? = { onClose ->
    var haptics by remember { mutableStateOf(false) }
    if (haptics) {
        HapticLabScreen(onBack = { haptics = false })
    } else {
        DemoPickerScreen(
            onBack = onClose,
            onStudio = {
                startStudio(scope, start = null, enter)
                onClose()
            },
            onPick = { scenario ->
                startDemo(scope, scenario, faults = emptySet(), enter)
                onClose()
            },
            onHaptics = { haptics = true },
        )
    }
}

internal fun demoFromIntent(scope: CoroutineScope, intent: Intent?, enter: (AppState) -> Unit): Boolean {
    val name = intent?.getStringExtra(EXTRA_DEMO) ?: return false
    if (name == STUDIO_STATE_PART) {
        startStudio(scope, demoRestore(intent)[STUDIO_STATE_PART]?.let(StudioPick::parse), enter)
        return true
    }
    val scenario = DemoScenario.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return false
    startDemo(scope, scenario, demoFaults(intent), enter)
    return true
}

internal fun demoPick(context: Context, intent: Intent?): (suspend () -> TakenMedia)? {
    if (intent?.getBooleanExtra(EXTRA_PHOTO, false) != true) return null
    return {
        val bytes = Res.readBytes("files/${SampleImages.cat.file}")
        withContext(Dispatchers.IO) {
            val file = newOutgoingFile(context, DEMO_PHOTO_PREFIX, "")
            file.writeBytes(bytes)
            TakenMedia.Photo(file.path)
        }
    }
}

private fun demoFaults(intent: Intent?): Set<DemoFault> = DemoFault.parse(intent?.getStringExtra(EXTRA_FAULT))

internal fun Platform.demoFaulted(intent: Intent?): Platform = underFaults(demoFaults(intent))

internal fun demoSeasonDate(intent: Intent?): LocalDate? = intent?.getStringExtra(EXTRA_SEASON_DATE)?.let(LocalDate::parse)

internal var runningDemo: String? = null

internal fun demoRestore(intent: Intent?): Map<String, String> = ReportState.parse(intent?.getStringExtra(EXTRA_RESTORE))

@Composable
internal fun DebugTools(dynamicColors: DynamicColors?, onDemo: (() -> Unit)?, content: @Composable () -> Unit) {
    val actions = listOfNotNull(
        DevReport.recordScreen()?.let { DebugAction("videocam", "Record screen", run = it) },
        onDemo?.let { DebugAction("groups", "Demos", run = it) },
    )
    DebugPanelHost(dynamicColors, actions, shown = !DevReport.capturesWait(), content = content)
}
