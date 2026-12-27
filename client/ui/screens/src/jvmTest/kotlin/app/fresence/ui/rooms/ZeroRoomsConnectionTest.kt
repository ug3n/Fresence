package app.fresence.ui.rooms

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.app.showsText
import app.fresence.ui.connection.CONNECTION_ICON_TAG
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.connection.ConnectionPanelLayer
import app.fresence.ui.connection.ConnectionState
import app.fresence.ui.onboarding.FirstAccount
import app.fresence.ui.onboarding.LinkCarry
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.FresenceTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

internal class RoomlessStage(private val clock: DemoClock) : Agent by SampleAgent(clock) {
    val state = MutableStateFlow(
        sampleModel(clock.now()).copy(rooms = emptyList(), cards = emptyMap(), people = emptyMap(), connection = Connection.NoNetwork),
    )
    val cancelled = mutableListOf<PendingWrite>()

    override val model: StateFlow<AppModel> = state

    override suspend fun cancelPending(write: PendingWrite) {
        cancelled += write
        state.update { it.copy(pending = it.pending - write) }
    }

    fun remembered(name: String): PendingWrite {
        val target = PendingTarget.Join("https://fresence.example.com/j#$name", Sample.weekend, RoomName(name), clock.now() - 5.minutes)
        val write = PendingWrite(PendingKind.Join, target, PendingState.Waiting)
        state.update { it.copy(pending = it.pending + write) }
        return write
    }
}

private class NoAccountYet(stage: Agent, private val error: ClientError) : Agent by stage {
    val answer = CompletableDeferred<Unit>()
    var creates = 0
    var refuses = true

    override suspend fun createAccount(name: String) {
        creates++
        answer.await()
        if (refuses) throw error
    }
}

private class NoRoomYet(private val stage: RoomlessStage) : Agent by stage {
    private val me = stage.state.value.me
    val retried = CompletableDeferred<Unit>()
    var creates = 0
    var rooms = 0

    override suspend fun createAccount(name: String) {
        creates++
        stage.state.update { it.copy(me = me) }
    }

    override suspend fun createRoom(name: String): RoomId {
        if (++rooms == 1) throw ClientError.Failed("internal")
        retried.await()
        stage.state.update { it.copy(rooms = sampleModel(DemoClock().now()).rooms.filter { room -> room.id == Sample.weekend }) }
        return Sample.weekend
    }
}

private val PhoneWidth = 360.dp

@OptIn(ExperimentalTestApi::class)
class ZeroRoomsConnectionTest : MainClockTest() {
    private val clock = DemoClock()
    private val stage = RoomlessStage(clock)
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val host by lazy { ConnectionPanelHost(closing(ConnectionState(stage, clock, grace = Duration.ZERO))) }
    private val state by lazy { closing(RoomsState(stage, clock, awaitedJoin = AwaitedJoin())) }

    private fun ComposeUiTest.home(agent: Agent = stage, rooms: RoomsState = state, start: HomeStart? = null, fontScale: Float = 1f) {
        setContent {
            FresenceTheme(null) {
                val actions = rememberCoroutineScope()
                val runner = rememberRunner(actions)
                val zone = LocalZone.current
                val status = remember { closing(StatusState(agent, clock, zone)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(
                    now,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(now),
                    LocalTileMotion provides false,
                    LocalSeenMedia provides MemorySeenMedia(),
                    LocalDensity provides Density(LocalDensity.current.density, fontScale),
                ) {
                    MediaScreenLayout {
                        Box(Modifier.width(PhoneWidth)) {
                            RoomsScreen(
                                rooms,
                                BarePlatform(),
                                onSettings = {},
                                onRoomPage = {},
                                status = status,
                                onEditCard = {},
                                onUpdate = {},
                                connection = host,
                                start = start,
                            )
                            ConnectionPanelLayer(host)
                        }
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.icons() = onAllNodesWithTag(CONNECTION_ICON_TAG).fetchSemanticsNodes().size

    @Test
    fun aJoinTappedOfflineWithNoRoomShowsItsRowOnTheHome() = runSkikoOnMainClock {
        assertTrue(state.ui.current == null, "the account has no room")
        stage.remembered("Lisbon trip")
        home()

        assertTrue(showsText("Joins when online"))
        assertTrue(showsText("Lisbon trip, from the invite"))
    }

    @Test
    fun cancellingTheRowOnTheHomeWithNoRoomCancelsTheJoin() = runSkikoOnMainClock {
        val write = stage.remembered("Lisbon trip")
        home()

        onNodeWithContentDescription("Cancel joining").performClick()
        waitForIdle()

        assertEquals(listOf(write), stage.cancelled)
        assertFalse(showsText("Joins when online"))
    }

    @Test
    fun theHomeWithNoRoomShowsTheConnectionIconOffline() = runSkikoOnMainClock {
        stage.remembered("Lisbon trip")
        home()

        assertEquals(1, icons())
    }

    @Test
    fun theHomeWithNoRoomShowsNoIconWhenAllIsWell() = runSkikoOnMainClock {
        stage.state.update { it.copy(connection = Connection.Connected) }
        home()

        assertEquals(0, icons())
    }

    private fun firstLaunch(agent: Agent) =
        FirstAccount(agent, set = null, generated = "Quiet Otter", roomName = "Home", online = flowOf(false), carry = LinkCarry(), logWarn = { _, _, _ -> })

    private fun ComposeUiTest.newcomer(agent: Agent, fontScale: Float = 1f) {
        stage.state.update { it.copy(me = null, connection = Connection.Connected) }
        val account = closing(firstLaunch(agent))
        home(agent, closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())), HomeStart(account, onDemo = null, onShowCode = null), fontScale)
    }

    @Test
    fun aFirstLaunchWithoutInternetSaysSoOnTheButtonAndTheCardDoesNotClaimToBeOnline() = runSkikoOnMainClock {
        val agent = NoAccountYet(stage, ClientError.Offline)
        newcomer(agent)
        val cardTop = onNodeWithText("Quiet Otter").getBoundsInRoot().top
        assertEquals(0, icons())
        assertTrue(showsText("Online"))

        agent.answer.complete(Unit)
        waitUntil { icons() == 1 }
        waitForIdle()

        onNodeWithTag(NOTICE_TAG).assertDoesNotExist()
        onNodeWithText("No internet").assertIsNotEnabled()
        assertFalse(showsText("Online"))
        assertFalse(showsText("Invite a friend"))
        assertTrue(showsText("I have an invite"))
        assertFalse(showsText("No connection"))
        assertFalse(showsText("Retry"))
        assertTrue(showsText("Fresence"))
        val moved = onNodeWithText("Quiet Otter").getBoundsInRoot().top - cardTop
        assertTrue(moved in 0.dp..8.dp, "the name only settles in the place of the status line, moved $moved")

        onNodeWithTag(CONNECTION_ICON_TAG).performClick()
        waitForIdle()

        assertTrue(showsText("No connection"))
    }

    @Test
    fun aPairedAccountWithoutACardNeverShowsTheGeneratedNameOfTheLeftOne() = runSkikoOnMainClock {
        stage.state.update { model ->
            model.copy(me = model.me?.let { it.copy(content = it.content.copy(main_card = null)) }, connection = Connection.Connected)
        }
        val account = closing(firstLaunch(stage))
        home(stage, start = HomeStart(account, onDemo = null, onShowCode = null))

        assertTrue(showsText("Fresence"))
        assertFalse(showsText("Quiet Otter"))
    }

    @Test
    fun aRateLimitedAccountIsTheHeaderIconAndAPanelRow() =
        refusedAccountIsInThePanel(ClientError.Limit("registration_rate_limited", 25.minutes), "Limit: wait 25 min")

    @Test
    fun aRateLimitedFirstLaunchSaysWhenTheAccountComesWhereTheInviteStands() = runSkikoOnMainClock {
        val agent = NoAccountYet(stage, ClientError.Limit("registration_rate_limited", 25.minutes))
        newcomer(agent)
        onNodeWithText("Creating your account").assertIsNotEnabled()
        assertTrue(showsText("I have an invite"))

        agent.answer.complete(Unit)
        waitUntil { showsText("Account ready in 25 min") }
        waitForIdle()

        onNodeWithText("Account ready in 25 min").assertIsNotEnabled()
        assertTrue(showsText("I have an invite"))
        assertFalse(showsText("Invite a friend"))

        agent.refuses = false
        onNodeWithTag(CONNECTION_ICON_TAG).performClick()
        waitForIdle()
        onNodeWithText("Retry").performClick()
        waitUntil { showsText("Invite a friend") }
        waitForIdle()
        assertFalse(showsText("Account ready in 25 min"))
    }

    @Test
    fun aFailedAccountIsTheHeaderIconAndAPanelRow() = refusedAccountIsInThePanel(ClientError.Failed("internal"), "No account yet")

    @Test
    fun anAccountWhoseFirstRoomIsRefusedSaysSoInThePanelAndRetriesIt() = runSkikoOnMainClock {
        val agent = NoRoomYet(stage)
        newcomer(agent)
        waitUntil { icons() == 1 }

        onNodeWithTag(CONNECTION_ICON_TAG).performClick()
        waitForIdle()
        assertTrue(showsText("No room yet"))

        onNodeWithText("Retry").performClick()
        waitUntil { agent.rooms == 2 }
        waitForIdle()
        onNodeWithText("Retry").assertIsNotEnabled()

        agent.retried.complete(Unit)
        waitUntil { icons() == 0 }
        assertEquals(1, agent.creates)
    }

    private fun refusedAccountIsInThePanel(error: ClientError, message: String) = runSkikoOnMainClock {
        val agent = NoAccountYet(stage, error)
        newcomer(agent)
        val cardTop = onNodeWithText("Quiet Otter").getBoundsInRoot().top

        agent.answer.complete(Unit)
        waitUntil { icons() == 1 }
        waitForIdle()

        onNodeWithTag(NOTICE_TAG).assertDoesNotExist()
        assertFalse(showsText(message), "the panel does not open by itself")
        assertTrue(showsText("Fresence"))
        assertEquals(cardTop, onNodeWithText("Quiet Otter").getBoundsInRoot().top, "nothing below the bar moves")

        onNodeWithTag(CONNECTION_ICON_TAG).performClick()
        waitForIdle()
        assertTrue(showsText(message))

        agent.refuses = false
        onNodeWithText("Retry").performClick()
        waitUntil { icons() == 0 }
        waitForIdle()

        assertEquals(2, agent.creates)
        assertFalse(showsText(message))
    }
}
