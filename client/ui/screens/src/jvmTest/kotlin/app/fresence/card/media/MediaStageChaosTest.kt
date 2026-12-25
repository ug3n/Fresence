@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.media

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.tile.PhoneWindow
import app.fresence.media.ViewerPhase
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class MediaStageChaosTest : MediaStageRig() {
    @Test
    fun twitchyTouchesOnTheFullScreenViewerLandOnAPageOrCloseItAndNeverLeaveItHalfDismissed() {
        val touches = twitchyTouches(SEED_TOUCHES)
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(touches)) { twitchyViewer(touches) }
    }

    @Test
    fun aTapOnTheClosingViewerDoesNotReachTheTileBelow() = runSkikoComposeUiTest(PhoneWindow) {
        openSeries()
        val viewer = checkNotNull(screen).opened.single()
        onNodeWithContentDescription(CLOSE).performTouchInput { click() }
        frame()
        onRoot().performTouchInput { click(center) }
        repeat(SETTLE_FRAMES) { frame() }
        assertEquals(ViewerPhase.Closed, viewer.phase)
    }

    @Test
    fun tapsAndBacksAtRandomFramesOfTheTileOpenAndCloseLeaveItOpenOrClosedMatchingTheLastInputAndKeepTheOpenTilesBackFromThePage() {
        val inputs = twitchyTouches(TILE_INPUTS)
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(inputs)) { stormTile(inputs) }
    }

    private companion object {
        const val SEED_TOUCHES = 40
    }
}
