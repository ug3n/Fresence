package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.boundsOf
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.model.UpdateDownload
import app.fresence.protocol.FeedbackReport
import app.fresence.protocol.FeedbackReportStatus
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.SentReport
import app.fresence.ui.settings.AboutHeader
import app.fresence.ui.settings.AvatarEditState
import app.fresence.ui.settings.ProfilePage
import app.fresence.ui.settings.ReadyUpdate
import app.fresence.ui.settings.ReportsScreen
import app.fresence.ui.settings.SettingsState
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val SLOWDOWN = 3
private const val DURATION_MS = 2400
private const val FIRST_MS = 400
private const val SECOND_MS = 1400
private const val THIRD_MS = 1900

// Settings transitions (`settings-motion/`): the closed reports open at 400 ms and close at 1400 ms; the update control goes
// check -> checking -> download -> restart at 400, 1400 and 1900 ms; the avatar editor closes at 400 ms. Real speed and 3x.
class SettingsMotionMockups {
    private fun scene(content: @Composable () -> Unit) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            LocalRunner provides rememberRunner(rememberCoroutineScope()),
            LocalContentColor provides scheme.onSurface,
        ) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                Box(Modifier.fillMaxSize().background(scheme.surface)) { content() }
            }
        }
    }

    private fun record(name: String, steps: Map<Int, (ImageComposeScene) -> Unit>, content: @Composable () -> Unit) {
        listOf(name to 1, "$name-slow" to SLOWDOWN).forEach { (file, slowdown) ->
            scene(content).use { scene ->
                scene.settle(waitMs = 500).close()
                var lastMs = -1
                saveVideo("settings-motion/$file", scene, DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
                    if (ms == lastMs) return@saveVideo
                    steps.forEach { (at, step) -> if (lastMs < at && ms >= at) step(scene) }
                    lastMs = ms
                }
            }
        }
    }

    private fun ImageComposeScene.tap(text: String) {
        val at = checkNotNull(boundsOf { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }).center
        sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
        sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
    }

    private fun report(code: String, message: String) = SentReport(
        code,
        FeedbackKind.BUG,
        message,
        DEMO_START,
        claimed = true,
        seenAt = DEMO_START,
        server = FeedbackReport(code = code, kind = "bug", title = message, status = FeedbackReportStatus.DONE, createdAt = DEMO_START, updatedAt = DEMO_START),
    )

    @Test
    fun closedReports() {
        val reports = listOf(report("K7QX", "Card stuck"), report("M4TR", "Track end missing"), report("P2LZ", "Clip plays twice"))
        record("closed", mapOf(FIRST_MS to { it.tap("Closed") }, SECOND_MS to { it.tap("Closed") })) {
            ReportsScreen(reports, onOpen = {}, onReadAll = {}, onBack = {})
        }
    }

    @Test
    fun updateControl() {
        var checking by mutableStateOf(false)
        var download by mutableStateOf<UpdateDownload?>(null)
        var ready by mutableStateOf<ReadyUpdate?>(null)
        val steps = mapOf<Int, (ImageComposeScene) -> Unit>(
            FIRST_MS to { checking = true },
            SECOND_MS to { download = UpdateDownload(received = 3_145_728, total = 12_582_912) },
            THIRD_MS to { ready = ReadyUpdate(blocked = false, summary = "Version 1.1 is ready", action = "Restart", onClick = {}) },
        )
        record("update", steps) { AboutHeader("Version 1.0", ready, download, canCheck = true, checking = checking, onCheck = {}) }
    }

    @Test
    fun avatarClose() {
        record("avatar", mapOf(FIRST_MS to { avatar?.cancel() })) {
            val state = remember { SettingsState(SampleAgent(DemoClock()), "0.9.0").also { it.avatar.start() } }
            avatar = state.avatar
            ProfilePage(state, DesktopPlatform(), onBack = {})
        }
    }

    private var avatar: AvatarEditState? = null
    private val scope = CoroutineScope(Dispatchers.Unconfined)
}
