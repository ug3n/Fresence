package app.fresence.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.SessionState
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import app.fresence.ui.platform.KeyringNotice
import app.fresence.ui.platform.SelfUpdate
import app.fresence.ui.platform.StagedUpdate
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_MS = 16L
private const val FAILED_NOTE = "The update did not finish. Try again"
private const val BUTTON = "Update"
private const val RESTART = "Restart"

private class StagedRelease :
    Updater,
    StagedUpdate {
    override val download = MutableStateFlow<UpdateDownload?>(null)
    override val ready = MutableStateFlow<String?>(null)
    override val installerBlocked = MutableStateFlow(false)
    var downloads = 0
    var restarts = 0

    override suspend fun update(): String {
        downloads++
        ready.value = "2.0"
        return "2.0"
    }

    override fun restart() {
        restarts++
    }

    override fun showInstaller() = Unit
}

private class UpgradeAgent(sample: SampleAgent, override val updater: Updater) : Agent by sample {
    override val model = MutableStateFlow(sample.model.value.copy(session = SessionState.UpgradeRequired("2.0")))
}

@OptIn(ExperimentalTestApi::class)
class UpdateScreenMotionTest : MainClockTest() {
    private fun ComposeUiTest.screen(start: UpdateAction): (UpdateAction) -> Unit {
        val action = mutableStateOf(start)
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    WithRunner { UpdateRequiredScreen(AppStage.UpdateRequired("1.0", "2.0", action.value), onUpdate = {}) }
                }
            }
        }
        mainClock.advanceTimeBy(1000)
        return { action.value = it }
    }

    private fun ComposeUiTest.buttons() = onAllNodesWithText(BUTTON).fetchSemanticsNodes().size

    private fun ComposeUiTest.redInk(): Float {
        val pixels = onNodeWithText(FAILED_NOTE).captureToImage().toPixelMap()
        var sum = 0f
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) sum += pixels[x, y].red
        return sum
    }

    @Test
    fun aDownloadedUpdateOffersRestartNotAnotherDownload() = runEagerOnMainClock {
        val release = StagedRelease()
        val clock = DemoClock()
        val agent = UpgradeAgent(SampleAgent(clock), release)
        val platform = object : BarePlatform() {
            override val selfUpdate = object : SelfUpdate {
                override val staged = release
            }
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "1.0", actions) {} }
            TestShell(state, platform, actions, computer = true, clock = clock)
        }
        waitForIdle()
        onNodeWithText(BUTTON).performClick()
        waitForIdle()
        assertEquals(0, buttons(), "the Update button came back after the download")
        onNodeWithText(RESTART).performClick()
        assertEquals(1, release.restarts)
        assertEquals(1, release.downloads)
    }

    @Test
    fun aLockedKeyringAtStartIsNotABlankWindowAndFadesOutOverHome() = runComposeUiTest {
        var unlocks = 0
        val notice = mutableStateOf<KeyringNotice?>(KeyringNotice.Locked(prompting = false) { unlocks++ })
        val waiting = mutableStateOf(true)
        mainClock.autoAdvance = false
        setContent { KeyringWaitScreen(waiting.value, notice.value, dynamicColors = null, rememberCoroutineScope()) }
        mainClock.advanceTimeBy(1000)
        onNodeWithText("Unlock").performClick()
        assertEquals(1, unlocks)
        waiting.value = false
        notice.value = null
        mainClock.advanceTimeBy(FRAME_MS * 2)
        onNodeWithText("Unlock to continue").assertExists()
        mainClock.advanceTimeBy(1000)
        onNodeWithText("Unlock to continue").assertDoesNotExist()
    }

    private fun ComposeUiTest.lostKey(): List<Boolean> {
        val startOvers = mutableListOf<Boolean>()
        mainClock.autoAdvance = false
        setContent { KeyringWaitScreen(waiting = true, KeyringNotice.KeyLost { startOvers += it }, dynamicColors = null, rememberCoroutineScope()) }
        mainClock.advanceTimeBy(1000)
        return startOvers
    }

    private fun ComposeUiTest.click(text: String) {
        onNodeWithText(text).performClick()
        mainClock.advanceTimeBy(1000)
    }

    @Test
    fun aLostKeyStartsOverOnlyAfterTheSecondStep() = runComposeUiTest {
        val startOvers = lostKey()
        click("Create a new account")
        onNodeWithText("The old account will be lost").assertExists()
        click("Back")
        onNodeWithText("The old account will be lost").assertDoesNotExist()
        assertEquals(emptyList(), startOvers)
        click("Create a new account")
        click("Create new")
        assertEquals(listOf(false), startOvers)
    }

    @Test
    fun aLostKeyLeadsToAnotherDeviceAfterItsOwnStep() = runComposeUiTest {
        val startOvers = lostKey()
        click("Sign in from another device")
        assertEquals(emptyList(), startOvers)
        click("Continue")
        assertEquals(listOf(true), startOvers)
    }

    @Test
    fun aDoubleClickOnNewAccountDoesNotLoseTheOldOne() = runComposeUiTest {
        val startOvers = lostKey()
        onNodeWithText("Create a new account").performClick()
        mainClock.advanceTimeBy(300)
        onNodeWithText("Create new").performClick()
        mainClock.advanceTimeBy(1000)
        assertEquals(emptyList(), startOvers)
        onNodeWithText("The old account will be lost").assertExists()
    }

    @Test
    fun theUpdateButtonStaysInPlaceWhenTheNoteComes() = runComposeUiTest {
        val show = screen(UpdateAction.Ready)
        val before = onNodeWithText(BUTTON).fetchSemanticsNode().boundsInRoot
        show(UpdateAction.Failed)
        mainClock.advanceTimeBy(1000)
        assertEquals(before, onNodeWithText(BUTTON).fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun failedNoteFadesInInsteadOfCutting() = runComposeUiTest {
        val show = screen(UpdateAction.Ready)
        show(UpdateAction.Failed)
        mainClock.advanceTimeBy(FRAME_MS * 9)
        val middle = if (onAllNodesWithText(FAILED_NOTE).fetchSemanticsNodes().isEmpty()) 0f else redInk()
        mainClock.advanceTimeBy(1000)
        val settled = redInk()
        assertTrue(settled > 0f, "the failed note never showed")
        assertTrue(middle < settled * 0.9f, "the failed note was at $middle of $settled 144 ms after the flip")
    }

    @Test
    fun runningBarAndOldButtonShareTheFramesAfterTheFlip() = runComposeUiTest {
        val show = screen(UpdateAction.Ready)
        assertEquals(1, buttons())
        show(UpdateAction.Running(null))
        mainClock.advanceTimeBy(FRAME_MS * 2)
        assertEquals(2, buttons(), "the old Ready button was cut at once instead of fading out")
        mainClock.advanceTimeBy(1000)
        assertEquals(1, buttons())
    }

    @Test
    fun progressTicksDoNotReenterTheBottomSlot() = runComposeUiTest {
        val show = screen(UpdateAction.Running(UpdateDownload(10, 100)))
        show(UpdateAction.Running(UpdateDownload(50, 100)))
        mainClock.advanceTimeBy(FRAME_MS * 2)
        assertEquals(1, buttons())
    }
}
