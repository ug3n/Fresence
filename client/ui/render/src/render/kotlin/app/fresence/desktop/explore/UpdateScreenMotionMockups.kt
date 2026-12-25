package app.fresence.desktop.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.model.UpdateDownload
import app.fresence.ui.app.AppStage
import app.fresence.ui.app.UpdateAction
import app.fresence.ui.app.UpdateRequiredScreen
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import kotlinx.datetime.TimeZone
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 700
private const val SCALE = 2f
private const val SLOWDOWN = 3
private const val DURATION_MS = 4400
private const val RUNNING_MS = 500
private const val TICK_MS = 100
private const val FAILED_MS = 2200
private const val RETRY_MS = 3400
private const val TICKS = 15

class UpdateScreenMotionMockups {
    private val action = mutableStateOf<UpdateAction>(UpdateAction.Ready)

    private fun scene() = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            LocalZone provides TimeZone.UTC,
            LocalRunner provides rememberRunner(rememberCoroutineScope()),
            LocalContentColor provides scheme.onSurface,
        ) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                Box(Modifier.fillMaxSize()) {
                    UpdateRequiredScreen(AppStage.UpdateRequired("0.21.0", "0.22.0", action.value), onUpdate = {})
                }
            }
        }
    }

    private fun at(ms: Int): UpdateAction = when {
        ms >= RETRY_MS -> UpdateAction.Running(null)
        ms >= FAILED_MS -> UpdateAction.Failed
        ms >= RUNNING_MS -> UpdateAction.Running(UpdateDownload((ms - RUNNING_MS) / TICK_MS * 100L / TICKS, 100))
        else -> UpdateAction.Ready
    }

    private fun record(name: String, slowdown: Int) = scene().use { scene ->
        action.value = UpdateAction.Ready
        scene.settle(waitMs = 500).close()
        saveVideo("update-screen/$name", scene, DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms -> action.value = at(ms) }
    }

    @Test
    fun flow() {
        record("update", 1)
        record("update-slow", SLOWDOWN)
    }
}
