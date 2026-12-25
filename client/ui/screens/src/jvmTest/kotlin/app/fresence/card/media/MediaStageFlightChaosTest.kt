package app.fresence.card.media

import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.card.tile.PhoneWindow
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class MediaStageFlightChaosTest : MediaStageRig() {
    @Test
    fun twitchyTouchesThatCatchTheViewerFlyingOpenLeaveItOpenOrClosedAndNeverHalfDismissed() {
        val touches = twitchyTouches(FLIGHT_TOUCHES)
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(touches)) { twitchyOpenFlight(touches) }
    }
}
