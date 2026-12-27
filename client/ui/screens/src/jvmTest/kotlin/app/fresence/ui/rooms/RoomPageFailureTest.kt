package app.fresence.ui.rooms

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountContent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.app.showsText
import app.fresence.ui.connection.ConnectionState
import app.fresence.ui.model.IncognitoChoice
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import fresence.local.v1.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RoomPageFailureTest : MainClockTest() {
    private val clock = DemoClock()
    private val sample = SampleAgent(clock, sampleModel(clock.now()))

    private class Flaky(private val on: Agent, var failures: Int) : Agent by on {
        private fun gate() {
            if (failures > 0) {
                failures--
                throw ClientError.Offline
            }
        }

        override suspend fun editConfig(edit: (Config) -> Config) = gate().also { on.editConfig(edit) }
        override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) = gate().also { on.editAccount(basedOn, edit) }
        override suspend fun kick(room: RoomId, account: app.fresence.model.AccountId) = gate().also { on.kick(room, account) }
        override suspend fun leave(room: RoomId) = gate().also { on.leave(room) }
        override suspend fun setAdmin(room: RoomId, account: app.fresence.model.AccountId, admin: Boolean) = gate().also { on.setAdmin(room, account, admin) }
    }

    private fun state(agent: Agent) = closing(RoomPageState(agent, Sample.friends, clock))

    @Test
    fun aLeaveThatFailsOfflineSaysSoOnTheOwnRowAndCanBePressedAgain() = runSkikoOnMainClock {
        val agent = Flaky(sample, failures = 1)
        val state = state(agent)
        val connection = closing(ConnectionState(sample, clock))
        setContent { WithRunner { TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}, connection = connection) } } }

        onNodeWithText("You, admin").performClick()
        onNodeWithText("You can come back with a new invite").performClick()
        onNodeWithText("Leave").performClick()
        waitForIdle()
        assertEquals(0, agent.failures)
        assertTrue(showsText("You did not leave: no connection"))
        assertFalse(state.ui.closed)

        onAllNodesWithText("You did not leave: no connection").onFirst().performClick()
        onNodeWithText("You can come back with a new invite").performClick()
        onNodeWithText("Leave").performClick()
        waitForIdle()
        assertTrue(state.ui.closed)
    }

    @Test
    fun aRefusedRoleChangeIsSaidOnTheMembersRow() = runSkikoOnMainClock(size = Size(390f, 1400f)) {
        val state = state(Flaky(sample, failures = 1))
        setContent { WithRunner { TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) } } }

        onNodeWithText("Theo").performClick()
        onNodeWithText("Make admin").performClick()
        onAllNodesWithText("Make admin").onLast().performClick()
        waitForIdle()
        onNode(hasText("Theo") and hasText("Not changed: no connection")).assertExists()
    }

    @Test
    fun aLeaveRefusedAfterThePressOnTheLeaveRoomRowIsSaidOnThatRow() = runSkikoOnMainClock(size = Size(390f, 1400f)) {
        val agent = Flaky(sample, failures = 1)
        val state = state(agent)
        setContent { WithRunner { TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) } } }

        onNodeWithText("Leave room").performClick()
        onNodeWithText("Leave").performClick()
        waitForIdle()
        assertEquals(0, agent.failures)
        onNode(hasText("Leave room") and hasText("You did not leave: no connection")).assertIsEnabled()
        assertFalse(state.ui.closed)

        onNodeWithText("Leave room").performClick()
        onNodeWithText("Leave").performClick()
        waitForIdle()
        assertTrue(state.ui.closed)
    }

    @Test
    fun aMuteThatFailsOfflineKeepsItsLabelAndIconShowsTheReasonAndRetryPutsItBack() = runSkikoOnMainClock {
        val agent = Flaky(sample, failures = 1)
        val state = state(agent)
        setContent { WithRunner { TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) } } }

        onNodeWithText("Mute").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Not changed: no connection") }
        assertTrue(showsText("Mute"))
        assertFalse(showsText("refresh"))
        assertFalse(showsText("No connection to the server"))
        assertFalse(state.ui.page!!.muted)

        onNodeWithText("Retry").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { state.ui.page!!.muted }
        waitForIdle()
        assertFalse(showsText("Not changed: no connection"))
        assertFalse(showsText("Retry"))
        assertEquals(emptyList(), state.ui.events)
    }

    @Test
    fun anIncognitoThatFailsOfflineKeepsItsLabelAndIconShowsTheReasonAndRetryResendsIt() = runSkikoOnMainClock {
        val agent = Flaky(sample, failures = 1)
        val state = state(agent)
        setContent { WithRunner { TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) } } }

        state.hide(IncognitoChoice.UNTIL_TURNED_OFF)
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Not changed: no connection") }
        assertTrue(showsText("Incognito"))
        assertFalse(showsText("refresh"))
        assertFalse(showsText("No connection to the server"))
        assertEquals(null, state.ui.page!!.hidden)

        onNodeWithText("Retry").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { state.ui.page!!.hidden != null }
        waitForIdle()
        assertFalse(showsText("Not changed: no connection"))
        assertFalse(showsText("Retry"))
    }

    @Test
    fun aMuteThatFailsForAnotherReasonTintsTheTileWithItsReasonAndOffersNoRetry() = runSkikoOnMainClock {
        val broken = object : Agent by sample {
            override suspend fun editConfig(edit: (Config) -> Config) = throw ClientError.Failed("broken")
        }
        val state = state(broken)
        setContent { WithRunner { TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) } } }

        state.setMuted(true)
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Not changed: something went wrong") }
        assertTrue(showsText("Mute"))
        assertFalse(showsText("Retry"))
        assertFalse(showsText("Something went wrong"))
    }

    @Test
    fun aRemoveThatFailsOfflineShowsItsReasonAndNoRetryOnTheMemberRow() = runSkikoOnMainClock {
        val agent = Flaky(sample, failures = 1)
        val state = state(agent)
        setContent { WithRunner { TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) } } }

        state.askRemove(Sample.theo)
        state.confirmRemove()
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Not removed: no connection") }
        assertFalse(showsText("No connection to the server"))
        assertFalse(showsText("Retry"))

        state.askRemove(Sample.theo)
        state.confirmRemove()
        waitUntil(timeoutMillis = UI_WAIT_MS) { state.ui.page!!.members.none { it.account == Sample.theo } }
        waitForIdle()
        assertFalse(showsText("Not removed: no connection"))
    }

    @Test
    fun aFailureOfTheSameControlReplacesTheEarlierOne() = runSkikoOnMainClock {
        val agent = Flaky(sample, failures = 2)
        val state = state(agent)
        setContent { WithRunner { TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) } } }

        state.setMuted(true)
        waitUntil(timeoutMillis = UI_WAIT_MS) { state.ui.failure(RoomPageSource.Mute) != null }
        state.ui.failure(RoomPageSource.Mute)!!.retry!!()
        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.failures == 0 && !state.ui.working }

        assertIs<RoomPageEvent.Failed>(state.ui.events.single())
        assertEquals(RoomPageSource.Mute, state.ui.events.single().source)
    }
}
