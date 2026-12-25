package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.boundsOf
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.ui.feedback.FeedbackForm
import app.fresence.ui.feedback.FeedbackState
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.platform.Platform
import app.fresence.ui.report.FeedbackDraft
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.report.FeedbackRequest
import app.fresence.ui.report.MemorySentReports
import app.fresence.ui.report.SentReports
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val DURATION_MS = 2200
private const val SEND_AT_MS = 400
private const val SLOWDOWN = 3
private const val CODE = "K7QX"

// The feedback form sent at 400 ms: the form leaves and the thanks screen rises, real speed and 3x (`feedback-send/send.mp4`, `send-slow.mp4`).
class FeedbackSentMockups {
    private val platform = object : Platform by DesktopPlatform() {
        override val feedback = object : FeedbackChannel {
            override suspend fun send(report: FeedbackReport): String = CODE
        }
        override val sentReports: SentReports = object : SentReports by MemorySentReports() {
            override val draft = MutableStateFlow(FeedbackDraft(message = "The notice slides in too late"))
        }
    }

    private fun scene() = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
        val scope = rememberCoroutineScope()
        val state = remember { FeedbackState(SampleAgent(DemoClock()), platform.sentReports, "render") }
        DisposableEffect(state) { onDispose { state.close() } }
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            LocalRunner provides rememberRunner(scope),
            LocalContentColor provides scheme.onSurface,
        ) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                Column(Modifier.fillMaxSize().background(scheme.surface).padding(16.dp), verticalArrangement = Arrangement.Bottom) {
                    FeedbackForm(state, platform, FeedbackRequest(), onDone = {}, keyboardOpen = false)
                }
            }
        }
    }

    private fun SemanticsNode.hasText(text: String) = config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true

    private fun record(name: String, slowdown: Int) = scene().use { scene ->
        scene.settle(waitMs = 500).close()
        var lastMs = -1
        saveVideo("feedback-send/$name", scene, DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
            if (ms == lastMs) return@saveVideo
            if (lastMs < SEND_AT_MS && ms >= SEND_AT_MS) {
                val at = checkNotNull(scene.boundsOf { it.hasText("Send") }).center
                scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
                scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
            }
            lastMs = ms
        }
    }

    @Test
    fun send() {
        record("send", 1)
        record("send-slow", SLOWDOWN)
    }
}
