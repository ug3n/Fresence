package app.fresence.ui.onboarding

import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.media.LogError
import app.fresence.model.AccountLeaving
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.LinkCodeSide
import app.fresence.model.REASON_DELETION_EXPIRED
import app.fresence.model.RoomId
import app.fresence.model.SyncBroken
import app.fresence.ui.LeavingAgent
import app.fresence.ui.app.AppStage
import app.fresence.ui.app.AppState
import app.fresence.ui.app.IncomingLink
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.isDeletionCancelled
import fresence.local.v1.Config
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

private const val CODE_A = "code-a"
private const val CODE_B = "code-b"
private const val NOT_A_CODE = "not-a-code"

private val noLog: LogError = { _, _, _ -> }

private fun Agent.readingTestCodes() = object : Agent by this {
    override fun linkCodeSide(code: String) = if (code == CODE_A || code == CODE_B) LinkCodeSide.Account else throw ClientError.InvalidCode("test")
}

private class LaunchingAgent(private val leaving: LeavingAgent, private val account: Agent) : Agent by leaving {
    val creating = CompletableDeferred<Unit>()
    val attempt = CompletableDeferred<Unit>()
    var roomCalls = 0

    override suspend fun createAccount(name: String) {
        creating.await()
        val me = checkNotNull(account.model.value.me)
        leaving.model.update { it.copy(me = me.copy(devices = me.devices.take(1)), session = account.model.value.session, roomsLoaded = true) }
    }

    override suspend fun createRoom(name: String): RoomId {
        roomCalls++
        throw ClientError.Offline
    }

    override fun joinByCode(code: String): Flow<String> = flow {
        creating.await()
        throw ClientError.Failed("account_exists")
    }

    override suspend fun deleteAccountOnceOnline(code: String?) {
        attempt.await()
        leaving.deleteAccountOnceOnline(code)
    }
}

class LeaveToLinkStateTest : MainClockTest() {
    private val account = SampleAgent(DemoClock())
    private val leaving = LeavingAgent(account.readingTestCodes()).also { agent ->
        agent.model.update { m -> m.copy(rooms = emptyList(), me = m.me?.let { it.copy(devices = it.devices.take(1)) }) }
    }
    private val newcomer = LeavingAgent(OnboardingAgent(DemoClock()).readingTestCodes())
    private val launching = LaunchingAgent(newcomer, account)
    private val carry = LinkCarry()

    private fun endingLeaves(body: suspend TestScope.() -> Unit) = runTestOnMain {
        try {
            body()
        } finally {
            launching.creating.complete(Unit)
            launching.attempt.complete(Unit)
            runCurrent()
            leaving.deletes()
            newcomer.deletes()
            runCurrent()
        }
    }

    private fun TestScope.scanner(agent: Agent = leaving) = closing(NewScanState(agent, carry = carry, logWarn = noLog)).also { runCurrent() }

    private fun TestScope.appState(agent: Agent = leaving) =
        AppState(agent, "0.30.1", backgroundScope, linkCarry = carry, onStartOver = {}).also { runCurrent() }

    private fun TestScope.firstLaunch() =
        closing(FirstAccount(launching, null, "Quiet Otter", "Friends", MutableStateFlow(false), carry, noLog)).also { runCurrent() }

    private fun TestScope.waitsForCodeA(): NewScanState<*> {
        val scans = scanner()
        scans.scanned(CODE_A)
        runCurrent()
        leaving.moves(AccountLeaving.WAITING)
        runCurrent()
        return scans
    }

    @Test
    fun aCodePastedWhileALeaveWithoutACodeWaitsIsTheOneTheAccountIsLeftFor() = endingLeaves {
        val state = appState()
        val click = launch { state.startLinking(scans = false, noLog) }
        runCurrent()
        leaving.moves(AccountLeaving.WAITING)
        runCurrent()
        state.stopLinking()

        state.open(IncomingLink.Device(CODE_B))
        scanner()

        assertEquals(listOf(null, CODE_B), leaving.asked)
        assertTrue(leaving.model.value.config.linking, "the account goes as a plain deletion")
        assertEquals(CODE_B, carry.code)
        assertTrue(state.linkShown, "the end of the older leave closed the surface of the new code")
        assertTrue(click.isCompleted && !click.isCancelled)
    }

    @Test
    fun theAccountIsLeftForTheNewestCodeNotForTheOneScannedBefore() = endingLeaves {
        val scans = waitsForCodeA()

        carry.bring(CODE_B)
        runCurrent()

        assertEquals(listOf<String?>(CODE_A, CODE_B), leaving.asked)
        assertEquals(CODE_B, carry.code)
        assertTrue(leaving.model.value.config.linking)
        assertIs<NewScanUi.Leaving>(scans.ui.value)
    }

    @Test
    fun theSameCodeOrOneThatIsNoCodeLeavesTheRunningLeaveAlone() = endingLeaves {
        waitsForCodeA()

        listOf(CODE_A, NOT_A_CODE).forEach {
            carry.bring(it)
            runCurrent()
        }

        assertEquals(listOf<String?>(CODE_A), leaving.asked)
        assertEquals(AccountLeaving.WAITING, leaving.model.value.accountLeaving)
        assertEquals(CODE_A, carry.code)
    }

    @Test
    fun aNewCodeAfterTheRequestLeftDoesNotReplaceTheOneTheAccountGoesFor() = endingLeaves {
        val scans = waitsForCodeA()
        leaving.moves(AccountLeaving.SENT)

        carry.bring(CODE_B)
        runCurrent()
        assertIs<NewScanUi.Leaving>(scans.ui.value)
        leaving.deletes()
        runCurrent()

        assertEquals(listOf<String?>(CODE_A), leaving.asked)
        assertEquals(CODE_A, carry.code)
        assertNull(carry.arrived.value, "the next agent would join the code that came too late")
    }

    @Test
    fun aNewCodeAsTheOldOneExpiresIsLeftForAndTheExpiryIsNotSaid() = endingLeaves {
        val scans = waitsForCodeA()

        carry.bring(CODE_B)
        leaving.ends(ClientError.NotAllowed(REASON_DELETION_EXPIRED))
        runCurrent()

        assertEquals(listOf<String?>(CODE_A, CODE_B), leaving.asked)
        assertIs<NewScanUi.Leaving>(scans.ui.value)
        assertNull(carry.takeUntold())
    }

    @Test
    fun aCodeThatExpiresAfterBackIsLeftForTheNoticeByTheScannerThatOutlivesBack() = endingLeaves {
        val state = appState()
        carry.open = true
        val scans = waitsForCodeA()
        state.stopLinking()

        leaving.ends(ClientError.NotAllowed(REASON_DELETION_EXPIRED))
        runCurrent()

        assertEquals(NewScanUi.Scanning(CODE_A), scans.ui.value)
        assertEquals(LinkProblem.Expired, carry.takeUntold())
    }

    @Test
    fun aCodeThatExpiresOnTheOpenScannerIsSaidThereAndNotAgain() = endingLeaves {
        carry.open = true
        val scans = waitsForCodeA()

        leaving.ends(ClientError.NotAllowed(REASON_DELETION_EXPIRED))
        runCurrent()

        assertEquals(NewScanUi.Scanning(CODE_A, LinkProblem.Expired), scans.ui.value)
        assertNull(carry.takeUntold())
    }

    @Test
    fun aLeaveWithoutACodeThatFailedOnTheFirstLaunchIsTold() = endingLeaves {
        firstLaunch()
        newcomer.editConfig { it.copy(linking = true) }
        launching.creating.complete(Unit)
        launching.attempt.complete(Unit)
        runCurrent()
        assertEquals(listOf<String?>(null), newcomer.asked)

        newcomer.ends(ClientError.Failed("test"))
        runCurrent()

        assertEquals(LinkProblem.Failed, carry.takeUntold())
    }

    @Test
    fun aCancelledLeaveLeavesNothingToTell() = endingLeaves {
        val state = appState()
        launch { state.startLinking(scans = false, noLog) }
        runCurrent()

        state.cancelLeaving()
        runCurrent()

        assertNull(carry.leave)
        assertNull(carry.takeUntold())
    }

    @Test
    fun aNewCodeWhileTheRoomsOfTheOldOneAreAskedAboutAsksForItself() = endingLeaves {
        leaving.model.update { it.copy(rooms = account.model.value.rooms) }
        val scans = scanner()
        scans.scanned(CODE_A)
        runCurrent()

        carry.bring(NOT_A_CODE)
        runCurrent()
        assertEquals(CODE_A, assertIs<NewScanUi.AskLeave>(scans.ui.value).code)
        carry.bring(CODE_B)
        runCurrent()

        assertEquals(CODE_B, assertIs<NewScanUi.AskLeave>(scans.ui.value).code)
        assertEquals(emptyList(), leaving.asked)
    }

    @Test
    fun aLinkPressedDuringADeletionFromSettingsNeverTurnsItIntoALink() = endingLeaves {
        val written = mutableListOf<Boolean>()
        val agent = object : Agent by leaving {
            override suspend fun editConfig(edit: (Config) -> Config) {
                leaving.editConfig(edit)
                written += leaving.model.value.config.linking
            }
        }
        leaving.moves(AccountLeaving.WAITING)
        val state = appState(agent)

        state.startLinking(scans = false, noLog)

        assertEquals(LinkProblem.DeletionWaiting, carry.takeUntold())
        assertFalse(true in written)
        assertFalse(state.linkShown)
        assertEquals(AccountLeaving.WAITING, leaving.model.value.accountLeaving)
    }

    @Test
    fun aBrokenAccountLeftFromTheHomeSheetNeverFlashesTheLinkPage() = endingLeaves {
        leaving.model.update { m ->
            m.copy(rooms = account.model.value.rooms, me = m.me?.copy(syncBroken = SyncBroken("refused", pairNewAccount = true)))
        }
        val shown = mutableListOf<Boolean>()
        lateinit var state: AppState
        val watched = object : Agent by leaving {
            override suspend fun editConfig(edit: (Config) -> Config) {
                delay(1.milliseconds)
                shown += state.linkShown
                leaving.editConfig(edit)
                delay(1.milliseconds)
                shown += state.linkShown
            }
        }
        state = appState(watched)
        state.startLinking(scans = false, noLog)
        launch { state.leaveAndLink(noLog) }
        advanceTimeBy(10.milliseconds)
        assertEquals(AccountLeaving.CHECKING, state.leaveStep)

        leaving.cancelAccountDeletion()
        advanceTimeBy(10.milliseconds)

        assertNull(carry.leave)
        assertEquals(List(4) { false }, shown)
        assertFalse(state.linkShown)
    }

    @Test
    fun backWorksWhileABrokenAccountWaitsToBeLeftAndTheLeaveStaysALeaveToLink() = endingLeaves {
        leaving.model.update { m -> m.copy(me = m.me?.copy(syncBroken = SyncBroken("refused", pairNewAccount = true))) }
        val state = appState()
        launch { state.startLinking(scans = false, noLog) }
        runCurrent()
        leaving.moves(AccountLeaving.WAITING)
        runCurrent()
        assertFalse(state.leavingAccount, "Back is dead while the leave can still be cancelled")

        state.stopLinking()
        runCurrent()

        assertFalse(state.linkShown)
        assertTrue(leaving.model.value.config.linking, "the account goes as a plain deletion")
        leaving.moves(AccountLeaving.SENT)
        runCurrent()
        assertTrue(state.leavingAccount)
    }

    @Test
    fun theAccountOfTheFirstLaunchIsNotTakenForTheLinkedOne() = endingLeaves {
        val shows = closing(NewShowState(newcomer))
        runCurrent()
        val me = checkNotNull(account.model.value.me)

        newcomer.model.update { it.copy(me = me.copy(devices = me.devices.take(1)), session = account.model.value.session) }
        runCurrent()
        assertFalse(shows.ui.value.joined, "an account that is about to be left is shown as linked")

        newcomer.model.update { it.copy(me = me) }
        runCurrent()
        assertTrue(shows.ui.value.joined)
    }

    @Test
    fun aRetryOfTheFirstLaunchDoesNotEndTheLeaveForTheNewestCode() = endingLeaves {
        launching.creating.complete(Unit)
        launching.attempt.complete(Unit)
        val first = firstLaunch()
        assertEquals(1, launching.roomCalls)
        val scans = scanner(launching)
        scans.scanned(CODE_A)
        runCurrent()
        newcomer.moves(AccountLeaving.WAITING)
        first.retry()
        runCurrent()

        carry.bring(CODE_B)
        runCurrent()

        assertEquals(listOf<String?>(CODE_A, CODE_B), newcomer.asked)
        assertTrue(newcomer.model.value.config.linking, "the account goes as a plain deletion")
        assertEquals(CODE_B, carry.code)
        assertEquals(1, launching.roomCalls, "a room was made in an account that is being left")
    }

    @Test
    fun aNewCodeBeforeTheOldLeaveStartedWaitsForItAndReplacesIt() = endingLeaves {
        launching.creating.complete(Unit)
        firstLaunch()
        val scans = scanner(launching)
        scans.scanned(CODE_A)
        runCurrent()
        assertEquals(emptyList(), newcomer.asked)

        carry.bring(CODE_B)
        runCurrent()
        launching.attempt.complete(Unit)
        runCurrent()

        assertEquals(listOf<String?>(CODE_A, CODE_B), newcomer.asked)
        assertEquals(CODE_B, carry.code)
    }

    private fun TestScope.backFromTheFirstLaunchThatLeavesForCodeA() {
        firstLaunch()
        val scans = scanner(launching)
        scans.scanned(CODE_A)
        runCurrent()
        launching.creating.complete(Unit)
        launching.attempt.complete(Unit)
        runCurrent()
        assertEquals(listOf<String?>(CODE_A), newcomer.asked)
        newcomer.moves(AccountLeaving.WAITING)
        scans.dismiss()
        scans.close()
        runCurrent()
    }

    @Test
    fun backOnTheFirstLaunchKeepsTheCodeAndTheScannerShowsTheLeaveAgain() = endingLeaves {
        backFromTheFirstLaunchThatLeavesForCodeA()
        assertEquals(CODE_A, carry.code)

        carry.open = true
        val again = scanner(launching)
        assertIs<NewScanUi.Leaving>(again.ui.value)
        newcomer.ends(ClientError.NotAllowed(REASON_DELETION_EXPIRED))
        runCurrent()

        assertEquals(NewScanUi.Scanning(CODE_A, LinkProblem.Expired), again.ui.value)
        assertEquals("", carry.code)
        assertFalse(newcomer.model.value.config.linking)
    }

    @Test
    fun aFirstLaunchLeaveCancelledInSettingsIsNotStartedAgainByTheNextScanner() = endingLeaves {
        backFromTheFirstLaunchThatLeavesForCodeA()

        newcomer.cancelAccountDeletion()
        runCurrent()

        assertEquals("", carry.code)
        assertEquals(NewScanUi.Scanning(), scanner(launching).ui.value)
        assertEquals(1, newcomer.asked.size)
        assertEquals(1, launching.roomCalls, "the kept account did not go on to its room")
    }

    @Test
    fun backBeforeTheLeaveIsWrittenDownDoesNotTurnItIntoAPlainDeletion() = endingLeaves {
        val written = CompletableDeferred<Unit>()
        val slowDisk = object : Agent by leaving {
            override suspend fun editConfig(edit: (Config) -> Config) {
                written.await()
                leaving.editConfig(edit)
            }
        }
        val state = appState(slowDisk)

        launch { state.startLinking(scans = false, noLog) }
        runCurrent()
        launch { state.stopLinking() }
        runCurrent()
        written.complete(Unit)
        runCurrent()
        leaving.deletes()
        runCurrent()

        assertEquals(AppStage.Linking, state.ui)
    }

    @Test
    fun aLeaveThatFailsForAnUnknownReasonLeavesItsCauseInTheLog() = endingLeaves {
        val broken = IllegalStateException("disk")
        val failing = object : Agent by leaving {
            override suspend fun deleteAccountOnceOnline(code: String?) = throw broken
        }
        val logged = mutableListOf<Pair<String, Throwable?>>()

        carry.leaving(failing, LinkLeave()) { event, _, cause -> logged += event to cause }

        assertEquals(listOf<Pair<String, Throwable?>>("link_leave_failed" to broken), logged)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aLeaveCutByAClosedCoreIsNotTakenForALeft() = endingLeaves {
        val closed = object : Agent by leaving {
            override suspend fun deleteAccountOnceOnline(code: String?) = throw CancellationException("the store is closed")
        }
        val leave = LinkLeave()

        val cut = launch { carry.leaving(closed, leave, noLog) }
        cut.join()

        assertTrue(cut.isCancelled)
        assertNull(carry.leave)
        assertFalse(carry.open)
        assertNull(carry.untoldWhileClosed)
        assertTrue(leave.end.getCompletionExceptionOrNull()?.isDeletionCancelled() == true)
    }
}
