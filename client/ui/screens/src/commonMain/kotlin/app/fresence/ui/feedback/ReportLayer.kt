package app.fresence.ui.feedback

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.tile.LocalShakes
import app.fresence.ui.layer.OverlayHost
import app.fresence.ui.layer.OverlayLayers
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.ShakeTrigger
import app.fresence.ui.report.FeedbackRequest
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalTileInspector
import app.fresence.uikit.TileInspector
import kotlinx.coroutines.flow.filterNot
import kotlin.time.Duration.Companion.milliseconds

private const val CURSOR_SHAKE_KEY = "cursor_shake"
private val REPORT_SHAKE_LATENCY = 200.milliseconds

private suspend fun reportOrCapture(platform: Platform, feedback: FeedbackState, shot: FeedbackRequest) {
    if (platform.feedback?.capture(shot) != true) feedback.report(shot)
}

@Composable
internal fun ReportLayer(
    feedback: FeedbackState,
    platform: Platform,
    onReports: () -> Unit,
    overlays: OverlayLayers,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val runner = LocalRunner.current
    val screen = rememberGraphicsLayer()
    val inspector = remember { TileInspector() }
    val feedbackUi by feedback.ui.collectAsStateWithLifecycle()
    val request = feedbackUi.request
    val shake = platform.shakeToReport
    val shakeToReport = shake?.enabledState()?.value ?: false
    val shakeSamples = (shake?.trigger as? ShakeTrigger.Device)?.samples
    val cursorShake = shake?.trigger == ShakeTrigger.Cursor
    val reportsOnShake = shakeToReport && (shakeSamples != null || cursorShake)
    val composeHaptics = LocalHapticFeedback.current
    val haptics = remember(platform, composeHaptics) { Haptics(platform.haptics, composeHaptics) }
    suspend fun reportScreen() {
        val shot = FeedbackRequest(screenshot = screen.toImageBitmap(), tiles = inspector.snapshot())
        reportOrCapture(platform, feedback, shot)
    }
    val shakeClaim = remember { ShakeClaim() }
    if (shakeToReport && shakeSamples != null && request == null) {
        LaunchedEffect(shakeSamples) {
            shakeSamples(REPORT_SHAKE_LATENCY).filterNot { shakeClaim.held }.shakeCharges().collect { charge ->
                haptics.feel(charge)
                if (charge.shake) reportScreen()
            }
        }
    }
    val crashed = feedbackUi.crashed
    LaunchedEffect(platform) {
        if (platform.takeCrashedLastRun()) feedback.crashedLastRun()
    }
    val feedbackEntry = remember(crashed) {
        FeedbackEntry(CrashOffer(crashed, feedback::reportCrash), feedback::report)
    }
    CompositionLocalProvider(
        LocalHaptics provides haptics,
        LocalFeedback provides feedbackEntry,
        LocalTileInspector provides inspector.takeIf { reportsOnShake },
        LocalShakes provides rememberShakes(shakeSamples, cursorShake, shakeClaim),
    ) {
        val cursorShakeModifier = if (cursorShake && shakeToReport && request == null) {
            Modifier.onCursorShake { runner.run(CURSOR_SHAKE_KEY, { reportScreen() }) }
        } else {
            Modifier
        }
        Box(modifier.fillMaxSize().then(if (reportsOnShake) Modifier.recordedInto(screen).then(inspector.root()) else Modifier).then(cursorShakeModifier)) {
            val report: @Composable () -> Unit = { request?.let { FeedbackSheet(feedback, platform, it, onReports, onDismiss = feedback::dismissReport) } }
            OverlayHost(overlays.copy(report = report), content = content)
        }
    }
}
