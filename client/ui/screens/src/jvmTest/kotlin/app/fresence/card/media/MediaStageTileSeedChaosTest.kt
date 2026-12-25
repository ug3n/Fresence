package app.fresence.card.media

import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.card.tile.PhoneWindow
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitchyTimeout
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class MediaStageTileSeedChaosTest : MediaStageRig() {
    @Test
    fun tileSeed20261118UpToTouch129KeepsDotsOnTheLandedPostAtEveryTouch() = runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(130)) {
        twitchyViewer(130, regression = true)
    }
}
