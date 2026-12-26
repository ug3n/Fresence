package app.fresence.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoInviteLink
import app.fresence.model.Agent
import app.fresence.ui.connection.MovingAgent
import app.fresence.ui.connection.ServerDialog
import app.fresence.ui.connection.ServerState
import app.fresence.ui.onboarding.AccountScanState
import app.fresence.ui.onboarding.LinkDeviceScreen
import app.fresence.ui.onboarding.LinkDeviceSheet
import app.fresence.ui.onboarding.LinkDeviceState
import app.fresence.ui.onboarding.LinkRole
import app.fresence.ui.onboarding.OutsideLinkConfirm
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.Platform
import app.fresence.ui.rooms.JoinSheet
import app.fresence.ui.rooms.JoinState
import app.fresence.ui.settings.DevicesPage
import app.fresence.ui.settings.DevicesState
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private typealias MovedSheet = @Composable (Agent, Platform, () -> Unit) -> Unit

@OptIn(ExperimentalTestApi::class)
class FresenceSheetDialogTest {
    private class Rig {
        var dismisses = 0
        val closing = mutableStateOf(false)
    }

    private fun ComposeUiTest.host(dialog: Boolean = true, anchor: IntRect? = null): Rig {
        val rig = Rig()
        setContent {
            MaterialTheme {
                WithRunner {
                    Box(Modifier.fillMaxSize().testTag("page"))
                    FresenceSheet(onDismiss = { rig.dismisses++ }, closing = rig.closing.value, dialog = dialog, anchor = anchor) {
                        Box(Modifier.size(200.dp, 120.dp).testTag("body")) { Text("content") }
                    }
                }
            }
        }
        waitForIdle()
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        waitForIdle()
        return rig
    }

    private fun ComposeUiTest.escape() {
        onNodeWithTag("body").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
    }

    private fun ComposeUiTest.clickOutside() {
        onAllNodes(isRoot()).onFirst().performMouseInput { click(Offset(4f, 4f)) }
        waitForIdle()
    }

    @Test
    fun aDialogShowsNoDragHandle() = runComposeUiTest {
        host()
        onNodeWithTag("body").assertExists()
        assertEquals(0, onAllNodesWithTagCount(SHEET_HANDLE_TAG))
    }

    @Test
    fun aPhoneSheetKeepsItsDragHandle() = runComposeUiTest {
        host(dialog = false)
        onNodeWithTag(SHEET_HANDLE_TAG).assertExists()
    }

    @Test
    fun escapeClosesTheDialog() = runComposeUiTest {
        val rig = host()
        escape()
        assertEquals(1, rig.dismisses)
    }

    @Test
    fun aClickOutsideClosesTheDialog() = runComposeUiTest {
        val rig = host()
        clickOutside()
        assertEquals(1, rig.dismisses)
    }

    @Test
    fun aClickInsideTheDialogKeepsItOpen() = runComposeUiTest {
        val rig = host()
        onNodeWithTag("body").performMouseInput { click() }
        waitForIdle()
        assertEquals(0, rig.dismisses)
    }

    @Test
    fun escapeClosesThePopover() = runComposeUiTest {
        val rig = host(anchor = IntRect(300, 100, 500, 160))
        escape()
        assertEquals(1, rig.dismisses)
    }

    @Test
    fun aClickOutsideClosesThePopover() = runComposeUiTest {
        val rig = host(anchor = IntRect(300, 100, 500, 160))
        clickOutside()
        assertEquals(1, rig.dismisses)
    }

    @Test
    fun aClosingDialogLeavesAndReportsItOnce() = runComposeUiTest {
        val rig = host()
        rig.closing.value = true
        waitForIdle()
        assertEquals(1, rig.dismisses)
        assertEquals(0, onAllNodesWithTagCount("body"))
    }

    @Test
    fun aServerMoveThatStartedKeepsItsDialogThroughAClickOutside() = runSkikoOnMainClock(Size(1000f, 700f)) {
        val agent = MovingAgent(SampleAgent(DemoClock()))
        val desktop = object : BarePlatform() {
            override val hasHover = true
        }
        var dismisses = 0
        setContent {
            MaterialTheme {
                val state = remember { closing(ServerState(agent)) }
                Box(Modifier.fillMaxSize())
                WithRunner { ServerDialog(state, desktop, onDismiss = { dismisses++ }) }
            }
        }
        waitForIdle()
        agent.startLeaving()
        waitForIdle()
        clickOutside()
        onNodeWithText("Cancel").assertIsNotEnabled()
        assertEquals(0, dismisses)

        agent.model.value = agent.model.value.copy(serverLeaving = false)
        waitForIdle()
        clickOutside()
        assertEquals(1, dismisses)
    }

    @Test
    fun aServerMoveThatStartedKeepsTheInviteSheet() = keepsThroughAServerMove { agent, platform, onDismiss ->
        val state = remember { closing(JoinState(agent, demoInviteLink("https://other.example", Sample.friends.bytes, 1, "Friends", "Nika"))) }
        JoinSheet(state, platform, onLeave = { onDismiss() })
    }

    @Test
    fun aServerMoveThatStartedKeepsTheDeviceCodeSheet() = keepsThroughAServerMove { agent, platform, onDismiss ->
        val state = remember { closing(LinkDeviceState(agent, LinkRole.ExistingDevice, "code")) }
        LinkDeviceSheet(state, platform, onDismiss)
    }

    @Test
    fun aServerMoveThatStartedKeepsTheLinkDevicePage() = runSkikoOnMainClock(Size(1000f, 700f)) {
        val agent = MovingAgent(SampleAgent(DemoClock()))
        var backs = 0
        setContent {
            MaterialTheme {
                val state = remember { closing(LinkDeviceState(agent, LinkRole.ExistingDevice, "code")) }
                WithRunner { LinkDeviceScreen(state, BarePlatform(), onBack = { backs++ }, onDone = {}) }
            }
        }
        waitForIdle()
        agent.startLeaving()
        waitForIdle()
        onNodeWithContentDescription("Back").performClick()
        waitForIdle()
        assertEquals(0, backs)

        agent.model.value = agent.model.value.copy(serverLeaving = false)
        waitForIdle()
        onNodeWithContentDescription("Back").performClick()
        waitForIdle()
        assertEquals(1, backs)
    }

    @Test
    fun aServerMoveThatStartedKeepsTheOutsideDeviceConfirm() {
        val code = runBlocking { OnboardingAgent(DemoClock()).newDeviceCode().first() }
        keepsThroughAServerMove(quiet = "Cancel") { agent, platform, onDismiss ->
            val state = remember { closing(AccountScanState(agent, code)) }
            OutsideLinkConfirm(state, platform, onDismiss)
        }
    }

    private fun keepsThroughAServerMove(quiet: String = "Not now", sheet: MovedSheet) = runSkikoOnMainClock(Size(1000f, 700f)) {
        val agent = MovingAgent(SampleAgent(DemoClock()))
        val desktop = object : BarePlatform() {
            override val hasHover = true
        }
        var dismisses = 0
        setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize())
                WithRunner { sheet(agent, desktop) { dismisses++ } }
            }
        }
        waitForIdle()
        agent.startLeaving()
        waitForIdle()
        clickOutside()
        onNodeWithText(quiet).performClick()
        waitForIdle()
        assertEquals(0, dismisses)

        agent.model.value = agent.model.value.copy(serverLeaving = false)
        waitForIdle()
        clickOutside()
        assertEquals(1, dismisses)
    }

    @Test
    fun escapeInTheDeviceNameDropsItAndLeavesTheDialogOpen() = runSkikoOnMainClock(Size(1000f, 700f)) {
        lateinit var state: DevicesState
        setContent {
            state = remember { closing(DevicesState(SampleAgent(DemoClock()))).also { it.open(Sample.phone) } }
            MaterialTheme { WithRunner { DevicesPage(state, BarePlatform(), asDialog = true, onBack = null) } }
        }
        waitForIdle()
        val old = state.ui.sheetRow!!.name

        onNodeWithContentDescription("Rename").performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("Work phone")
        onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(Sample.phone, state.ui.sheet?.device)
        assertFalse(state.ui.renaming)
        assertEquals(old, state.ui.sheetRow!!.name)
    }

    @Test
    fun closingTheDeviceDialogByAClickOutsideSavesTheTypedName() = runSkikoOnMainClock(Size(1000f, 700f)) {
        lateinit var state: DevicesState
        setContent {
            state = remember { closing(DevicesState(SampleAgent(DemoClock()))).also { it.open(Sample.phone) } }
            MaterialTheme { WithRunner { DevicesPage(state, BarePlatform(), asDialog = true, onBack = null) } }
        }
        waitForIdle()

        onNodeWithContentDescription("Rename").performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("Work phone")
        clickOutside()
        assertEquals("Work phone", state.ui.view.rows.first { it.id == Sample.phone }.name)
    }

    private fun ComposeUiTest.onAllNodesWithTagCount(tag: String) = onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}
