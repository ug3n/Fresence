package app.fresence.ui.onboarding

import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.media.LogError
import app.fresence.model.AccountCodeStep
import app.fresence.model.AccountLeaving
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.GoneReason
import app.fresence.model.REASON_ACCOUNT_SHARED
import app.fresence.model.REASON_DELETION_EXPIRED
import app.fresence.model.REASON_PROVISION_EXPIRED
import app.fresence.model.REASON_PROVISION_USED
import app.fresence.model.REASON_PROVISION_WITHDRAWN
import app.fresence.model.SessionState
import app.fresence.ui.LeavingAgent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.IncomingLink
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.leaveForLinking
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val noLog: LogError = { _, _, _ -> }

class LinkRolesStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val account = SampleAgent(clock)
    private val fresh = OnboardingAgent(clock)

    private fun devices() = account.model.value.me?.devices.orEmpty().size

    private suspend fun newDeviceCode() = fresh.newDeviceCode().first()

    private suspend fun accountCode() = assertIs<AccountCodeStep.Code>(account.accountCode().first()).code

    private fun TestScope.shows(agent: Agent = account) = closing(AccountShowState(agent)).also { runCurrent() }

    private fun TestScope.scans(agent: Agent = account) = closing(AccountScanState(agent)).also { runCurrent() }

    private fun TestScope.joins(agent: Agent) = closing(NewScanState(agent, logWarn = noLog)).also { runCurrent() }

    private fun failing(reason: String) = object : Agent by fresh {
        override fun joinByCode(code: String): Flow<String> = flow { throw ClientError.InvalidCode(reason) }
    }

    @Test
    fun theAccountShowingACodeAddsNothingUntilLinkIsPressed() = runTestOnMain {
        val before = devices()
        val shows = shows()
        assertIs<AccountShowUi.Confirm>(shows.ui.value)
        assertEquals(before, devices())

        shows.link()
        runCurrent()

        assertEquals(AccountShowUi.Done, shows.ui.value)
        assertEquals(before + 1, devices())
    }

    @Test
    fun leavingTheAccountsCodeBeforeLinkWithdrawsIt() = runTestOnMain {
        var waiting = 0
        val scanned = object : Agent by account {
            override fun accountCode(): Flow<AccountCodeStep> = flow {
                waiting++
                try {
                    emit(AccountCodeStep.Request("check") {})
                    awaitCancellation()
                } finally {
                    waiting--
                }
            }
        }
        val shows = shows(scanned)
        assertEquals(1, waiting)

        shows.dismiss()
        runCurrent()

        assertEquals(0, waiting)
    }

    @Test
    fun anExpiredOrOfflineAccountCodeIsSaidAndCanBeMadeAgain() = runTestOnMain {
        var failure: ClientError? = ClientError.InvalidCode(REASON_PROVISION_EXPIRED)
        val flaky = object : Agent by account {
            override fun accountCode(): Flow<AccountCodeStep> = flow {
                failure?.let { throw it }
                emit(AccountCodeStep.Code("code"))
                awaitCancellation()
            }
        }
        val shows = shows(flaky)
        assertEquals(AccountShowUi.Stopped(LinkProblem.Expired), shows.ui.value)

        failure = ClientError.Offline
        shows.retry()
        runCurrent()
        assertEquals(AccountShowUi.Stopped(LinkProblem.Offline), shows.ui.value)

        failure = null
        shows.retry()
        runCurrent()
        assertEquals(AccountShowUi.Showing("code"), shows.ui.value)
    }

    @Test
    fun aScannedNewDeviceIsAskedAboutBeforeItIsAdded() = runTestOnMain {
        val code = newDeviceCode()
        val before = devices()
        val scans = scans()

        scans.scanned(code)
        assertEquals(AccountScanUi.Confirm(code), scans.ui.value)
        assertEquals(before, devices())

        scans.link()
        runCurrent()

        assertEquals(AccountScanUi.Done, scans.ui.value)
        assertEquals(before + 1, devices())
    }

    @Test
    fun aRefusedCodeIsNotAskedAboutAgainByTheCamera() = runTestOnMain {
        val code = newDeviceCode()
        val scans = scans()
        scans.scanned(code)

        scans.cancel()
        scans.scanned(code)
        assertEquals(AccountScanUi.Scanning(ignored = code), scans.ui.value)

        scans.paste(code)
        assertEquals(AccountScanUi.Confirm(code), scans.ui.value)
    }

    @Test
    fun anAccountsCodeScannedByTheAccountIsSaidAndTheCameraGoesOn() = runTestOnMain {
        val code = accountCode()
        val scans = scans()

        scans.scanned(code)

        assertEquals(AccountScanUi.Scanning(code, LinkProblem.CodeForNewDevice), scans.ui.value)
    }

    @Test
    fun aUsedOrOfflineAddStaysOnTheConfirmation() = runTestOnMain {
        var failure: ClientError = ClientError.InvalidCode(REASON_PROVISION_USED)
        val refusing = object : Agent by account {
            override suspend fun addDevice(code: String) = throw failure
        }
        val code = newDeviceCode()
        val scans = scans(refusing)
        scans.scanned(code)

        scans.link()
        runCurrent()
        assertEquals(AccountScanUi.Confirm(code, problem = LinkProblem.CodeUsed), scans.ui.value)

        failure = ClientError.Offline
        scans.link()
        runCurrent()
        assertEquals(AccountScanUi.Confirm(code, problem = LinkProblem.Offline), scans.ui.value)
    }

    @Test
    fun aNewDeviceShowsACodeAndSaysWhenItExpired() = runTestOnMain {
        val expiring = object : Agent by fresh {
            override fun newDeviceCode(): Flow<String> = flow {
                emit("code")
                kotlinx.coroutines.delay(1)
                throw ClientError.InvalidCode(REASON_PROVISION_EXPIRED)
            }
        }
        val shows = closing(NewShowState(expiring)).also { runCurrent() }
        assertEquals(NewShowUi.Showing("code"), shows.ui.value)

        advanceUntilIdle()

        assertEquals(NewShowUi.Stopped(LinkProblem.Expired), shows.ui.value)
    }

    @Test
    fun aLinkedDeviceTakesItsCodeAwayAndSaysItLoadsUntilTheCardIsThere() = runTestOnMain {
        val linked = account.model.value
        val unread = linked.copy(me = linked.me?.let { it.copy(content = it.content.copy(main_card = null)) })
        val joining = object : Agent by fresh {
            override val model = MutableStateFlow(fresh.model.value)

            override fun newDeviceCode(): Flow<String> = flow {
                emit("code")
                awaitCancellation()
            }
        }
        val shows = closing(NewShowState(joining)).also { runCurrent() }
        assertEquals(NewShowUi.Showing("code"), shows.ui.value)

        joining.model.value = unread
        runCurrent()
        assertEquals(NewShowUi.Arriving, shows.ui.value)
        shows.retry()
        runCurrent()
        assertEquals(NewShowUi.Arriving, shows.ui.value)

        joining.model.value = linked
        runCurrent()
        assertEquals(NewShowUi.Done, shows.ui.value)
    }

    @Test
    fun aLinkedDeviceWhoseCardNeverComesStillEnds() = runTestOnMain {
        val linked = account.model.value
        val joining = object : Agent by fresh {
            override val model = MutableStateFlow(fresh.model.value)
        }
        val shows = closing(NewShowState(joining)).also { runCurrent() }

        joining.model.value = linked.copy(me = linked.me?.let { it.copy(content = it.content.copy(main_card = null)) })
        advanceUntilIdle()

        assertEquals(NewShowUi.Done, shows.ui.value)
    }

    @Test
    fun aNewDeviceJoinsTheAccountWhoseCodeItScans() = runTestOnMain {
        val joins = joins(fresh)

        joins.scanned(accountCode())
        advanceUntilIdle()

        assertEquals(NewScanUi.Done, joins.ui.value)
    }

    @Test
    fun aNewDevicesCodeScannedByANewDeviceIsSaid() = runTestOnMain {
        val code = newDeviceCode()
        val joins = joins(fresh)

        joins.scanned(code)

        assertEquals(NewScanUi.Scanning(code, LinkProblem.CodeFromNewDevice), joins.ui.value)
    }

    private fun aloneDevice(onDelete: () -> Unit) = object : Agent by account {
        override val model = MutableStateFlow(account.model.value.let { m -> m.copy(me = m.me?.let { it.copy(devices = it.devices.take(1)) }) })

        override suspend fun deleteAccountOnceOnline(code: String?) = onDelete()
    }

    private fun leavingDevice() = LeavingAgent(aloneDevice {}).also { agent -> agent.model.update { it.copy(rooms = emptyList()) } }

    private fun TestScope.scanner(agent: Agent, carry: LinkCarry) = closing(NewScanState(agent, carry = carry, logWarn = noLog)).also { runCurrent() }

    @Test
    fun aCancelledLeaveGoesBackToTheCameraAndSaysNothing() = runTestOnMain {
        val leaving = leavingDevice()
        val carry = LinkCarry()
        val scans = scanner(leaving, carry)
        val code = accountCode()
        scans.scanned(code)
        runCurrent()
        assertEquals(listOf<String?>(code), leaving.asked)
        assertIs<NewScanUi.Leaving>(scans.ui.value)

        scans.cancelLeaving()
        runCurrent()

        assertEquals(NewScanUi.Scanning(ignored = code), scans.ui.value)
        assertEquals("", carry.code)
        assertFalse(leaving.model.value.config.linking)
    }

    @Test
    fun aCancelAfterTheRequestLeftKeepsTheCodeScannedOnTheFirstLaunch() = runTestOnMain {
        val launching = LeavingAgent(fresh)
        val carry = LinkCarry()
        val scans = scanner(launching, carry)
        val code = accountCode()
        scans.scanned(code)
        assertEquals(NewScanUi.Requesting, scans.ui.value)
        launching.moves(AccountLeaving.WAITING)
        launching.sendsBeforeTheModelSaysSo()

        scans.cancelLeaving()

        assertEquals(code, carry.code, "the account goes and its new code is forgotten")
        assertEquals(NewScanUi.Requesting, scans.ui.value)
    }

    @Test
    fun aScannerOpenedAgainShowsTheSameLeaveAndAsksForNoOther() = runTestOnMain {
        val leaving = leavingDevice()
        val carry = LinkCarry().apply { open = true }
        val first = scanner(leaving, carry)
        first.scanned(accountCode())
        runCurrent()
        leaving.moves(AccountLeaving.WAITING)
        first.dismiss()
        first.close()
        runCurrent()

        val again = scanner(leaving, carry)
        assertIs<NewScanUi.Leaving>(again.ui.value)
        assertEquals(1, leaving.asked.size)

        leaving.ends(ClientError.NotAllowed(REASON_DELETION_EXPIRED))
        runCurrent()
        assertEquals(LinkProblem.Expired, assertIs<NewScanUi.Scanning>(again.ui.value).problem)
        assertEquals("", carry.code)
    }

    @Test
    fun aLeaveThatEndedWithTheScannerClosedIsSaidOnReturnAndNotStartedAgain() = runTestOnMain {
        val leaving = leavingDevice()
        val carry = LinkCarry()
        val first = scanner(leaving, carry)
        first.scanned(accountCode())
        runCurrent()
        first.close()
        leaving.ends(ClientError.InvalidCode(REASON_PROVISION_WITHDRAWN))
        runCurrent()

        val again = scanner(leaving, carry)
        assertEquals(NewScanUi.Scanning(problem = LinkProblem.Refused), again.ui.value)
        assertEquals(1, leaving.asked.size)
        assertEquals(NewScanUi.Scanning(), scanner(leaving, carry).ui.value)
    }

    @Test
    fun aLeaveCancelledWithTheScannerClosedIsNotStartedByOpeningIt() = runTestOnMain {
        val leaving = leavingDevice()
        val carry = LinkCarry()
        val first = scanner(leaving, carry)
        first.scanned(accountCode())
        runCurrent()
        first.close()
        leaving.cancelAccountDeletion()
        runCurrent()

        assertEquals(NewScanUi.Scanning(), scanner(leaving, carry).ui.value)
        assertEquals(1, leaving.asked.size)
    }

    @Test
    fun aLeaveThatEndsWithTheScannerClosedOpensTheLinkAndKeepsTheCode() = runTestOnMain {
        val leaving = leavingDevice()
        val carry = LinkCarry()
        val first = scanner(leaving, carry)
        val code = accountCode()
        first.scanned(code)
        runCurrent()
        first.close()
        carry.open = false

        leaving.deletes()
        runCurrent()

        assertTrue(carry.open)
        assertEquals(code, carry.code)
        assertNull(carry.leave)
    }

    @Test
    fun theOwnCodeAndACodeDuringAnotherDeletionSayWhy() = runTestOnMain {
        val leaving = leavingDevice()
        val scans = scanner(leaving, LinkCarry().apply { open = true })
        scans.scanned(accountCode())
        runCurrent()
        leaving.ends(ClientError.Failed("account_exists"))
        runCurrent()
        assertEquals(LinkProblem.OwnCode, assertIs<NewScanUi.Scanning>(scans.ui.value).problem)

        leaving.moves(AccountLeaving.WAITING)
        scans.paste(accountCode())
        runCurrent()
        assertEquals(LinkProblem.DeletionWaiting, assertIs<NewScanUi.Scanning>(scans.ui.value).problem)
        assertEquals(AccountLeaving.WAITING, leaving.model.value.accountLeaving)
        assertFalse(leaving.model.value.config.linking)
    }

    @Test
    fun aLeaveThatFailedIsNotLinkingAndTheNextOneIs() = runTestOnMain {
        var offline = true
        val alone = aloneDevice { if (offline) throw ClientError.Offline }

        assertFailsWith<ClientError.Offline> { alone.leaveForLinking(logWarn = noLog) }
        assertFalse(account.model.value.config.linking)
        offline = false
        alone.leaveForLinking(logWarn = noLog)

        assertTrue(account.model.value.config.linking)
    }

    @Test
    fun aPastedCodeRefusedOnASharedAccountLeavesALogLineWithItsReason() = runTestOnMain {
        val logged = mutableListOf<Pair<String, List<Pair<String, Any?>>>>()
        val joins = closing(NewScanState(SampleAgent(DemoClock()), logWarn = { event, fields, _ -> logged += event to fields.toList() }))
        runCurrent()

        joins.paste(accountCode())

        assertEquals(listOf("link_leave_refused" to listOf<Pair<String, Any?>>("reason" to REASON_ACCOUNT_SHARED)), logged)
    }

    @Test
    fun theCameraTakesTheNextCodeAfterAProblem() = runTestOnMain {
        val scans = scans()
        scans.scanned(accountCode())
        assertEquals(LinkProblem.CodeForNewDevice, assertIs<AccountScanUi.Scanning>(scans.ui.value).problem)
        val code = newDeviceCode()
        scans.scanned(code)
        assertEquals(AccountScanUi.Confirm(code), scans.ui.value)

        val joins = joins(fresh)
        joins.scanned(newDeviceCode())
        assertEquals(LinkProblem.CodeFromNewDevice, assertIs<NewScanUi.Scanning>(joins.ui.value).problem)
        joins.scanned(accountCode())
        advanceUntilIdle()
        assertEquals(NewScanUi.Done, joins.ui.value)
    }

    @Test
    fun anAccountsCodeThatStartsTheAppAsksOnceTheRoomsAreRead() = runTestOnMain {
        var deleted = 0
        val alone = aloneDevice { deleted++ }
        val read = alone.model.value
        alone.model.value = read.copy(rooms = emptyList(), roomsLoaded = false)
        val code = accountCode()

        val joins = closing(NewScanState(alone, code, logWarn = noLog))
        runCurrent()
        assertEquals(0, deleted, "the account was deleted with its rooms unread")
        assertEquals(NewScanUi.Scanning(ignored = code), joins.ui.value)

        alone.model.value = read
        runCurrent()
        assertEquals(read.rooms.map { it.name }, assertIs<NewScanUi.AskLeave>(joins.ui.value).rooms)
        assertEquals(0, deleted)
    }

    @Test
    fun cancellingTheLeaveKeepsTheRoomsAndDeletesNothing() = runTestOnMain {
        var deleted = 0
        val alone = aloneDevice { deleted++ }
        val rooms = alone.model.value.rooms
        val code = accountCode()
        val joins = joins(alone)
        joins.scanned(code)
        assertEquals(rooms.map { it.name }, assertIs<NewScanUi.AskLeave>(joins.ui.value).rooms)

        joins.cancelLeave()
        joins.scanned(code)
        advanceUntilIdle()

        assertEquals(NewScanUi.Scanning(ignored = code), joins.ui.value)
        assertEquals(rooms, alone.model.value.rooms)
        assertEquals(0, deleted)
    }

    @Test
    fun theScannedCodeSurvivesTheAgentReplacedByLeavingTheAccount() = runTestOnMain {
        val code = accountCode()
        val joinedByTheLeft = mutableListOf<String>()
        val joinedByTheNext = mutableListOf<String>()
        val left = object : Agent by account {
            override val model = MutableStateFlow(account.model.value.let { m -> m.copy(me = m.me?.let { it.copy(devices = it.devices.take(1)) }) })

            override suspend fun deleteAccountOnceOnline(code: String?) {
                model.value = model.value.copy(me = null, session = SessionState.Gone(GoneReason.AccountDeletedHere))
            }

            override fun joinByCode(code: String): Flow<String> = flow { joinedByTheLeft += code }
        }
        val next = object : Agent by fresh {
            override fun joinByCode(code: String): Flow<String> = flow {
                joinedByTheNext += code
                emit("check")
                awaitCancellation()
            }
        }
        val carry = LinkCarry()
        val leaving = closing(NewScanState(left, carry = carry, logWarn = noLog))
        leaving.scanned(code)
        leaving.leave()
        runCurrent()

        val arrived = closing(NewScanState(next, carry = carry, logWarn = noLog))
        runCurrent()

        assertEquals(emptyList(), joinedByTheLeft)
        assertEquals(listOf(code), joinedByTheNext)
        assertEquals(NewScanUi.Waiting("check"), arrived.ui.value)
    }

    private fun TestScope.appState(agent: Agent) = AppState(agent, "0.30.1", backgroundScope, onStartOver = {}).also { runCurrent() }

    @Test
    fun anAccountsCodeOpenedFromOutsideOnADeviceAloneInItsAccountJoins() = runTestOnMain {
        var deleted = 0
        val alone = aloneDevice { deleted++ }
        alone.model.value = alone.model.value.copy(rooms = emptyList())
        val state = appState(alone)

        state.open(IncomingLink.Device(accountCode()))
        val joins = closing(NewScanState(alone, carry = state.linkCarry, logWarn = noLog))
        runCurrent()

        assertTrue(state.linkShown)
        assertNull(state.incoming)
        assertIs<NewScanUi.Leaving>(joins.ui.value)
        assertEquals(1, deleted)
    }

    @Test
    fun anAccountsCodeFromOutsideAsksAboutAFriendsRoomAndCancelDeletesNothing() = runTestOnMain {
        var deleted = 0
        val alone = aloneDevice { deleted++ }
        val state = appState(alone)
        val code = accountCode()

        state.open(IncomingLink.Device(code))
        val joins = closing(NewScanState(alone, carry = state.linkCarry, logWarn = noLog))
        runCurrent()
        assertEquals(alone.model.value.rooms.map { it.name }, assertIs<NewScanUi.AskLeave>(joins.ui.value).rooms)
        joins.cancelLeave()
        advanceUntilIdle()

        assertEquals(NewScanUi.Scanning(ignored = code), joins.ui.value)
        assertEquals(0, deleted)
    }

    @Test
    fun theSameCodeOpenedTwiceWhileLinkingIsOpenAsksOnce() = runTestOnMain {
        val alone = aloneDevice {}
        val state = appState(alone)
        val joins = closing(NewScanState(alone, carry = state.linkCarry, logWarn = noLog))
        val code = accountCode()

        state.open(IncomingLink.Device(code))
        runCurrent()
        val asked = assertIs<NewScanUi.AskLeave>(joins.ui.value)
        state.open(IncomingLink.Device(code))
        runCurrent()

        assertEquals(asked, joins.ui.value)
        assertNull(state.incoming)
    }

    @Test
    fun aNewDevicesCodeFromOutsideOpensTheConfirmStepAndAddsNothingUntilLink() = runTestOnMain {
        val state = appState(account)
        val code = newDeviceCode()
        val before = devices()

        state.open(IncomingLink.Device(code))
        state.open(IncomingLink.Device(code))
        val scans = closing(AccountScanState(account, code))
        runCurrent()

        assertEquals(IncomingLink.Device(code), state.incoming)
        assertFalse(state.linkShown)
        assertEquals(AccountScanUi.Confirm(code), scans.ui.value)
        assertEquals(before, devices())
        scans.link()
        advanceUntilIdle()
        assertEquals(before + 1, devices())
    }

    @Test
    fun aNewDevicesCodeFromOutsideOnADeviceWithoutAnAccountSaysWhy() = runTestOnMain {
        val state = appState(fresh)

        state.open(IncomingLink.Device(newDeviceCode()))
        val joins = closing(NewScanState(fresh, carry = state.linkCarry, logWarn = noLog))
        runCurrent()

        assertEquals(LinkProblem.CodeFromNewDevice, assertIs<NewScanUi.Scanning>(joins.ui.value).problem)
    }

    @Test
    fun aPastedDeviceCodeOpensItsStepAndAPastedInviteStillOpensTheInvite() = runTestOnMain {
        val state = appState(account)
        val invites = mutableListOf<String>()
        val invite = "https://fresence.ug3n.com/join#AAAA"
        val code = newDeviceCode()

        state.pasted(invite) { invites += it }
        state.pasted(code) { invites += it }

        assertEquals(listOf(invite), invites)
        assertEquals(IncomingLink.Device(code), state.incoming)
    }

    @Test
    fun aCodeScannedBeforeTheAccountExistsStopsTheFirstLaunchFromMakingOne() = runTestOnMain {
        val joins = joins(fresh)

        joins.scanned(accountCode())
        runCurrent()

        assertTrue(fresh.model.value.config.linking)
    }

    @Test
    fun aBadCodeDeletesNothingOfTheDeviceAlone() = runTestOnMain {
        var deleted = 0
        val joins = joins(aloneDevice { deleted++ })

        joins.scanned("https://example.com/menu")

        assertEquals(LinkProblem.InvalidCode, assertIs<NewScanUi.Scanning>(joins.ui.value).problem)
        assertEquals(0, deleted)

        joins.scanned(accountCode())
        assertIs<NewScanUi.AskLeave>(joins.ui.value)
        joins.cancelLeave()
        runCurrent()
        assertIs<NewScanUi.Scanning>(joins.ui.value)
        assertEquals(0, deleted)
    }

    @Test
    fun aRefusalOrAnExpiryOfTheJoinIsSaidAndTheCameraGoesOn() = runTestOnMain {
        val code = accountCode()
        listOf(REASON_PROVISION_WITHDRAWN to LinkProblem.Refused, REASON_PROVISION_EXPIRED to LinkProblem.Expired).forEach { (reason, problem) ->
            val joins = joins(failing(reason))

            joins.scanned(code)
            runCurrent()

            assertEquals(NewScanUi.Scanning(code, problem), joins.ui.value)
        }
    }

    @Test
    fun leavingBeforeLinkWithdrawsTheJoinRequest() = runTestOnMain {
        var asking = 0
        val waiting = object : Agent by fresh {
            override fun joinByCode(code: String): Flow<String> = flow {
                asking++
                try {
                    emit("check")
                    awaitCancellation()
                } finally {
                    asking--
                }
            }
        }
        val joins = joins(waiting)
        joins.scanned(accountCode())
        runCurrent()
        assertEquals(NewScanUi.Waiting("check"), joins.ui.value)

        joins.dismiss()
        runCurrent()

        assertEquals(0, asking)
        assertEquals(NewScanUi.Scanning(), joins.ui.value)
    }

    @Test
    fun theCodeANewDeviceShowsIsAcceptedByTheAccount() = runTestOnMain {
        val shows = closing(NewShowState(fresh)).also { runCurrent() }
        val code = assertIs<NewShowUi.Showing>(shows.ui.value).code
        val before = devices()
        val scans = scans()

        scans.paste("  $code\n")
        assertEquals(AccountScanUi.Confirm(code), scans.ui.value)
        scans.link()
        runCurrent()

        assertEquals(before + 1, devices())
    }

    @Test
    fun leavingTheNewDevicesCodeEndsItsPairingAndOnlyOneRunsAtATime() = runTestOnMain {
        var pairing = 0
        val waiting = object : Agent by fresh {
            override fun newDeviceCode(): Flow<String> = flow {
                pairing++
                try {
                    emit("code")
                    awaitCancellation()
                } finally {
                    pairing--
                }
            }
        }
        val shows = closing(NewShowState(waiting)).also { runCurrent() }
        shows.show()
        shows.retry()
        runCurrent()
        assertEquals(1, pairing)

        shows.dismiss()
        runCurrent()
        assertEquals(0, pairing)

        shows.show()
        runCurrent()
        assertEquals(1, pairing)
    }

    @Test
    fun theCodeIsAskedForOnlyOnceTheAccountBeingLeftIsGone() = runTestOnMain {
        var asked = 0
        val leaving = object : Agent by fresh {
            override val model = MutableStateFlow(fresh.model.value.copy(me = account.model.value.me))

            override fun newDeviceCode(): Flow<String> = flow {
                asked++
                emit("code")
                awaitCancellation()
            }
        }
        val shows = closing(NewShowState(leaving)).also { runCurrent() }
        assertEquals(NewShowUi.Making, shows.ui.value)
        assertEquals(0, asked)

        leaving.model.value = fresh.model.value
        runCurrent()

        assertEquals(NewShowUi.Showing("code"), shows.ui.value)
        assertEquals(1, asked)
    }

    @Test
    fun aNewDeviceOfflineSaysSoAndMakesACodeOnRetry() = runTestOnMain {
        var asked = 0
        val flaky = object : Agent by fresh {
            override fun newDeviceCode(): Flow<String> = flow {
                if (asked++ == 0) throw ClientError.Offline
                emit("code")
                awaitCancellation()
            }
        }
        val shows = closing(NewShowState(flaky)).also { runCurrent() }
        assertEquals(NewShowUi.Stopped(LinkProblem.Offline), shows.ui.value)

        shows.retry()
        runCurrent()

        assertEquals(NewShowUi.Showing("code"), shows.ui.value)
    }

    @Test
    fun anAddThatFailedOfflineSucceedsWhenLinkIsPressedAgain() = runTestOnMain {
        var adds = 0
        val flaky = object : Agent by account {
            override suspend fun addDevice(code: String) {
                if (adds++ == 0) throw ClientError.Offline
                account.addDevice(code)
            }
        }
        val before = devices()
        val scans = scans(flaky)
        scans.scanned(newDeviceCode())
        scans.link()
        runCurrent()
        assertEquals(before, devices())

        scans.link()
        runCurrent()

        assertEquals(AccountScanUi.Done, scans.ui.value)
        assertEquals(before + 1, devices())
    }

    @Test
    fun anExhaustedCodeIsSaidAsUsedAndAnotherLimitAsItself() = runTestOnMain {
        var limit = ClientError.Limit("provision_quota", null)
        val full = object : Agent by account {
            override suspend fun addDevice(code: String) = throw limit
        }
        val code = newDeviceCode()
        val scans = scans(full)
        scans.scanned(code)

        scans.link()
        runCurrent()
        assertEquals(AccountScanUi.Confirm(code, problem = LinkProblem.CodeUsed), scans.ui.value)

        limit = ClientError.Limit("device_quota", null)
        scans.link()
        runCurrent()
        assertEquals(AccountScanUi.Confirm(code, problem = LinkProblem.Limited(limit)), scans.ui.value)
    }

    @Test
    fun aBlankTextOrOneThatIsNotACodeAddsNothingToTheAccount() = runTestOnMain {
        val before = devices()
        val scans = scans()

        scans.paste("   ")
        assertEquals(AccountScanUi.Scanning(), scans.ui.value)

        scans.paste("not-a-code")
        scans.link()
        runCurrent()

        assertEquals(AccountScanUi.Scanning("not-a-code", LinkProblem.InvalidCode), scans.ui.value)
        assertEquals(before, devices())
    }

    @Test
    fun bothDevicesShowTheSamePicturesAndAnotherCodeShowsOthers() = runTestOnMain {
        val link = newDeviceCode()
        val swapped = link.dropLast(1) + if (link.last() == 'A') 'B' else 'A'

        assertEquals(4, linkPictures(link).size)
        assertEquals(linkPictures(link), linkPictures("fresence://link#" + link.substringAfter('#')))
        assertEquals(linkPictures(link), linkPictures("  $link\n"))
        assertNotEquals(linkPictures(link), linkPictures(swapped))
    }
}
