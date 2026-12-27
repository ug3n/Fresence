@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.tapText
import app.fresence.ui.feedback.FeedbackForm
import app.fresence.ui.feedback.FeedbackState
import app.fresence.ui.platform.LogSharing
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.ScreenshotSource
import app.fresence.ui.report.FeedbackRequest
import app.fresence.ui.report.MemorySentReports
import app.fresence.ui.report.SentReports
import app.fresence.uikit.KeyboardInsets
import app.fresence.uikit.LocalKeyboardInsets
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.StoodHeight
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 480
private const val SCALE = 2f
private const val DURATION_MS = 2000
private const val SLOWDOWN = 3
private const val SHOT_WIDTH = 160
private const val SHOT_HEIGHT = 90
private const val ADD_LABEL = "Add a screenshot"
private const val SHOT_LABEL = "Screenshot"
private const val LOG_LABEL = "Last day of logs"
private const val LOOK = "after"

// The feedback form with the keyboard open (chips) and the crash note. Run it on the new code for `after`, on the old Feedback.kt for `before`
// (set LOOK to "before"; an environment variable does not reach the Gradle daemon or an offload host); output `feedback-chips/<state>-<look>.mp4` and `-slow.mp4`.
class FeedbackChipsMockups {
    private val look = LOOK

    private val picked = ImageBitmap(SHOT_WIDTH, SHOT_HEIGHT).also {
        Canvas(it).drawRect(
            0f,
            0f,
            SHOT_WIDTH.toFloat(),
            SHOT_HEIGHT.toFloat(),
            Paint().apply {
                color =
                    Color(0xFF3D7FA8)
            },
        )
    }

    private val platform = object : Platform by DesktopPlatform() {
        override val logSharing = object : LogSharing {
            override suspend fun logs(): String = ""

            override suspend fun share(description: String) = Unit
        }
        override val screenshots = object : ScreenshotSource {
            override suspend fun pick(): ImageBitmap = picked

            override fun pasted(): ImageBitmap? = null
        }
        override val sentReports: SentReports = MemorySentReports()
    }

    private fun scene(request: androidx.compose.runtime.State<FeedbackRequest>) =
        ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
            val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
            val scope = rememberCoroutineScope()
            val state = remember { FeedbackState(SampleAgent(DemoClock()), platform.sentReports, "render") }
            DisposableEffect(state) { onDispose { state.close() } }
            CompositionLocalProvider(
                LocalKeyboardInsets provides KeyboardInsets(WindowInsets(bottom = 1), WindowInsets(bottom = 1), StoodHeight(), comesOnFocus = false),
                LocalNow provides remember { mutableStateOf(DEMO_START) },
                LocalRunner provides rememberRunner(scope),
                LocalContentColor provides scheme.onSurface,
            ) {
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                    Column(Modifier.fillMaxSize().background(scheme.surface).padding(16.dp), verticalArrangement = Arrangement.Bottom) {
                        FeedbackForm(state, platform, request.value, onDone = {})
                    }
                }
            }
        }

    private class Action(val atMs: Int, val run: ImageComposeScene.() -> Unit)

    private fun record(state: String, slowdown: Int, request: androidx.compose.runtime.State<FeedbackRequest>, actions: List<Action>) =
        scene(request).use { scene ->
            scene.settle(waitMs = 500).close()
            var lastMs = -1
            saveVideo(
                "feedback-chips/$state-$look" + if (slowdown ==
                    1
                ) {
                    ""
                } else {
                    "-slow"
                },
                scene,
                DURATION_MS,
                slowdown = slowdown,
                startNanos = 1_000_000_000L,
            ) { ms ->
                if (ms == lastMs) return@saveVideo
                actions.filter { it.atMs in (lastMs + 1)..ms }.forEach { it.run(scene) }
                lastMs = ms
            }
        }

    private fun run(
        state: String,
        request: () -> androidx.compose.runtime.MutableState<FeedbackRequest> = {
            mutableStateOf(FeedbackRequest())
        },
        actions: (androidx.compose.runtime.MutableState<FeedbackRequest>) -> List<Action>,
    ) {
        for (slowdown in listOf(1, SLOWDOWN)) {
            val request = request()
            record(state, slowdown, request, actions(request))
        }
    }

    private fun tap(atMs: Int, text: String) = Action(atMs) { check(tapText(text)) { "no $text" } }

    @Test
    fun screenshotAttached() = run("screenshot-add") { listOf(tap(400, ADD_LABEL)) }

    @Test
    fun screenshotRemoved() = run("screenshot-toggle", {
        mutableStateOf(FeedbackRequest(screenshot = picked))
    }) { listOf(tap(400, SHOT_LABEL), tap(1200, SHOT_LABEL)) }

    @Test
    fun logToggled() = run("log") { listOf(tap(400, LOG_LABEL), tap(1200, LOG_LABEL)) }

    @Test
    fun crashNote() = run("crash") { request -> listOf(Action(400) { request.value = FeedbackRequest(afterCrash = true) }) }
}
