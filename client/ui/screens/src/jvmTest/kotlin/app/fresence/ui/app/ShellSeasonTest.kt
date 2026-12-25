package app.fresence.ui.app

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.uikit.captureToImage
import fresence.local.v1.Config
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SNOW_SETTLED_MS = 11_000L
private const val SNOW_MIN_PIXELS = 300

@OptIn(ExperimentalTestApi::class)
class ShellSeasonTest : MainClockTest() {
    @Test
    fun theShellSnowsByThePlatformSeasonDateNotByTheWallClock() {
        val summer = LocalDate(2026, 6, 15)
        homePixels(summer)
        val inSeason = homePixels(LocalDate(2026, 12, 25))
        val offSeason = homePixels(summer)
        val snow = inSeason.indices.count { inSeason[it] != offSeason[it] }
        assertTrue(snow > SNOW_MIN_PIXELS, "only $snow pixels differ between the home in and out of the season")
    }

    private fun homePixels(date: LocalDate): IntArray {
        var pixels = IntArray(0)
        runEagerOnMainClock {
            val clock = DemoClock()
            val agent = OnboardingAgent(clock, Config(generated_name = "Quiet Otter"))
            val platform = object : BarePlatform() {
                override val seasonDate: LocalDate? = date
            }
            setContent {
                val actions = rememberCoroutineScope()
                val state = remember { AppState(agent, "test", actions) {} }
                TestShell(state, platform, actions, computer = false, clock = clock)
            }
            waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.me != null }
            waitForIdle()
            mainClock.advanceTimeBy(SNOW_SETTLED_MS)
            waitForIdle()
            pixels = onRoot().captureToImage().toPixelMap().buffer.copyOf()
        }
        return pixels
    }
}
