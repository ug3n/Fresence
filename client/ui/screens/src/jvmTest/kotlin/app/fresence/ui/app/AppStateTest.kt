package app.fresence.ui.app

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.media.LogError
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.AccountLeaving
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DeviceView
import app.fresence.model.GoneReason
import app.fresence.model.Me
import app.fresence.model.MediaId
import app.fresence.model.REASON_ACCOUNT_SHARED
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.model.SyncBroken
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import app.fresence.ui.LeavingAgent
import app.fresence.ui.LinkedCardCeiling
import app.fresence.ui.avatar.initial
import app.fresence.ui.connection.TroubleGrace
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.onboarding.LinkCarry
import fresence.content.v1.Card
import fresence.content.v1.DeviceKind
import fresence.local.v1.Config
import fresence.local.v1.RemovalReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private fun ready(name: String) = AppModel.initial(Config()).copy(
    session = SessionState.Online,
    me = Me(AccountId("account".encodeUtf8()), DeviceId("device".encodeUtf8()), emptyList(), AccountContent(main_card = Card(name = name)), 1, null),
)

private fun device(name: String) = DeviceView(DeviceId(name.encodeUtf8()), DeviceName(name), DeviceKind.DEVICE_KIND_DESKTOP)

private class FakeUpdater : Updater {
    override val download = MutableStateFlow<UpdateDownload?>(null)
    var result = CompletableDeferred<String>()
    var calls = 0

    override suspend fun update(): String {
        calls++
        return result.await()
    }
}

private class StageAgent(start: AppModel, override val updater: Updater? = null) : Agent by unused() {
    override val model = MutableStateFlow(start)

    override suspend fun editConfig(edit: (Config) -> Config) {
        model.update { it.copy(config = edit(it.config)) }
    }
}

private class LinkingAgent(
    start: AppModel,
    private val offline: Boolean = false,
    private val server: CompletableDeferred<Unit>? = null,
    private val savedAfterGone: CompletableDeferred<Unit>? = null,
) : Agent by unused() {
    override val model = MutableStateFlow(start)
    override val updater: Updater? = null
    var deletes = 0

    override suspend fun editConfig(edit: (Config) -> Config) {
        model.value = model.value.copy(config = edit(model.value.config))
    }

    override suspend fun deleteAccountOnceOnline(code: String?) {
        if (offline) throw ClientError.Offline
        server?.await()
        deletes++
        model.value = AppModel.initial(model.value.config).copy(session = SessionState.Gone(GoneReason.AccountClosed))
        savedAfterGone?.await()
    }
}

private fun unused(): Agent = java.lang.reflect.Proxy.newProxyInstance(Agent::class.java.classLoader, arrayOf(Agent::class.java)) { _, method, _ ->
    error("AppState does not call Agent.${method.name}")
} as Agent

private val noLog: LogError = { _, _, _ -> }

private fun awaitingLink() = AppModel.initial(Config(linking = true))

private fun paired(card: Card?) = ready("Ann").let { m ->
    val me = checkNotNull(m.me).copy(devices = listOf(device("a"), device("b")), content = AccountContent(main_card = card))
    m.copy(me = me, config = Config(linking = true))
}

private fun TestScope.appState(agent: Agent, onStartOver: suspend () -> Unit = {}) =
    AppState(agent, "0.30.1", backgroundScope, onStartOver = onStartOver).also { runCurrent() }

private fun TestScope.appState(agent: Agent, carry: LinkCarry) =
    AppState(agent, "0.30.1", backgroundScope, linkCarry = carry, onStartOver = {}).also { runCurrent() }

private fun inTwoRooms() = ready("Quiet Otter").copy(rooms = SampleAgent(DemoClock()).model.value.rooms.take(2))

private fun inTheStarterRoom(friends: Int = 0): AppModel {
    val model = ready("Quiet Otter")
    val me = checkNotNull(model.me).account
    val sample = SampleAgent(DemoClock()).model.value.rooms.first { it.members.size > friends }
    val members = sample.members.take(1 + friends).mapIndexed { i, member -> if (i == 0) member.copy(account = me) else member }
    val room = sample.copy(members = members, invites = emptyList())
    return model.copy(rooms = listOf(room), config = model.config.copy(first_room = room.id.bytes.hex()))
}

class AppStateTest {
    @Test
    fun aClipTapWaitsForTheHomeToOpenItOnce() = runTest {
        val state = appState(StageAgent(ready("Ann")))
        val clip = MediaTarget(RoomId("room".encodeUtf8()), AccountId("bob".encodeUtf8()), MediaId("clip".encodeUtf8()))
        assertEquals(null, state.watching)

        state.watch(clip)
        assertEquals(clip, state.watching)

        state.watched()
        assertEquals(null, state.watching)
    }

    @Test
    fun aDeviceWithoutAnAccountOpensHomeAndMakesTheAccount() = runTest {
        val agent = StageAgent(AppModel.initial(Config()))
        val state = appState(agent)
        assertEquals(AppStage.Home(""), state.ui)

        agent.model.value = ready("Ann")
        runCurrent()
        assertEquals(AppStage.Home("Ann"), state.ui)
    }

    @Test
    fun showingACodeClosesTheFreshAccountAndStartsOverWithoutSigningOut() = runTest {
        val agent = LinkingAgent(ready("Quiet Otter"))
        var startedOver = 0
        val state = appState(agent) { startedOver++ }

        state.startLinking(scans = false, noLog)
        runCurrent()
        assertEquals(1, agent.deletes)
        assertEquals(AppStage.Linking, state.ui)
        assertEquals(1, startedOver)
    }

    @Test
    fun aStartOverThatCutsTheEndOfTheLeaveKeepsTheDeviceLinkingInsteadOfMakingANewAccount() = runTest {
        val saved = CompletableDeferred<Unit>()
        val agent = LinkingAgent(ready("Quiet Otter"), savedAfterGone = saved)
        val state = appState(agent) { saved.cancel() }

        val click = launch { state.startLinking(scans = false, noLog) }
        runCurrent()

        assertTrue(click.isCancelled, "the closed engine did not cut the leave")
        assertTrue(agent.model.value.config.linking, "the next agent would make an account of its own")
    }

    @Test
    fun linkToPhoneNeverRedrawsHomeWhileTheAccountIsTornDown() = runTest {
        val server = CompletableDeferred<Unit>()
        val agent = LinkingAgent(ready("Quiet Otter"), server = server)
        val state = appState(agent)

        val click = launch { state.startLinking(scans = false, noLog) }
        runCurrent()
        assertTrue(state.linkShown, "home stayed on screen while the server deletes the account")

        server.complete(Unit)
        runCurrent()
        click.join()
        assertTrue(state.linkShown, "home redrew without an account")
    }

    @Test
    fun backFromAWaitingLeaveKeepsItGoingAndTheLinkShowsItAgain() = runTest {
        val agent = LeavingAgent(StageAgent(ready("Quiet Otter")))
        val state = appState(agent)
        val click = launch { state.startLinking(scans = false, noLog) }
        runCurrent()
        agent.moves(AccountLeaving.WAITING)
        runCurrent()

        state.stopLinking()
        runCurrent()
        assertEquals(false, state.linkShown, "Back did not work while nothing was sent")
        assertEquals(AppStage.Home("Quiet Otter"), state.ui)
        assertEquals(AccountLeaving.WAITING, agent.model.value.accountLeaving, "Back cancelled the leave")

        state.startLinking(scans = false, noLog)
        assertTrue(state.linkShown)
        assertEquals(AccountLeaving.WAITING, state.leaveStep)
        assertEquals(1, agent.asked.size)

        state.stopLinking()
        agent.deletes()
        runCurrent()
        click.join()
        assertEquals(AppStage.Linking, state.ui, "the link did not go on by itself")
        assertTrue(state.linkCarry.open)
    }

    @Test
    fun backIsBlockedOnlyOnceTheRequestIsSent() = runTest {
        val agent = LeavingAgent(StageAgent(ready("Quiet Otter")))
        val state = appState(agent)
        val click = launch { state.startLinking(scans = false, noLog) }
        AccountLeaving.entries.forEach { step ->
            runCurrent()
            agent.moves(step)
            runCurrent()
            assertEquals(step == AccountLeaving.SENT, state.leavingAccount)
        }

        state.cancelLeaving()
        state.stopLinking()
        assertTrue(state.linkShown)
        agent.deletes()
        click.join()
    }

    @Test
    fun aCancelledLeaveKeepsTheAccountOnHomeAndSaysNothing() = runTest {
        val agent = LeavingAgent(StageAgent(ready("Quiet Otter")))
        val state = appState(agent)
        val click = launch { state.startLinking(scans = false, noLog) }
        runCurrent()
        agent.moves(AccountLeaving.WAITING)

        state.cancelLeaving()
        assertEquals(false, state.linkShown)
        runCurrent()
        click.join()

        assertEquals(false, click.isCancelled)
        assertEquals(AppStage.Home("Quiet Otter"), state.ui)
        assertEquals(false, agent.model.value.config.linking)
        assertEquals(null, state.leaveStep)
    }

    @Test
    fun aCancelThatCameAfterTheRequestLeftKeepsTheLeaveOnTheScreen() = runTest {
        val agent = LeavingAgent(StageAgent(ready("Quiet Otter")))
        val state = appState(agent)
        val click = launch { state.startLinking(scans = false, noLog) }
        runCurrent()
        agent.moves(AccountLeaving.WAITING)
        agent.sendsBeforeTheModelSaysSo()

        state.cancelLeaving()
        assertTrue(state.linkShown, "the surface closed as if the account stays")

        agent.moves(AccountLeaving.SENT)
        runCurrent()
        assertEquals(AccountLeaving.SENT, state.leaveStep)
        agent.deletes()
        click.join()
    }

    @Test
    fun theAskedRoomsStayOnHomeThroughTheWaitAndAClosedSheetComesBack() = runTest {
        val agent = LeavingAgent(StageAgent(inTwoRooms()))
        val state = appState(agent)
        state.startLinking(scans = false, noLog)
        val click = launch { state.leaveAndLink(noLog) }
        runCurrent()
        agent.moves(AccountLeaving.WAITING)
        runCurrent()
        assertEquals(2, state.leaveAsked.size)
        assertEquals(false, state.linkShown)

        state.keepRooms()
        state.startLinking(scans = false, noLog)
        assertEquals(2, state.leaveAsked.size)
        assertEquals(AccountLeaving.WAITING, state.leaveStep)
        assertEquals(1, agent.asked.size)

        agent.deletes()
        runCurrent()
        click.join()
        assertEquals(emptyList(), state.leaveAsked)
        assertTrue(state.linkShown)
    }

    @Test
    fun aBrokenAccountOnItsWayOutShowsTheLinkFromTheFirstMoment() = runTest {
        val broken = ready("Quiet Otter").let { m -> m.copy(me = checkNotNull(m.me).copy(syncBroken = SyncBroken("test", pairNewAccount = true))) }
        val agent = StageAgent(broken)
        val state = appState(agent)

        agent.editConfig { it.copy(linking = true) }
        runCurrent()

        assertEquals(AppStage.Linking, state.ui)
        assertTrue(state.leavingAccount)
    }

    @Test
    fun backWhileTheOldAccountIsBeingDeletedDoesNotEndInASignedOutScreen() = runTest {
        val server = CompletableDeferred<Unit>()
        val agent = LinkingAgent(ready("Quiet Otter"), server = server)
        var startedOver = 0
        val state = appState(agent) { startedOver++ }

        val click = launch { state.startLinking(scans = false, noLog) }
        runCurrent()
        agent.model.value = agent.model.value.copy(accountLeaving = AccountLeaving.SENT)
        runCurrent()
        assertTrue(state.leavingAccount)
        state.stopLinking()

        server.complete(Unit)
        runCurrent()
        click.join()
        assertEquals(AppStage.Linking, state.ui)
        assertEquals(1, startedOver)

        agent.model.value = awaitingLink()
        runCurrent()
        assertEquals(false, state.leavingAccount)
        state.stopLinking()
        runCurrent()
        assertEquals(AppStage.Home(""), state.ui)
    }

    @Test
    fun theScannerStaysOpenThroughTheAccountSwap() = runTest {
        val carry = LinkCarry()
        val left = LinkingAgent(ready("Quiet Otter"))
        val state = appState(left, carry)

        state.startLinking(scans = true, noLog)
        runCurrent()
        assertTrue(state.linkShown)
        assertEquals(0, left.deletes, "the account was closed before a code was read")

        val next = LinkingAgent(awaitingLink())
        val arrived = appState(next, carry)
        assertTrue(arrived.linkShown, "the first home shows between the agents")

        next.model.value = paired(Card(name = "Ann")).copy(session = SessionState.Online)
        runCurrent()
        assertEquals(AppStage.Home("Ann"), arrived.ui)
        assertTrue(arrived.linkShown, "the linked screen left before it was closed")

        arrived.stopLinking()
        assertEquals(false, arrived.linkShown)
    }

    @Test
    fun aComputerWithTwoRoomsAsksBeforeItLeavesAndCancelDeletesNothing() = runTest {
        val agent = LinkingAgent(inTwoRooms())
        val state = appState(agent)

        state.startLinking(scans = false, noLog)
        runCurrent()
        assertEquals(2, state.leaveAsked.size)
        assertEquals(false, state.linkShown)

        state.keepRooms()
        runCurrent()
        assertEquals(emptyList(), state.leaveAsked)
        assertEquals(0, agent.deletes)
        assertEquals(false, agent.model.value.config.linking)
    }

    @Test
    fun aComputerWithoutRoomsLeavesWithoutAsking() = runTest {
        val agent = LinkingAgent(ready("Quiet Otter"))
        val state = appState(agent)

        state.startLinking(scans = false, noLog)
        runCurrent()
        assertEquals(emptyList(), state.leaveAsked)
        assertEquals(1, agent.deletes)
        assertTrue(state.linkShown)
    }

    @Test
    fun aFreshInstallIsNotAskedAboutTheRoomItMadeItself() = runTest {
        val fresh = LinkingAgent(inTheStarterRoom())
        val alone = appState(fresh)
        alone.startLinking(scans = false, noLog)
        runCurrent()
        assertEquals(emptyList(), alone.leaveAsked)
        assertEquals(1, fresh.deletes)

        val shared = LinkingAgent(inTheStarterRoom(friends = 1))
        val withAFriend = appState(shared)
        withAFriend.startLinking(scans = false, noLog)
        runCurrent()
        assertEquals(1, withAFriend.leaveAsked.size)
        assertEquals(0, shared.deletes)
    }

    @Test
    fun aLinkStartedBeforeTheRoomsAreReadWaitsForThemAndAsks() = runTest {
        val read = inTwoRooms()
        val agent = LinkingAgent(read.copy(rooms = emptyList(), roomsLoaded = false))
        val state = appState(agent)

        val click = launch { state.startLinking(scans = false, noLog) }
        runCurrent()
        assertEquals(0, agent.deletes, "the account was deleted with its rooms unread")
        assertEquals(false, state.linkShown)

        agent.model.value = read
        runCurrent()
        assertEquals(2, state.leaveAsked.size)
        assertEquals(0, agent.deletes)
        click.cancel()
    }

    @Test
    fun aLinkRefusedWithoutACameraLeavesALogLineWithItsReason() = runTest {
        val shared = ready("Quiet Otter").let { m ->
            m.copy(me = checkNotNull(m.me).copy(devices = listOf(device("a"), device("b"))))
        }
        val state = appState(LinkingAgent(shared))
        val logged = mutableListOf<Pair<String, List<Pair<String, Any?>>>>()

        assertFailsWith<ClientError.NotAllowed> {
            state.startLinking(scans = false) { event, fields, _ -> logged += event to fields.toList() }
        }

        assertEquals(listOf("link_leave_refused" to listOf<Pair<String, Any?>>("reason" to REASON_ACCOUNT_SHARED)), logged)
    }

    @Test
    fun anAccountWhoseRoomsAreUnreadIsNeverLeft() = runTest {
        val agent = LinkingAgent(ready("Quiet Otter").copy(roomsLoaded = false))
        val state = appState(agent)

        assertFailsWith<ClientError.NotAllowed> { state.leaveAndLink(noLog) }
        assertEquals(0, agent.deletes)
        assertEquals(false, agent.model.value.config.linking)
    }

    @Test
    fun aComputerThatCannotLeaveStaysOnTheFirstHome() = runTest {
        val state = appState(LinkingAgent(ready("Quiet Otter"), offline = true))

        assertFailsWith<ClientError.Offline> { state.startLinking(scans = false, noLog) }
        runCurrent()
        assertEquals(false, state.linkShown)
    }

    @Test
    fun startingOverFinishesAfterTheStateItClosedIsGone() = runTest {
        val agent = LinkingAgent(ready("Quiet Otter"))
        var finished = 0
        lateinit var state: AppState
        state = appState(agent) {
            state.close()
            yield()
            finished++
        }

        state.startLinking(scans = false, noLog)
        runCurrent()
        assertEquals(1, finished, "closing the old state cancelled the start over that closed it")
    }

    @Test
    fun aFailedCloseLeavesTheAccountAndStopsLinking() = runTest {
        val agent = LinkingAgent(ready("Quiet Otter"), offline = true)
        var startedOver = 0
        val state = appState(agent) { startedOver++ }

        assertFailsWith<ClientError.Offline> { state.startLinking(scans = false, noLog) }
        runCurrent()
        assertEquals(false, agent.model.value.config.linking)
        assertEquals(AppStage.Home("Quiet Otter"), state.ui)
        assertEquals(0, startedOver)
    }

    @Test
    fun aDeviceOfASharedAccountDoesNotCloseItToShowACode() = runTest {
        val shared = ready("Quiet Otter").let { m ->
            m.copy(me = checkNotNull(m.me).copy(devices = listOf(device("a"), device("b"))))
        }
        val agent = LinkingAgent(shared)
        var startedOver = 0
        val state = appState(agent) { startedOver++ }
        assertEquals(false, state.canLinkThisDevice)

        assertFailsWith<ClientError.NotAllowed> { state.startLinking(scans = false, noLog) }
        runCurrent()
        assertEquals(0, agent.deletes)
        assertEquals(false, agent.model.value.config.linking)
        assertEquals(0, startedOver)
    }

    @Test
    fun aLinkedDeviceIsNotOfferedALinkThatOnlyFails() = runTest {
        val agent = LinkingAgent(ready("Quiet Otter"))
        val state = appState(agent)
        assertTrue(state.canLinkThisDevice)

        agent.model.value = paired(Card(name = "Ann")).copy(config = Config())
        runCurrent()
        assertEquals(false, state.canLinkThisDevice)
    }

    @Test
    fun theCodeScreenStaysUntilTheLinkedAccountsCardArrivesInsteadOfAHomeWithTheOldName() = runTest {
        val agent = LinkingAgent(awaitingLink())
        val state = appState(agent)

        agent.model.value = paired(card = null)
        runCurrent()
        assertEquals(AppStage.Linking, state.ui)
        assertEquals(true, agent.model.value.config.linking)

        agent.model.value = paired(Card(name = ""))
        runCurrent()
        assertEquals(AppStage.Home(""), state.ui)
        assertEquals(false, agent.model.value.config.linking)
    }

    @Test
    fun aLinkedDeviceThatGoesOfflineBeforeTheCardArrivesOpensHomeAfterTheTroubleGrace() = runTest {
        val agent = LinkingAgent(awaitingLink())
        val state = appState(agent)

        agent.model.value = paired(card = null).copy(connection = Connection.NoNetwork)
        advanceTimeBy(TroubleGrace - 1.milliseconds)
        runCurrent()
        assertEquals(AppStage.Linking, state.ui)

        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertEquals(AppStage.Home(""), state.ui)
        assertEquals(false, agent.model.value.config.linking)
    }

    @Test
    fun aConnectionStillStartingAfterPairingDoesNotOpenHomeBeforeTheCard() = runTest {
        val agent = LinkingAgent(awaitingLink())
        val state = appState(agent)

        agent.model.value = paired(card = null).copy(connection = Connection.Connecting)
        advanceTimeBy(TroubleGrace + 1.seconds)
        runCurrent()
        assertEquals(AppStage.Linking, state.ui)

        advanceTimeBy(1.seconds)
        agent.model.value = paired(Card(name = "Ann"))
        runCurrent()
        assertEquals(AppStage.Home("Ann"), state.ui)
        assertEquals(false, agent.model.value.config.linking)
    }

    @Test
    fun aCardThatNeverArrivesDoesNotHoldTheCodeScreenPastTheCeiling() = runTest {
        val agent = LinkingAgent(awaitingLink())
        val state = appState(agent)

        advanceTimeBy(LinkedCardCeiling * 2)
        agent.model.value = paired(card = null)
        advanceTimeBy(LinkedCardCeiling - 1.milliseconds)
        runCurrent()
        assertEquals(AppStage.Linking, state.ui)

        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertEquals(AppStage.Home(""), state.ui)
        assertEquals(false, agent.model.value.config.linking)
    }

    @Test
    fun aRestartWhileTheOldAccountWasBeingDeletedOpensHomeInsteadOfAnEndlessCodeScreen() = runTest {
        val agent = LinkingAgent(ready("Quiet Otter").copy(config = Config(linking = true)))
        val state = appState(agent)

        assertEquals(AppStage.Home("Quiet Otter"), state.ui)
        assertEquals(false, agent.model.value.config.linking)
    }

    @Test
    fun aRestartWhileTheLinkedAccountLoadsKeepsWaitingForItsCard() = runTest {
        val agent = LinkingAgent(paired(card = null))
        val state = appState(agent)
        assertEquals(AppStage.Linking, state.ui)

        agent.model.value = paired(Card(name = "Ann"))
        runCurrent()
        assertEquals(AppStage.Home("Ann"), state.ui)
        assertEquals(false, agent.model.value.config.linking)
    }

    @Test
    fun aDeviceWithAnAccountOpensHome() = runTest {
        val agent = StageAgent(ready("Ann"))
        val state = appState(agent)
        assertEquals(AppStage.Home("Ann"), state.ui)

        agent.model.value = ready("Anna").copy(session = SessionState.Starting)
        runCurrent()
        assertEquals(AppStage.Home("Anna"), state.ui)
    }

    @Test
    fun anUpgradeDemandBlocksTheAppAndRunsTheUpdater() = runTest {
        val updater = FakeUpdater()
        val agent = StageAgent(ready("Ann"), updater)
        val state = appState(agent)

        agent.model.value = AppModel.initial(Config()).copy(session = SessionState.UpgradeRequired("0.31"))
        runCurrent()
        assertEquals(AppStage.UpdateRequired("0.30.1", "0.31", UpdateAction.Ready), state.ui)

        state.update()
        state.update()
        runCurrent()
        assertEquals(AppStage.UpdateRequired("0.30.1", "0.31", UpdateAction.Running(null)), state.ui)
        assertEquals(1, updater.calls)

        updater.download.value = UpdateDownload(10, 100)
        runCurrent()
        assertEquals(UpdateAction.Running(UpdateDownload(10, 100)), (state.ui as AppStage.UpdateRequired).update)

        updater.download.value = null
        updater.result.completeExceptionally(IllegalStateException("disk full"))
        runCurrent()
        assertEquals(UpdateAction.Failed, (state.ui as AppStage.UpdateRequired).update)

        updater.result = CompletableDeferred()
        state.update()
        runCurrent()
        assertEquals(2, updater.calls)
    }

    @Test
    fun aBuildWithoutAnUpdaterOffersNoUpdateButton() = runTest {
        val agent = StageAgent(AppModel.initial(Config()).copy(session = SessionState.UpgradeRequired("0.31")))
        val state = appState(agent)

        assertEquals(AppStage.UpdateRequired("0.30.1", "0.31", UpdateAction.Unavailable), state.ui)
        state.update()
        runCurrent()
        assertEquals(AppStage.UpdateRequired("0.30.1", "0.31", UpdateAction.Unavailable), state.ui)
    }

    @Test
    fun aRemovedDeviceHoldsHomeUntilTheNextAgentAndStartsOverByItself() = runTest {
        val agent = StageAgent(ready("Ann"))
        var startedOver = 0
        val state = appState(agent) { startedOver++ }

        agent.model.value = ready("Ann").copy(session = SessionState.Gone(GoneReason.DeviceRevoked), erasing = true)
        runCurrent()

        assertEquals(AppStage.Home("Ann"), state.ui)
        assertEquals(1, startedOver)
    }

    @Test
    fun aRemovedDeviceIsSignedOutAndStartsOverOnRequest() = runTest {
        val agent = StageAgent(ready("Ann"))
        var startedOver = 0
        val state = appState(agent) { startedOver++ }
        state.startOver()
        runCurrent()
        assertEquals(0, startedOver)

        agent.model.value = AppModel.initial(Config()).copy(session = SessionState.Gone(GoneReason.DeviceRevoked))
        runCurrent()
        assertEquals(AppStage.SignedOut(GoneReason.DeviceRevoked), state.ui)

        state.startOver()
        runCurrent()
        assertEquals(1, startedOver)
    }

    @Test
    fun linkingASignedOutDeviceStartsOverOnceAndShowsTheCode() = runTest {
        fun born(config: Config): StageAgent {
            val out = config.removed != RemovalReason.REMOVAL_REASON_UNSPECIFIED
            val session = if (out) SessionState.Gone(GoneReason.DeviceRevoked) else SessionState.Online
            return StageAgent(AppModel.initial(config).copy(session = session))
        }
        var agent = born(Config(removed = RemovalReason.REMOVAL_REASON_DEVICE_REVOKED))
        var startedOver = 0
        lateinit var state: AppState
        fun start() {
            state = appState(agent) {
                if (++startedOver < 3) {
                    agent = born(agent.model.value.config)
                    start()
                }
            }
        }
        start()

        state.startLinking(scans = false, noLog)
        runCurrent()

        assertEquals(1, startedOver)
        assertEquals(AppStage.Linking, state.ui)
    }

    @Test
    fun aMoveToAnotherServerStartsOverOnce() = runTest {
        val agent = StageAgent(ready("Ann"))
        var startedOver = 0
        appState(agent, onStartOver = { startedOver++ })

        agent.model.value = agent.model.value.copy(serverMoved = true)
        runCurrent()
        agent.model.value = agent.model.value.copy(me = null)
        runCurrent()

        assertEquals(1, startedOver)
    }

    @Test
    fun closingStopsFollowingTheAgent() = runTest {
        val agent = StageAgent(ready("Ann"))
        val state = appState(agent)

        state.close()
        agent.model.value = AppModel.initial(Config()).copy(session = SessionState.Gone(GoneReason.AccountClosed))
        runCurrent()
        assertEquals(AppStage.Home("Ann"), state.ui)
    }

    @Test
    fun theConfigFollowerStopsAfterClose() = runTest {
        val agent = StageAgent(ready("Ann"))
        val state = appState(agent)
        assertEquals(false, state.seasonOff)

        state.close()
        agent.model.value = agent.model.value.copy(config = agent.model.value.config.copy(season_off = true))
        runCurrent()
        assertEquals(false, state.seasonOff)
    }
}
