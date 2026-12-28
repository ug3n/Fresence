package app.fresence.desktop.flyout

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.room.Lifetime
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runDesktopComposeUiTest
import kotlinx.coroutines.MainScope
import kotlinx.datetime.TimeZone
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours

@OptIn(ExperimentalTestApi::class)
class FlyoutHideTest {
    private val clock = DemoClock()
    private val now = clock.now()
    private val agent = SampleAgent(clock)
    private val panels = FlyoutActionsState(LogReports { now }, MainScope(), OkHttpClient(), {}) {}
    private val flyout = FlyoutState(agent, clock, TimeZone.UTC)

    private fun hiddenUntil(): Long? = agent.model.value.me?.content?.incognito?.until?.getEpochSecond()

    @Test
    fun sendIsOffWhenNoRoomCanTakeThePhoto() = runDesktopComposeUiTest {
        panels.show(FlyoutPanel.Preview("photo.jpg"))
        open(canPost = false)
        onNodeWithText("Send").assertIsNotEnabled()
    }

    @Test
    fun aVideoIsNotHandedToTheWindowWhenNoRoomCanTakeIt() = runDesktopComposeUiTest {
        panels.show(FlyoutPanel.Video("trip.mp4"))
        open(canPost = false)
        onNodeWithText("Open the window").assertIsNotEnabled()
    }

    private fun ComposeUiTest.open(canPost: Boolean = true) {
        setContent {
            CompositionLocalProvider(
                LocalNow provides mutableStateOf(now),
                LocalZone provides TimeZone.UTC,
                LocalRunner provides rememberRunner(rememberCoroutineScope()),
            ) {
                MaterialTheme {
                    FlyoutActions(panels, flyout, DesktopPlatform(), lifetime = Lifetime.DAY, canPost = canPost, takesDrops = false, onPicking = {})
                }
            }
        }
    }

    @Test
    fun aDurationHidesWithItsEndAndShowUpOpensTheCardAgain() = runDesktopComposeUiTest {
        open()
        onNodeWithText("Go hidden").performClick()
        onNodeWithText("1 hour").performClick()
        waitForIdle()
        onNodeWithText("Show up").assertExists()
        assertEquals((now + 1.hours).epochSeconds, hiddenUntil())

        onNodeWithText("Show up").performClick()
        waitForIdle()
        onNodeWithText("Go hidden").assertExists()
        assertNull(agent.model.value.me?.content?.incognito)
    }
}
