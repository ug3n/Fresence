package app.fresence.ui.connection

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import app.fresence.ui.BarScrim
import app.fresence.uikit.chaos
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SCRIM_AREA = "connection_scrim_area"
private const val SCRIM_SEED = 20261215
private const val SCRIM_TOUCHES = 150
private const val SCRIM_REACH = 120f

@OptIn(ExperimentalTestApi::class)
class ConnectionScrimChaosTest {
    @Test
    fun twitchyTouchesOnTheScrimCloseThePanelOnlyForATap() {
        val touches = twitchyTouches(SCRIM_TOUCHES)
        runComposeUiTest(testTimeout = twitchyTimeout(touches)) {
            mainClock.autoAdvance = false
            var closes = 0
            setContent {
                MaterialTheme {
                    Box(Modifier.fillMaxSize().testTag(SCRIM_AREA)) {
                        BarScrim(open = true, onTap = { closes++ })
                    }
                }
            }
            mainClock.advanceTimeBy(500)
            val run = chaos(SCRIM_SEED, touches, listOf("tapped", "cancelled", "doubled", "other"), cancels = true, minPlayed = 0) {
                val before = closes
                val touch = twitch(onNodeWithTag(SCRIM_AREA), SCRIM_REACH)
                frame()
                val kind = when {
                    touch.cancelled -> "cancelled"
                    touch.doubled -> "doubled"
                    touch.tapped -> "tapped"
                    else -> "other"
                }
                played(kind)
                if (touch.tapShaped && (touch.cancelled || touch.doubled)) assertEquals(before, closes, "${what()}: a $kind tap closes the panel")
                if (touch.tapped) assertEquals(before + 1, closes, "${what()}: a tap closes the panel once")
                true
            }
            assertTrue(run.count("tapped") > 0 && run.count("cancelled") > 0, "the run played taps and cancels")
        }
    }
}
