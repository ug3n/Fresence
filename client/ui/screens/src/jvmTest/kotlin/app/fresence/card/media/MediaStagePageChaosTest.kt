package app.fresence.card.media

import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.card.tile.PhoneWindow
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class MediaStagePageChaosTest : MediaStageRig() {
    @Test
    fun twitchyPageSwipesKeepDotsAndBottomControlsOnTheirPageAndStillDragClosed() {
        val touches = twitchyTouches(120)
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(touches)) { twitchyViewer(touches, 20261126) }
    }
}
