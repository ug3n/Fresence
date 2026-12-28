package app.fresence.ui.onboarding

import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoInviteLink
import app.fresence.media.LogError
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.JoinResult
import app.fresence.model.REASON_DELETION_CANCELLED
import app.fresence.model.REASON_SERVER_MOVING
import app.fresence.model.RoomId
import app.fresence.model.named
import app.fresence.ui.DESKTOP_SOURCE
import app.fresence.ui.Packs
import app.fresence.ui.app.AppState
import app.fresence.ui.app.IncomingLink
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.connection.AccountProblem
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.JoinState
import app.fresence.ui.rooms.RoomsState
import app.fresence.uikit.resources.unlinked_generic
import app.fresence.uikit.resources.unlinked_media_upload
import app.fresence.uikit.resources.unlinked_packs
import app.fresence.uikit.resources.unlinked_room_log
import app.fresence.uikit.resources.unlinked_rooms
import app.fresence.uikit.unlinkedText
import fresence.content.v1.Layout
import fresence.local.v1.Config
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import app.fresence.uikit.resources.Res as KitRes

private val SETTLE_LIMIT = 10.seconds
private const val SETTLE_STEP = 5L
private const val QUIET_WAIT = 300L

private val noLog: LogError = { _, _, _ -> }

private class FlakyAgent(private val inner: OnboardingAgent) : Agent by inner {
    override var model: StateFlow<AppModel> = inner.model
    var creates = 0
    var moving = false
    var offline = false
    var limited = false
    var integrityDown = false
    var codeAskedDuringCreate = false
    var deletes = 0
    var roomCalls = 0
    var roomFails = false
    var roomAnswerLost = false
    var createAnswer: CompletableDeferred<Unit>? = null

    override suspend fun createAccount(name: String) {
        creates++
        if (moving) throw ClientError.Failed(REASON_SERVER_MOVING)
        if (offline) throw ClientError.Offline
        if (limited) throw ClientError.Limit("registration_rate_limited", 10.minutes)
        if (integrityDown) throw ClientError.Limit("registration_integrity_unavailable", 30.seconds)
        if (codeAskedDuringCreate) inner.editConfig { it.copy(linking = true) }
        createAnswer?.await()
        inner.createAccount(name)
    }

    override suspend fun createRoom(name: String): RoomId {
        roomCalls++
        if (roomFails) throw ClientError.Offline
        val room = inner.createRoom(name)
        if (roomAnswerLost) throw ClientError.Offline
        return room
    }

    var leaveFails = 0

    override suspend fun leave(room: RoomId) {
        if (leaveFails-- > 0) throw ClientError.Offline
        inner.leave(room)
    }

    fun advance(by: Duration) = inner.advance(by)

    suspend fun joinOtherAccount() {
        inner.createAccount("Nika")
        inner.editConfig { it.copy(generated_name = "") }
    }

    var deletionCancelled = false

    override suspend fun deleteAccountOnceOnline(code: String?) {
        deletes++
        if (deletionCancelled) throw ClientError.NotAllowed(REASON_DELETION_CANCELLED)
        inner.deleteAccountOnceOnline(code)
    }
}

class FirstAccountTest : MainClockTest() {
    private val set = starterSets(Packs, emptyList()).first()
    private var agent = newcomer()
    private val online = MutableStateFlow(true)

    private fun newcomer(config: Config = Config()) = FlakyAgent(OnboardingAgent(DemoClock(), config) { tryOnLayouts(set, it) })

    private suspend fun TestScope.first() = closing(FirstAccount(agent, set, "Quiet Otter", "Friends", online, LinkCarry(), noLog)).also { first ->
        settle { first.ui.value.done || first.ui.value.problem != null || agent.model.value.config.linking }
    }

    // The set's layout resolves off the test dispatcher.
    private suspend fun TestScope.settle(until: () -> Boolean) {
        runCurrent()
        val deadline = TimeSource.Monotonic.markNow() + SETTLE_LIMIT
        while (!until() && deadline.hasNotPassedNow()) {
            withContext(Dispatchers.Default) { delay(SETTLE_STEP) }
            runCurrent()
        }
    }

    private suspend fun TestScope.quiet() {
        runCurrent()
        withContext(Dispatchers.Default) { delay(QUIET_WAIT) }
        runCurrent()
    }

    private fun name() = agent.model.value.me?.content?.main_card?.name

    @Test
    fun launchMakesOneAccountWithTheGeneratedNameAndTheSet() = runTestOnMain {
        val first = first()

        assertTrue(first.ui.value.done)
        assertEquals(1, agent.creates)
        assertEquals("Quiet Otter", name())
        assertTrue(agent.model.value.me?.content?.main_card?.layout.let { it != null && (it.row + it.detail).isNotEmpty() })
        assertEquals("Quiet Otter", agent.model.value.config.generated_name)
    }

    private fun assertEveryTileHasItsOwnId(layout: Layout) {
        val ids = (layout.row + layout.detail).map { it.id }
        assertTrue(ids.isNotEmpty() && ids.none { it.isEmpty() } && ids.distinct().size == ids.size, "tile ids: $ids")
    }

    @Test
    fun aNeverEditedCardHasNoTileAShellCannotPin() = runTestOnMain {
        first()

        assertEveryTileHasItsOwnId(checkNotNull(agent.model.value.me?.content?.main_card?.layout))
    }

    @Test
    fun noReadySetHasATileAShellCannotPin() = runTestOnMain {
        val device = DeviceId(ByteString.EMPTY)
        for (starter in starterSets(Packs, emptyList()) + starterSets(Packs, listOf(DESKTOP_SOURCE))) {
            tryOnLayouts(starter, device).forEach(::assertEveryTileHasItsOwnId)
        }
    }

    @Test
    fun aMoveToAnotherServerShowsNoAccountFailure() = runTestOnMain {
        agent.moving = true
        val first = closing(FirstAccount(agent, set, "Quiet Otter", "Friends", online, LinkCarry(), noLog))
        runCurrent()

        assertEquals(1, agent.creates)
        assertNull(first.ui.value.problem)
        assertFalse(first.ui.value.done)
    }

    @Test
    fun offlineLaunchShowsTheProblemAndMakesTheAccountOnceTheNetworkReturns() = runTestOnMain {
        agent.offline = true
        online.value = false
        val first = first()
        assertEquals(AccountProblem.Offline, first.ui.value.problem)
        assertNull(agent.model.value.me)

        agent.offline = false
        advanceTimeBy(1.minutes)
        runCurrent()
        assertEquals(1, agent.creates)

        online.value = true
        settle { first.ui.value.done }
        assertTrue(first.ui.value.done)
        assertNull(first.ui.value.problem)
        assertEquals(2, agent.creates)
        assertNotNull(agent.model.value.me)
    }

    @Test
    fun theSetTriedOnBeforeTheAccountExistsIsTheOneItGetsAlsoAfterARetry() = runTestOnMain {
        agent.offline = true
        val first = first()
        first.tryOn(2)

        agent.offline = false
        first.retry()
        settle { first.ui.value.done }

        assertCardHasSet(2)
    }

    @Test
    fun theFirstSetPickedAfterAnotherOneIsTheOneTheAccountGets() = runTestOnMain {
        agent.offline = true
        val first = first()
        first.tryOn(2)
        first.tryOn(0)

        agent.offline = false
        first.retry()
        settle { first.ui.value.done }

        assertCardHasSet(0)
    }

    @Test
    fun aSetPickedWhileTheRoomIsStillOwedGoesOnTheCard() = runTestOnMain {
        agent.roomFails = true
        val first = first()
        assertCardHasSet(0)
        first.tryOn(2)
        val picked = layoutOf(2)
        settle { agent.model.value.me?.content?.main_card?.layout == picked }

        assertCardHasSet(2)
    }

    @Test
    fun aSetTriedOnRightAfterJoiningAnotherAccountLeavesItsCardAlone() = runTestOnMain {
        agent.createAnswer = CompletableDeferred()
        val first = closing(FirstAccount(agent, set, "Quiet Otter", "Friends", online, LinkCarry(), noLog))
        runCurrent()
        agent.joinOtherAccount()
        assertFalse(first.ui.value.done)

        first.tryOn(2)
        quiet()

        assertCardHasSet(0)
    }

    @Test
    fun theSetPickedOfflineIsStillThereAfterARestart() = runTestOnMain {
        agent.offline = true
        val killed = first()
        killed.tryOn(2)
        runCurrent()
        killed.close()

        agent.offline = false
        val restarted = closing(FirstAccount(agent, set, "Quiet Otter", "Friends", online, LinkCarry(), noLog))
        assertEquals(2, restarted.ui.value.set)
        settle { restarted.ui.value.done }

        assertCardHasSet(2)
    }

    @Test
    fun aWrittenSetIsNotWrittenAgainOverTheCardOnTheNextLaunch() = runTestOnMain {
        agent.offline = true
        val made = first()
        made.tryOn(2)
        agent.offline = false
        made.retry()
        settle { made.ui.value.done }
        assertCardHasSet(2)
        made.close()
        agent.editAccount(null) { content -> content.copy(main_card = content.main_card?.copy(layout = Layout())) }

        first()
        quiet()

        assertEquals(Layout(), agent.model.value.me?.content?.main_card?.layout)
    }

    private suspend fun layoutOf(page: Int) = tryOnLayouts(set, checkNotNull(agent.model.value.me).device)[page]

    private suspend fun assertCardHasSet(page: Int) = assertEquals(layoutOf(page), agent.model.value.me?.content?.main_card?.layout)

    @Test
    fun theRegistrationLimitWaitsItsTime() = runTestOnMain {
        agent.limited = true
        val first = first()
        assertEquals(AccountProblem.Limited(10.minutes), first.ui.value.problem)

        agent.limited = false
        advanceTimeBy(9.minutes)
        runCurrent()
        assertEquals(1, agent.creates)

        advanceTimeBy(1.minutes + 1.seconds)
        settle { first.ui.value.done }
        assertTrue(first.ui.value.done)
        assertEquals(2, agent.creates)
    }

    @Test
    fun theRegistrationLimitCountsItsMinutesDown() = runTestOnMain {
        agent.limited = true
        val first = first()
        fun minutes() = (first.ui.value.problem as AccountProblem.Limited).minutes
        assertEquals(10, minutes())

        advanceTimeBy(3.minutes + 1.seconds)
        assertEquals(7, minutes())

        advanceTimeBy(6.minutes + 30.seconds)
        assertEquals(1, minutes())
        assertEquals(1, agent.creates)
    }

    @Test
    fun theRegistrationLimitNamesWholeMinutesRoundedUp() {
        val minutes = listOf(null, 0.milliseconds, 1.milliseconds, 59.seconds, 60.seconds, 61.seconds, 25.minutes).map { AccountProblem.Limited(it).minutes }

        assertEquals(listOf(null, null, 1, 1, 1, 2, 25), minutes)
    }

    @Test
    fun anIntegrityOutageWaitsTheServersTimeAndIsNotTheNetworkLimit() = runTestOnMain {
        agent.integrityDown = true
        val first = first()
        assertEquals(AccountProblem.Failed, first.ui.value.problem)

        agent.integrityDown = false
        advanceTimeBy(29.seconds)
        runCurrent()
        assertEquals(1, agent.creates)

        advanceTimeBy(2.seconds)
        settle { first.ui.value.done }
        assertTrue(first.ui.value.done)
        assertEquals(2, agent.creates)
    }

    @Test
    fun anInviteCapturedBeforeRegistrationSurvivesALimitedRetryAndJoinsOnce() = runTestOnMain {
        val link = IncomingLink.Invite(SampleAgent(DemoClock()).invite(Sample.friends, 1, 7.days))
        val state = AppState(agent, "0.30.1", backgroundScope) {}.also { runCurrent() }
        state.open(link)
        agent.limited = true
        val first = first()
        assertEquals(AccountProblem.Limited(10.minutes), first.ui.value.problem)
        assertEquals(link, state.incoming)
        assertNull(agent.model.value.me)

        agent.limited = false
        first.retry()
        settle { first.ui.value.done }
        assertTrue(first.ui.value.done)
        assertEquals(link, state.incoming)

        val join = closing(JoinState(agent, link.text))
        join.join()
        runCurrent()
        state.opened()

        assertEquals(Sample.friends, join.ui.joined)
        assertEquals(1, agent.model.value.rooms.count { it.id == Sample.friends })
        assertNull(state.incoming)
    }

    @Test
    fun anUnlinkedRefusalNamesWhatIsLockedAndAnUnknownLimitFallsBack() {
        val texts = listOf("media_upload", "rooms", "packs", "room_log", "room_feed", "", null).map(::unlinkedText)

        assertEquals(
            listOf(
                KitRes.string.unlinked_media_upload,
                KitRes.string.unlinked_rooms,
                KitRes.string.unlinked_packs,
                KitRes.string.unlinked_room_log,
                KitRes.string.unlinked_generic,
                KitRes.string.unlinked_generic,
                KitRes.string.unlinked_generic,
            ),
            texts,
        )
    }

    @Test
    fun theAccountIsMadeByItselfOnAPlatformThatNeverReportedTheNetworkLost() = runTestOnMain {
        agent.offline = true
        val first = first()

        agent.offline = false
        settle { first.ui.value.done }

        assertNull(first.ui.value.problem)
        assertNotNull(agent.model.value.me)
    }

    @Test
    fun aNetworkThatNeverPassesTheInternetProbeStillGetsItsAccount() = runTestOnMain {
        agent.offline = true
        online.value = false
        val first = first()

        agent.offline = false
        advanceTimeBy(2.minutes)
        settle { first.ui.value.done }

        assertNotNull(agent.model.value.me)
        assertTrue(first.ui.value.done)
    }

    @Test
    fun aNetworkThatComesBackMakesTheAccountWithoutWaitingOutTheBackoff() = runTestOnMain {
        agent.offline = true
        val first = first()
        advanceTimeBy(10.minutes)
        online.value = false
        runCurrent()

        agent.offline = false
        online.value = true
        runCurrent()

        assertNotNull(agent.model.value.me)
        assertTrue(first.ui.value.done)
    }

    @Test
    fun accountCreateOfflineKeepsTheInputAndRetries() = runTestOnMain {
        agent.offline = true
        val first = first()
        first.rename("Nika")
        runCurrent()

        assertEquals(AccountProblem.Offline, first.ui.value.problem)
        assertEquals("Nika", first.ui.value.name)
        assertNull(agent.model.value.me)

        agent.offline = false
        first.retry()
        settle { first.ui.value.done }

        assertTrue(first.ui.value.done)
        assertEquals("Nika", name())
    }

    @Test
    fun aNameTypedBeforeTheAccountExistsMakesTheAccount() = runTestOnMain {
        agent.offline = true
        val first = first()
        first.rename("  Nika ")
        first.rename("   ")
        agent.offline = false
        first.retry()
        settle { first.ui.value.done }

        assertEquals("Nika", name())
        assertEquals("Quiet Otter", agent.model.value.config.generated_name)
    }

    @Test
    fun aNameConfirmedOfflineIsStillThereAfterARestart() = runTestOnMain {
        agent.offline = true
        first().rename("Nika")
        runCurrent()

        val restarted = closing(FirstAccount(agent, set, "Quiet Otter", "Friends", online, LinkCarry(), noLog))
        runCurrent()

        assertEquals("Nika", restarted.ui.value.name)
    }

    private fun TestScope.whileTheAccountIsBeingMade(): Pair<FirstAccount, CompletableDeferred<Unit>> {
        val answer = CompletableDeferred<Unit>()
        agent.createAnswer = answer
        val first = closing(FirstAccount(agent, set, "Quiet Otter", "Friends", online, LinkCarry(), noLog))
        runCurrent()
        assertEquals(1, agent.creates)
        assertNull(agent.model.value.me)
        return first to answer
    }

    @Test
    fun aNameConfirmedWhileTheAccountIsBeingMadeIsNotLost() = runTestOnMain {
        val (first, answer) = whileTheAccountIsBeingMade()

        first.rename("Nika")
        answer.complete(Unit)
        settle { first.ui.value.done }

        assertTrue(first.ui.value.done)
        assertEquals("Nika", name())
        assertEquals(1, agent.creates)
    }

    @Test
    fun aRetriedSetUpKeepsANameGivenToTheAccountSince() = runTestOnMain {
        val (first, answer) = whileTheAccountIsBeingMade()
        agent.roomFails = true
        first.rename("Nika")
        answer.complete(Unit)
        settle { first.ui.value.problem != null }

        agent.roomFails = false
        agent.editAccount(null) { it.named("Bo") }
        first.retry()
        settle { first.ui.value.done }

        assertEquals("Bo", name())
    }

    @Test
    fun nothingIsMadeWhileTheDeviceShowsACode() = runTestOnMain {
        agent.editConfig { it.copy(linking = true) }
        val first = first()
        assertEquals(0, agent.creates)

        agent.editConfig { it.copy(linking = false) }
        settle { first.ui.value.done }
        assertTrue(first.ui.value.done)
        assertEquals(1, agent.creates)
    }

    @Test
    fun anAccountAddedByAnotherDeviceDuringTheBackoffEndsTheFirstLaunchAtOnce() = runTestOnMain {
        agent.offline = true
        online.value = false
        val first = first()
        assertFalse(first.ui.value.done)

        agent.editConfig { it.copy(linking = true) }
        agent.offline = false
        agent.createAccount("Ann")
        runCurrent()

        assertTrue(first.ui.value.done)
        assertNull(first.ui.value.problem)
        assertEquals("Ann", name())
    }

    @Test
    fun aCodeAskedWhileTheAccountIsBeingMadeClosesThatAccount() = runTestOnMain {
        agent.codeAskedDuringCreate = true
        val first = first()
        settle { first.ui.value.done }

        assertTrue(first.ui.value.done)
        assertEquals(1, agent.creates)
        assertEquals(1, agent.deletes)
        assertNull(agent.model.value.me)
        assertTrue(agent.model.value.config.linking)
    }

    @Test
    fun aCancelledLeaveOfTheNewAccountFinishesTheFirstLaunch() = runTestOnMain {
        agent.codeAskedDuringCreate = true
        agent.deletionCancelled = true
        val first = first()
        settle { first.ui.value.done }

        assertTrue(first.ui.value.done)
        assertNull(first.ui.value.problem)
        assertEquals(1, agent.deletes)
        assertEquals(1, agent.creates)
        assertFalse(agent.model.value.config.linking)
        assertEquals(1, agent.model.value.rooms.size)
    }

    @Test
    fun aFreshAccountLandsInARoomWithOnlyMeWherePostingWorks() = runTestOnMain {
        val home = closing(RoomsState(agent, DemoClock(), awaitedJoin = AwaitedJoin()))
        val first = first()
        settle { first.ui.value.done && home.ui.current != null }

        val room = agent.model.value.rooms.single()
        assertEquals(room.id, home.ui.current)
        assertEquals("Friends", room.name.value)
        assertEquals(listOf(agent.model.value.me?.account), room.members.map { it.account })
        assertTrue(home.ui.samples)
    }

    @Test
    fun aServerThatDoesNotAnswerIsNotCalledAMissingInternet() = runTestOnMain {
        agent.offline = true
        online.value = false
        val first = first()
        assertEquals(FirstWait.NoNetwork, first.ui.value.wait)

        online.value = true
        settle { first.ui.value.wait == FirstWait.Unreached }

        agent.offline = false
        first.retry()
        settle { first.ui.value.done }
        assertNull(first.ui.value.wait)
    }

    @Test
    fun theButtonDoesNotNameAMissingInternetBeforeTheDeviceSaidSo() = runTestOnMain {
        agent.offline = true
        val answer = MutableSharedFlow<Boolean>()
        val first = closing(FirstAccount(agent, set, "Quiet Otter", "Friends", answer, LinkCarry(), noLog))
        settle { first.ui.value.problem == AccountProblem.Offline }
        assertNull(first.ui.value.wait)

        settle { answer.subscriptionCount.value > 0 }
        answer.emit(true)
        settle { first.ui.value.wait != null }
        assertEquals(FirstWait.Unreached, first.ui.value.wait)
        agent.offline = false
    }

    @Test
    fun aRetryAfterAFailedRoomMakesOneRoom() = runTestOnMain {
        agent.roomFails = true
        val first = first()
        assertEquals(AccountProblem.Offline, first.ui.value.problem)
        assertTrue(agent.model.value.rooms.isEmpty())

        agent.roomFails = false
        agent.roomAnswerLost = true
        first.retry()
        settle { agent.roomCalls == 2 && first.ui.value.problem != null }
        agent.roomAnswerLost = false
        first.retry()
        settle { first.ui.value.done }

        assertTrue(first.ui.value.done)
        assertEquals(1, agent.creates)
        assertEquals(2, agent.roomCalls)
        assertEquals(1, agent.model.value.rooms.size)
    }

    @Test
    fun anAppKilledBeforeTheRoomExistsMakesItOnTheNextLaunch() = runTestOnMain {
        agent.editConfig { it.copy(generated_name = "Quiet Otter") }
        agent.createAccount("Quiet Otter")
        assertTrue(agent.model.value.rooms.isEmpty())

        val first = first()
        settle { first.ui.value.done && agent.model.value.rooms.isNotEmpty() && agent.model.value.config.first_room_made }

        assertEquals(listOf("Friends"), agent.model.value.rooms.map { it.name.value })
        assertEquals(1, agent.creates)
        assertTrue(agent.model.value.config.first_room_made)
    }

    @Test
    fun anAccountMadeAfterADeletedOneGetsItsRoomWhenKilledBeforeIt() = runTestOnMain {
        first()
        settle { agent.model.value.config.first_room_made }
        agent.deleteAccount()
        agent = newcomer(agent.model.value.config)

        agent.roomFails = true
        first().close()
        assertNotNull(agent.model.value.me)
        assertTrue(agent.model.value.rooms.isEmpty())
        agent.roomFails = false

        val next = first()
        settle { next.ui.value.done && agent.model.value.rooms.isNotEmpty() }

        assertEquals(listOf("Friends"), agent.model.value.rooms.map { it.name.value })
    }

    @Test
    fun anAccountThatLeftEveryRoomGetsNoNewRoomOnTheNextLaunch() = runTestOnMain {
        val first = first()
        settle { first.ui.value.done && agent.model.value.config.first_room_made }
        agent.leave(agent.model.value.rooms.single().id)
        assertTrue(agent.model.value.rooms.isEmpty())

        val next = first()
        quiet()

        assertTrue(agent.model.value.rooms.isEmpty())
        assertEquals(1, agent.roomCalls)
    }

    @Test
    fun anAccountThatJoinedARoomFirstNeverGetsAnOwnOneAfterLeavingIt() = runTestOnMain {
        agent.editConfig { it.copy(generated_name = "Quiet Otter") }
        agent.createAccount("Quiet Otter")
        val room = agent.createRoom("Dorm")
        val first = first()
        settle { agent.model.value.config.first_room_made }
        agent.leave(room)

        val next = first()
        quiet()

        assertTrue(agent.model.value.rooms.isEmpty())
        assertEquals(1, agent.roomCalls)
    }

    private suspend fun TestScope.withStarterRoom(): RoomId {
        first()
        settle { agent.model.value.config.first_room.isNotEmpty() }
        return agent.model.value.rooms.single().id
    }

    private suspend fun askToJoin(): RoomId =
        (agent.join(demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Maya's room", "Maya")) as JoinResult.Joined).room

    private suspend fun TestScope.letIn() {
        agent.advance(1.minutes)
        settle { agent.model.value.config.first_room.isEmpty() }
    }

    private fun roomIds() = agent.model.value.rooms.map { it.id }.toSet()

    @Test
    fun theUnusedStarterRoomGoesAwayOnlyWhenTheJoinIsThrough() = runTestOnMain {
        val starter = withStarterRoom()

        val joined = askToJoin()
        quiet()
        assertEquals(setOf(starter, joined), roomIds())

        letIn()
        assertEquals(setOf(joined), roomIds())
    }

    @Test
    fun aJoinAnsweredAfterARestartStillDropsTheUnusedStarterRoom() = runTestOnMain {
        val before = first()
        settle { agent.model.value.config.first_room.isNotEmpty() }
        val joined = askToJoin()
        before.close()

        first()
        letIn()
        assertEquals(setOf(joined), roomIds())
    }

    @Test
    fun aJoinThatIsGivenUpLeavesTheStarterRoom() = runTestOnMain {
        val starter = withStarterRoom()

        agent.leave(askToJoin())
        agent.advance(1.minutes)
        quiet()
        assertEquals(setOf(starter), roomIds())
    }

    @Test
    fun aStarterRoomUsedWhileTheJoinWaitedStays() = runTestOnMain {
        val uses = mapOf<String, suspend (RoomId) -> Unit>(
            "invited" to { agent.invite(it, 1, 1.days) },
            "renamed" to { agent.setRoomName(it, "Dorm") },
            "own card" to { room ->
                agent.editAccount(null) { it.copy(room_cards = mapOf(room.bytes.hex() to checkNotNull(it.main_card))) }
            },
        )
        for ((use, act) in uses) {
            agent = newcomer()
            val starter = withStarterRoom()
            val joined = askToJoin()
            act(starter)

            letIn()
            assertEquals(setOf(starter, joined), roomIds(), use)
        }
    }

    @Test
    fun aStarterRoomThatCouldNotBeLeftIsTriedAgain() = runTestOnMain {
        withStarterRoom()
        val joined = askToJoin()
        agent.leaveFails = 1

        letIn()
        assertEquals(-1, agent.leaveFails, "one refused leave, one that went through")
        assertEquals(setOf(joined), roomIds())
    }

    @Test
    fun aDeviceWithAnAccountMakesNothing() = runTestOnMain {
        agent.createAccount("Ann")
        val first = first()

        assertTrue(first.ui.value.done)
        assertEquals(1, agent.creates)
        assertEquals("Ann", name())
    }
}
