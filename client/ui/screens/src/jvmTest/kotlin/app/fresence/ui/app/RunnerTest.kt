package app.fresence.ui.app

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.LocalRetainedValuesStoreProvider
import androidx.compose.runtime.retain.ManagedRetainedValuesStore
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountId
import app.fresence.model.AccountLeaving
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.GoneReason
import app.fresence.model.InviteSeq
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.model.SyncBroken
import app.fresence.ui.LeavingAgent
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.InviteShelf
import app.fresence.ui.rooms.RoomPageState
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.settings.DevicesState
import app.fresence.ui.settings.IntegrationKeysState
import app.fresence.ui.settings.SettingsState
import app.fresence.ui.viewmodel.GraphFactory
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.runQuietly
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.NoticeResult
import app.fresence.uikit.Runner
import app.fresence.uikit.confirm.confirmed
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.confirmed_delete_account_failed
import app.fresence.uikit.resources.confirmed_leave_room_failed
import app.fresence.uikit.resources.confirmed_pair_new_account_failed
import app.fresence.uikit.resources.confirmed_remove_key_failed
import app.fresence.uikit.resources.confirmed_remove_member_failed
import app.fresence.uikit.resources.confirmed_revoke_invite_failed
import app.fresence.uikit.resources.confirmed_unlink_device_failed
import app.fresence.uikit.resources.error_unreachable
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.runComposeUiTest
import fresence.local.v1.Config
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.TimeZone
import kotlin.reflect.KClass
import kotlin.reflect.cast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
private class RecreatedScreen(test: ComposeUiTest) : ComposeUiTest by test {
    private val store = ManagedRetainedValuesStore()
    private var shown by mutableStateOf(true)
    private var created = 0
    lateinit var runner: Runner
    val received = mutableListOf<String>()

    init {
        setContent {
            val actions = rememberCoroutineScope()
            if (shown) {
                LocalRetainedValuesStoreProvider(store) {
                    val screen = remember { ++created }
                    runner = rememberRunner(actions)
                    runner.Receiver<String>(LANDING) { received += "screen $screen: $it" }
                    NoticeHost(runner.notices)
                }
            }
        }
    }

    fun recreate() {
        store.enableRetainingExitedValues()
        shown = false
        waitForIdle()
        shown = true
        waitForIdle()
        store.disableRetainingExitedValues()
    }

    companion object {
        const val LANDING = "landing"
    }
}

private const val LEAVE_UNFINISHED = "Leaving is not finished yet. If the room is still there once connected, leave again"
private const val REMOVAL_UNFINISHED = "Removal is not finished yet. If the member is still there once connected, remove them again"

private class Unreachable(private val sample: SampleAgent) : Agent by sample {
    val gate = CompletableDeferred<Unit>()

    private suspend fun fail(): Nothing {
        gate.await()
        throw ClientError.Offline
    }

    override suspend fun deleteAccount() = fail()
    override suspend fun deleteAccountOnceOnline(code: String?) = fail()
    override suspend fun revokeDevice(device: DeviceId) = fail()
    override suspend fun kick(room: RoomId, account: AccountId) = fail()
    override suspend fun leave(room: RoomId) = fail()
    override suspend fun revokeInvite(room: RoomId, invite: InviteSeq) = fail()
    override suspend fun removeIntegrationKey(provider: String) = fail()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.frames() = repeat(3) { mainClock.advanceTimeByFrame() }

@OptIn(ExperimentalTestApi::class)
private fun <T : UiViewModel> ComposeUiTest.page(factory: GraphFactory, type: KClass<T>): T = closing(type.cast(factory.create())).also { frames() }

@OptIn(ExperimentalTestApi::class)
private suspend fun ComposeUiTest.assertNamedFailureWithoutRetryAfterBack(agent: Unreachable, runner: Runner, page: UiViewModel, what: String) {
    // Stepping frames does not wait for the first read of a resource.
    loadString(Res.string.error_unreachable)
    listOf(
        Res.string.confirmed_delete_account_failed,
        Res.string.confirmed_pair_new_account_failed,
        Res.string.confirmed_unlink_device_failed,
        Res.string.confirmed_remove_member_failed,
        Res.string.confirmed_revoke_invite_failed,
        Res.string.confirmed_leave_room_failed,
        Res.string.confirmed_remove_key_failed,
    ).forEach { loadString(it) }
    frames()
    page.close()
    frames()
    agent.gate.complete(Unit)
    frames()
    val shown = assertNotNull(runner.notices.shown)
    assertEquals("$what. No connection to the server", shown.notice.message)
    assertNull(shown.notice.actionLabel)
    runner.notices.close(shown, NoticeResult.DISMISSED)
    frames()
}

private fun brokenSync(clock: DemoClock): SampleAgent {
    val model = sampleModel(clock.now())
    val me = assertNotNull(model.me)
    val only = me.devices.filter { it.id == me.device }
    return SampleAgent(clock, model.copy(me = me.copy(devices = only, syncBroken = SyncBroken("refused", pairNewAccount = true))))
}

@OptIn(ExperimentalTestApi::class)
class RunnerTest : MainClockTest() {
    private val clock = DemoClock()

    private fun graph(agent: Agent, runner: Runner) = AppGraph(agent, clock, TimeZone.UTC, "test", runner.confirmed, AwaitedJoin())

    @Test
    fun deleteAccountFailingAfterBackNamesItAndOffersNoRetry() = runOnMainClock {
        val runner = RecreatedScreen(this).runner
        mainClock.autoAdvance = false
        val agent = Unreachable(SampleAgent(clock))
        val state = page(graph(agent, runner).settings, SettingsState::class)

        state.askDelete()
        state.confirmDelete()

        assertNamedFailureWithoutRetryAfterBack(agent, runner, state, "Account not deleted")
    }

    @Test
    fun aDeletionThatFailsAfterBackFromSettingsIsToldOnTheHomeScreen() = runSkikoOnMainClock(size = Size(1100f, 800f)) {
        val agent = Unreachable(SampleAgent(clock))
        val back = TestBack()
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(back)
                onDispose { dispatcher?.removeInput(back) }
            }
            val actions = rememberCoroutineScope()
            TestShell(remember { AppState(agent, "test", actions) {} }, object : BarePlatform() {}, actions, computer = true)
        }
        onNodeWithContentDescription("Settings").performClick()
        onNode(hasText("Delete account") and hasClickAction()).performClick()
        onNode(hasText("Delete") and hasClickAction()).performClick()
        runOnIdle { back.back() }
        waitUntil { !showsText("Delete account") }

        listOf(Res.string.error_unreachable, Res.string.confirmed_delete_account_failed).forEach { loadString(it) }
        // With auto-advance a query runs the clock until idle, past the end of the notice.
        mainClock.autoAdvance = false
        agent.gate.complete(Unit)
        repeat(10) { mainClock.advanceTimeByFrame() }

        assertTrue(showsText("Account not deleted. No connection to the server"))
    }

    @Test
    fun aWaitingDeletionOutlivesItsPageAndACancelAfterBackLeavesNoNotice() = runOnMainClock {
        val runner = RecreatedScreen(this).runner
        mainClock.autoAdvance = false
        val agent = LeavingAgent(SampleAgent(clock))
        val state = page(graph(agent, runner).settings, SettingsState::class)

        state.askDelete()
        state.confirmDelete()
        frames()
        agent.moves(AccountLeaving.WAITING)
        state.close()
        frames()
        assertEquals(AccountLeaving.WAITING, agent.model.value.accountLeaving)

        agent.cancelAccountDeletion()
        frames()
        assertNull(agent.model.value.accountLeaving)
        assertNull(runner.notices.shown)
    }

    @Test
    fun aDeletionConfirmedRightAfterACancelStartsAgain() = runOnMainClock {
        val runner = RecreatedScreen(this).runner
        mainClock.autoAdvance = false
        val agent = LeavingAgent(SampleAgent(clock))
        val state = page(graph(agent, runner).settings, SettingsState::class)
        state.askDelete()
        state.confirmDelete()
        frames()
        agent.moves(AccountLeaving.WAITING)
        frames()

        state.cancelDeletion()
        waitUntil { state.uiState.value.view?.leaving == null }
        state.askDelete()
        state.confirmDelete()
        frames()

        assertEquals(2, agent.asked.size, "the second deletion was dropped")
        assertEquals(AccountLeaving.CHECKING, agent.model.value.accountLeaving)
    }

    @Test
    fun backRightAfterRemovingADeviceDoesNotDropIt() = runOnMainClock {
        val runner = RecreatedScreen(this).runner
        mainClock.autoAdvance = false
        val agent = Unreachable(SampleAgent(clock))
        val state = page(graph(agent, runner).devices, DevicesState::class)
        val me = assertNotNull(agent.model.value.me)

        state.open(me.devices.first { it.id != me.device }.id)
        state.askRemove()
        state.remove()

        assertNamedFailureWithoutRetryAfterBack(agent, runner, state, "Device not unlinked")
    }

    @Test
    fun backRightAfterRemovingAMemberDoesNotDropIt() = runOnMainClock {
        val runner = RecreatedScreen(this).runner
        mainClock.autoAdvance = false
        val agent = Unreachable(SampleAgent(clock))
        val room = agent.model.value.rooms.first { it.members.size > 1 }
        val state = page(graph(agent, runner).roomPage(room.id, InviteShelf(clock)), RoomPageState::class)
        val me = assertNotNull(agent.model.value.me)

        state.askRemove(room.members.first { it.account != me.account }.account)
        state.confirmRemove()

        assertNamedFailureWithoutRetryAfterBack(agent, runner, state, REMOVAL_UNFINISHED)
    }

    @Test
    fun leavingARoomFailingAfterBackFromItsPageNamesItAndOffersNoRetry() = runOnMainClock {
        val runner = RecreatedScreen(this).runner
        mainClock.autoAdvance = false
        val agent = Unreachable(SampleAgent(clock))
        val room = agent.model.value.rooms.first().id
        val state = page(graph(agent, runner).roomPage(room, InviteShelf(clock)), RoomPageState::class)

        state.askLeave()
        state.leave()

        assertNamedFailureWithoutRetryAfterBack(agent, runner, state, LEAVE_UNFINISHED)
    }

    @Test
    fun leavingARoomFailingAfterTheRoomListClosedNamesItAndOffersNoRetry() = runOnMainClock {
        val runner = RecreatedScreen(this).runner
        mainClock.autoAdvance = false
        val agent = Unreachable(SampleAgent(clock))
        val state = page(graph(agent, runner).rooms { _, _, _ -> }, RoomsState::class)

        state.leave(agent.model.value.rooms.first().id)

        assertNamedFailureWithoutRetryAfterBack(agent, runner, state, LEAVE_UNFINISHED)
    }

    @Test
    fun backRightAfterRevokingAnInviteDoesNotDropIt() = runOnMainClock {
        val runner = RecreatedScreen(this).runner
        mainClock.autoAdvance = false
        val agent = Unreachable(SampleAgent(clock))
        val room = agent.model.value.rooms.first { it.invites.isNotEmpty() }
        val state = page(graph(agent, runner).roomPage(room.id, InviteShelf(clock)), RoomPageState::class)

        state.askRevoke(room.invites.first().seq)
        state.confirmRevoke()

        assertNamedFailureWithoutRetryAfterBack(agent, runner, state, "Link not revoked")
    }

    @Test
    fun backRightAfterRemovingAnIntegrationKeyDoesNotDropIt() = runOnMainClock {
        val runner = RecreatedScreen(this).runner
        mainClock.autoAdvance = false
        val agent = Unreachable(SampleAgent(clock))
        val state = page(graph(agent, runner).integrationKeys, IntegrationKeysState::class)

        state.askRemove(agent.integrations.value.own.first().provider)
        state.confirmRemove()

        assertNamedFailureWithoutRetryAfterBack(agent, runner, state, "Key not removed")
    }

    @Test
    fun backWhileANewAccountIsStartingStillLeavesTheBrokenOne() = runOnMainClock {
        val runner = RecreatedScreen(this).runner
        mainClock.autoAdvance = false
        val sample = brokenSync(clock)
        val gate = CompletableDeferred<Unit>()
        val agent = object : Agent by sample {
            override suspend fun editConfig(edit: (Config) -> Config) {
                gate.await()
                sample.editConfig(edit)
            }
        }
        val state = page(graph(agent, runner).settings, SettingsState::class)

        state.askPairNewAccount()
        state.pairNewAccount()
        frames()
        state.close()
        gate.complete(Unit)
        frames()

        assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), sample.model.value.session)
    }

    @Test
    fun aNewAccountThatFailsAfterBackDoesNotStayLinking() = runOnMainClock {
        val runner = RecreatedScreen(this).runner
        mainClock.autoAdvance = false
        val agent = Unreachable(brokenSync(clock))
        val state = page(graph(agent, runner).settings, SettingsState::class)

        state.askPairNewAccount()
        state.pairNewAccount()
        frames()
        state.close()
        frames()
        assertTrue(agent.model.value.config.linking, "Back stopped the leave that was still running")

        assertNamedFailureWithoutRetryAfterBack(agent, runner, state, "New account not set up")
        assertFalse(agent.model.value.config.linking)
    }

    @Test
    fun aJoinStillRunsAndFailsVisiblyAfterTheScreenIsRecreated() = runComposeUiTest {
        val screen = RecreatedScreen(this)
        val gate = CompletableDeferred<Unit>()
        runOnIdle {
            screen.runner.run("join", {
                gate.await()
                throw ClientError.Failed("invite_expired")
            })
        }
        screen.recreate()
        assertTrue(screen.runner.busy("join"))
        mainClock.autoAdvance = false
        gate.complete(Unit)
        waitUntil(timeoutMillis = UI_WAIT_MS) {
            mainClock.advanceTimeByFrame()
            showsText("The invite is used or expired, ask for a new one")
        }
    }

    @Test
    fun anOfflineActionOffersARetryThatRunsItAgain() = runComposeUiTest {
        val screen = RecreatedScreen(this)
        mainClock.autoAdvance = false
        var attempts = 0
        runOnIdle {
            screen.runner.run("join", { if (++attempts == 1) throw ClientError.Offline })
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) {
            mainClock.advanceTimeByFrame()
            showsText("Retry")
        }
        onNodeWithText("Retry").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) {
            mainClock.advanceTimeByFrame()
            attempts == 2 && !screen.runner.busy("join")
        }
    }

    @Test
    fun aResultGoesToTheRecreatedScreen() = runComposeUiTest {
        val screen = RecreatedScreen(this)
        val gate = CompletableDeferred<Unit>()
        runOnIdle {
            screen.runner.runToReceiver(RecreatedScreen.LANDING) {
                gate.await()
                "landed"
            }
        }
        screen.recreate()
        gate.complete(Unit)
        waitUntil(timeoutMillis = UI_WAIT_MS) { screen.received.isNotEmpty() }
        assertEquals(listOf("screen 2: landed"), screen.received)
    }

    @Test
    fun actionsStartedWhileAnotherRunsAllComplete() = runComposeUiTest {
        lateinit var runner: Runner
        setContent { runner = rememberRunner(rememberCoroutineScope()) }
        val gate = CompletableDeferred<Unit>()
        val done = mutableListOf<String>()
        runOnIdle {
            runner.run("save", { gate.await() }) { done += "save" }
            runner.run("save", { gate.await() }) { done += "save again" }
            runner.run("rename", {}) { done += "rename" }
        }
        waitForIdle()
        assertEquals(listOf("rename"), done)
        assertTrue(runner.busy("save"))
        assertFalse(runner.busy("rename"))
        gate.complete(Unit)
        waitUntil(timeoutMillis = UI_WAIT_MS) { !runner.busy("save") }
        assertEquals(listOf("rename", "save", "save again"), done)
    }

    @Test
    fun runOnceIgnoresACallWhileTheSameKeyRuns() = runComposeUiTest {
        lateinit var runner: Runner
        setContent { runner = rememberRunner(rememberCoroutineScope()) }
        val gate = CompletableDeferred<Unit>()
        var started = 0
        runOnIdle {
            repeat(3) {
                runner.runOnce("create", {
                    started++
                    gate.await()
                })
            }
        }
        waitForIdle()
        assertEquals(1, started)
        gate.complete(Unit)
        waitUntil(timeoutMillis = UI_WAIT_MS) { !runner.busy("create") }
        runOnIdle { runner.runOnce("create", { started++ }) }
        waitUntil(timeoutMillis = UI_WAIT_MS) { started == 2 && !runner.busy("create") }
    }

    @Test
    fun aBackgroundActionThatFailsIsLoggedAndShowsNoPill() = runComposeUiTest {
        lateinit var runner: Runner
        setContent { runner = rememberRunner(rememberCoroutineScope()) }
        val logged = mutableListOf<String>()
        val broken = IllegalStateException("broken")
        runOnIdle {
            runner.runQuietly("seen", "media_seen_mark_failed", { event, _, cause -> logged += "$event:$cause" }) { throw broken }
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { !runner.busy("seen") && logged.isNotEmpty() }
        waitForIdle()
        assertEquals(listOf("media_seen_mark_failed:$broken"), logged)
        assertEquals(null, runner.notices.shown)
    }

    @Test
    fun anOfflineBackgroundActionLogsNothingAndShowsNoPill() = runComposeUiTest {
        lateinit var runner: Runner
        setContent { runner = rememberRunner(rememberCoroutineScope()) }
        val logged = mutableListOf<String>()
        runOnIdle {
            runner.runQuietly("seen", "media_seen_mark_failed", { event, _, _ -> logged += event }) { throw ClientError.Offline }
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { !runner.busy("seen") }
        waitForIdle()
        assertEquals(emptyList<String>(), logged)
        assertEquals(null, runner.notices.shown)
    }

    @Test
    fun tappingInviteFriendSeveralTimesCreatesOneRoom() = runTestOnMain {
        val clock = DemoClock()
        val sample = SampleAgent(clock, sampleModel(clock.now()).copy(rooms = emptyList()))
        val gate = CompletableDeferred<Unit>()
        var requests = 0
        val agent = object : Agent by sample {
            override suspend fun createRoom(name: String): RoomId {
                requests++
                gate.await()
                return sample.createRoom(name)
            }
        }
        val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin()))
        repeat(3) { state.inviteFriend("Friends") }
        runCurrent()
        assertEquals(1, requests)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("Friends"), state.ui.rooms.map { it.name })
        assertEquals(state.ui.current, state.invite?.room)
    }
}
