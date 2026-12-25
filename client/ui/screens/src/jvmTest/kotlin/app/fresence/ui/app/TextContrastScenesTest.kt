package app.fresence.ui.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.uikit.captureToImage
import app.fresence.uikit.textContrastProblems
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class TextContrastScenesTest : MainClockTest() {
    private fun ComposeUiTest.shell(theme: SystemTheme) {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        mainClock.autoAdvance = false
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            CompositionLocalProvider(LocalSystemTheme provides theme) {
                TestShell(state, BarePlatform(), actions, computer = false, clock = clock)
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun ComposeUiTest.report(scene: String) {
        val problems = textContrastProblems()
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().size
        val corner = onRoot().captureToImage().toPixelMap()[1, 1]
        File(REPORT_DIR, "$scene.txt").apply { parentFile.mkdirs() }.writeText("texts=$texts corner=$corner\n" + problems.joinToString("\n") + "\n")
        println("text_contrast scene=$scene texts=$texts corner=$corner problems=${problems.size}")
        assertTrue(texts > 0, "no text found in $scene")
        assertTrue(problems.size < MAX_REPORTED, "the contrast probe flags nearly every text in $scene; the probe is off: ${problems.take(5)}")
    }

    @Test
    fun homeLight() = runSkikoOnMainClock {
        shell(SystemTheme.Light)
        report("home-light")
    }

    @Test
    fun homeDark() = runSkikoOnMainClock {
        shell(SystemTheme.Dark)
        report("home-dark")
    }

    @Test
    fun settingsLight() = runSkikoOnMainClock {
        shell(SystemTheme.Light)
        onNodeWithContentDescription("Settings").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        report("settings-light")
    }

    @Test
    fun settingsDark() = runSkikoOnMainClock {
        shell(SystemTheme.Dark)
        onNodeWithContentDescription("Settings").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        report("settings-dark")
    }

    private companion object {
        const val SETTLE_MS = 1_500L
        const val MAX_REPORTED = 40
        const val REPORT_DIR = "../../../unsynced/refactor/contrast"
    }
}
