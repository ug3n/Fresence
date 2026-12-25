package app.fresence.ui.app

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.GoneReason
import app.fresence.model.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val SHOW_CODE = "Link to phone"
private const val LINK_TITLE = "Link this computer"
private const val UPDATE_TITLE = "Update Fresence"
private const val SIGNED_OUT_START_OVER = "Start over"

private class StageSampleAgent(private val sample: SampleAgent) : Agent by sample {
    val state = MutableStateFlow(sample.model.value)
    override val model: StateFlow<AppModel> = state
}

private data class Frame(val outgoing: Boolean, val incoming: Boolean)

@OptIn(ExperimentalTestApi::class)
class StageSwapTest : MainClockTest() {
    @Test
    fun homeStaysUntilTheLinkScreenHasDrawn() = runEagerOnMainClock {
        val agent = linkingAgent()
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = true)
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsDescription("Settings") }
        val home = agent.state.value
        mainClock.autoAdvance = false
        agent.state.value = home.copy(me = null, session = SessionState.NoAccount, config = home.config.copy(linking = true))
        val frames = framesUntil(outgoing = { showsDescription("Settings") }, incoming = { showsText(LINK_TITLE) })
        assertNoEmptyFrame(frames)
        val first = frames.first { it.incoming }
        assertTrue(first.outgoing, "the link screen drew before home had a frame under it: $frames")
    }

    @Test
    fun theLinkScreenStaysUntilHomeHasDrawn() = runEagerOnMainClock {
        val agent = linkingAgent()
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = true)
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsDescription("Settings") }
        val home = agent.state.value
        agent.state.value = home.copy(me = null, session = SessionState.NoAccount, config = home.config.copy(linking = true))
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText(LINK_TITLE) }
        mainClock.autoAdvance = false
        agent.state.value = home
        val frames = framesUntil(outgoing = { showsText(LINK_TITLE) }, incoming = { showsDescription("Settings") })
        assertNoEmptyFrame(frames)
        val first = frames.first { it.incoming }
        assertTrue(first.outgoing, "home drew before the link screen had a frame under it: $frames")
    }

    private fun linkingAgent() = StageSampleAgent(SampleAgent(DemoClock()))

    @Test
    fun homeStaysUntilTheUpdateScreenHasDrawn() = forcedStage(
        SessionState.UpgradeRequired("99.0.0"),
        incoming = { showsText(UPDATE_TITLE) },
    )

    @Test
    fun homeStaysUntilTheSignedOutScreenHasDrawn() = forcedStage(
        SessionState.Gone(GoneReason.AccountClosed),
        incoming = { showsText(SIGNED_OUT_START_OVER) },
    )

    @Test
    fun theDeviceThatDeletedTheAccountSaysAccountDeletedNotSignedOut() = runEagerOnMainClock {
        val agent = SampleAgent(DemoClock())
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false)
        }
        mainClock.advanceTimeUntil(UI_WAIT_MS) { showsDescription("Settings") }
        runBlocking { agent.deleteAccount() }
        mainClock.advanceTimeUntil(UI_WAIT_MS) { showsText(SIGNED_OUT_START_OVER) }
        assertTrue(showsText("Account deleted"))
        assertTrue(showsText("Keys on this phone are erased"))
        assertFalse(showsText("This phone was signed out"))
    }

    @Test
    fun aDeviceRemovedFromElsewhereStillSaysItWasSignedOut() = runEagerOnMainClock {
        val agent = StageSampleAgent(SampleAgent(DemoClock()))
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false)
        }
        mainClock.advanceTimeUntil(UI_WAIT_MS) { showsDescription("Settings") }
        agent.state.value = agent.state.value.copy(session = SessionState.Gone(GoneReason.DeviceRevoked))
        mainClock.advanceTimeUntil(UI_WAIT_MS) { showsText(SIGNED_OUT_START_OVER) }
        assertTrue(showsText("This phone was signed out"))
        assertTrue(showsText("Another device of your account removed it, or the account was deleted. Keys on this phone are erased"))
        assertFalse(showsText("Account deleted"))
    }

    private fun forcedStage(session: SessionState, incoming: ComposeUiTest.() -> Boolean) = runEagerOnMainClock {
        val clock = DemoClock()
        val agent = StageSampleAgent(SampleAgent(clock))
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false, clock = clock)
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsDescription("Settings") }
        mainClock.autoAdvance = false
        agent.state.value = agent.state.value.copy(session = session)
        val frames = framesUntil(outgoing = { showsDescription("Settings") }, incoming = incoming)
        assertNoEmptyFrame(frames)
    }

    private fun ComposeUiTest.framesUntil(outgoing: ComposeUiTest.() -> Boolean, incoming: ComposeUiTest.() -> Boolean): List<Frame> {
        val frames = mutableListOf<Frame>()
        repeat(600) {
            mainClock.advanceTimeByFrame()
            Thread.sleep(2)
            val frame = Frame(outgoing(), incoming())
            frames += frame
            if (frame.incoming && !frame.outgoing) return frames
        }
        return frames
    }

    private fun assertNoEmptyFrame(frames: List<Frame>) {
        assertTrue(frames.any { it.incoming }, "the incoming stage never drew: $frames")
        assertEquals(emptyList(), frames.filter { !it.outgoing && !it.incoming }, "a frame showed neither stage")
    }
}
