package app.fresence.ui.settings

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountCodeStep
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DevicePresenceView
import app.fresence.model.DeviceView
import app.fresence.model.ElementId
import app.fresence.model.REASON_PROVISION_WITHDRAWN
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.AccountShowUi
import app.fresence.ui.onboarding.LinkProblem
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import fresence.content.v1.DeviceKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

class DevicesStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val phone = Sample.phone

    private fun TestScope.state(of: Agent = agent) = closing(DevicesState(of)).also { runCurrent() }

    private fun names() = agent.model.value.me!!.devices.map { it.name.value }

    @Test
    fun thisDeviceComesFirstAndTheOthersFollow() = runTestOnMain {
        val rows = state().ui.view.rows

        assertEquals(listOf("Work PC", "Pixel"), rows.map { it.name })
        assertTrue(rows[0].isThis)
        assertEquals(DevicePresence.Online, rows[1].presence)
    }

    @Test
    fun anIdleRunningDeviceIsNotShownAsLastSeen() = runTestOnMain {
        agent.advance(2.hours)

        assertEquals(DevicePresence.Online, state().ui.view.rows[1].presence)
    }

    private fun TestScope.phoneShownWhenTold(told: Map<DeviceId, DevicePresenceView>): DevicePresence {
        val sample = sampleModel(clock.now())
        return state(SampleAgent(clock, sample.copy(me = sample.me!!.copy(presence = told)))).ui.view.rows[1].presence
    }

    @Test
    fun aDeviceWithoutAStreamShowsWhenItWasLastSeen() = runTestOnMain {
        val seenAt = clock.now() - 3.hours

        assertEquals(DevicePresence.LastSeen(seenAt), phoneShownWhenTold(mapOf(phone to DevicePresenceView(online = false, lastSeen = seenAt))))
    }

    @Test
    fun aDeviceTheServerSaidNothingAboutIsNotDatedByItsCard() = runTestOnMain {
        assertEquals(DevicePresence.Unknown, phoneShownWhenTold(emptyMap()))
    }

    @Test
    fun aRowCarriesTheBatteryItsDeviceReports() = runTestOnMain {
        val reported = agent.model.value.cards.values.firstNotNullOf { it[Sample.me]?.elements?.get(phone)?.get(ElementId("battery"))?.battery }

        val rows = state().ui.view.rows

        assertEquals(DeviceBattery(reported.level, reported.charging), rows[1].battery)
        assertNull(rows[0].battery)
    }

    @Test
    fun aRowOpensTheDeviceAndItsFeedsOnTheCards() = runTestOnMain {
        val state = state()

        state.open(phone)

        assertEquals("Pixel", state.ui.sheetRow?.name)
        val feed = assertNotNull(state.ui.sheetFeed)
        assertTrue("battery" in feed.elements)
        assertTrue(feed.elements.none { it.startsWith("photo:") })
        assertTrue(feed.allRooms)
    }

    @Test
    fun renamingADeviceChangesItsNameInTheAccount() = runTestOnMain {
        val state = state()

        state.open(phone)
        state.startRename()
        state.rename(" Pixel 8 ")
        runCurrent()

        assertEquals(listOf("Work PC", "Pixel 8"), names())
        assertEquals("Pixel 8", state.ui.sheetRow?.name)
        assertFalse(state.ui.renaming)
    }

    @Test
    fun removingAnotherDeviceSignsItOutAndClosesTheSheet() = runTestOnMain {
        val state = state()

        state.open(phone)
        state.askRemove()
        state.remove()
        runCurrent()

        assertEquals(listOf("Work PC"), names())
        assertNull(state.ui.sheet)
    }

    @Test
    fun aDeviceStaysUntilTheRemovalIsConfirmed() = runTestOnMain {
        val state = state()

        state.open(phone)
        state.remove()
        runCurrent()
        assertEquals(2, names().size)

        state.askRemove()
        runCurrent()
        assertTrue(state.ui.removing)
        assertEquals(2, names().size)

        state.cancelRemove()
        state.remove()
        runCurrent()
        assertFalse(state.ui.removing)
        assertEquals(2, names().size)

        state.askRemove()
        state.remove()
        state.remove()
        runCurrent()
        assertEquals(listOf("Work PC"), names())
        assertNull(state.ui.sheet)
    }

    @Test
    fun deviceRevokeOfflineOffersNoRetryAndGoesOnceConfirmedAgain() = runTestOnMain {
        var revokes = 0
        val flaky = object : Agent by agent {
            override suspend fun revokeDevice(device: DeviceId) {
                if (revokes++ == 0) throw ClientError.Offline
                agent.revokeDevice(device)
            }
        }
        val state = state(flaky)

        state.open(phone)
        state.askRemove()
        state.remove()
        runCurrent()

        val failed = assertNotNull(state.ui.failure(phone, DeviceAct.REMOVE))
        assertEquals(ClientError.Offline, failed.error)
        assertEquals(2, names().size)
        assertNull(failed.retry)
        state.open(phone)
        state.askRemove()
        state.remove()
        runCurrent()
        assertEquals(listOf("Work PC"), names())
        assertEquals(emptyMap(), state.ui.failed)
    }

    private class SlowReconnect(private val agent: Agent) : Agent by agent {
        val asked = mutableListOf<DeviceId>()
        var answer = CompletableDeferred<Unit>()

        override suspend fun reconnectDevice(device: DeviceId) {
            asked += device
            answer.await()
            agent.reconnectDevice(device)
        }
    }

    @Test
    fun aSecondTapWhileADeviceReconnectsDoesNotStartAnother() = runTestOnMain {
        val slow = SlowReconnect(agent)
        val state = state(slow)

        state.open(phone)
        state.reconnect()
        state.reconnect()
        runCurrent()
        state.reconnect()
        runCurrent()

        assertEquals(listOf(phone), slow.asked)
        assertEquals(Reconnect.RUNNING, state.ui.reconnects[phone])
        slow.answer.complete(Unit)
        runCurrent()
        assertEquals(Reconnect.DONE, state.ui.reconnects[phone])
        state.closeSheet()
        assertNull(state.ui.reconnects[phone])
    }

    @Test
    fun aReconnectThatEndsAfterTheSheetClosedStillShowsItsResultOnTheNextOpen() = runTestOnMain {
        val slow = SlowReconnect(agent)
        val state = state(slow)

        state.open(phone)
        state.reconnect()
        runCurrent()
        state.closeSheet()
        state.leave()
        assertEquals(Reconnect.RUNNING, state.ui.reconnects[phone])
        slow.answer.complete(Unit)
        runCurrent()

        state.open(phone)
        assertEquals(Reconnect.DONE, state.ui.reconnects[phone])
    }

    @Test
    fun aReconnectOfflineSaysItDidNotHappenAndRetries() = runTestOnMain {
        val slow = SlowReconnect(agent)
        val state = state(slow)
        slow.answer.completeExceptionally(ClientError.Offline)

        state.open(phone)
        state.reconnect()
        runCurrent()

        val failed = assertNotNull(state.ui.failure(phone, DeviceAct.RECONNECT))
        assertNull(state.ui.reconnects[phone])
        slow.answer = CompletableDeferred(Unit)
        failed.retry!!()
        runCurrent()
        assertEquals(Reconnect.DONE, state.ui.reconnects[phone])
        assertEquals(emptyMap(), state.ui.failed)
        assertEquals(listOf(phone, phone), slow.asked)
    }

    @Test
    fun thisDeviceCannotBeReconnected() = runTestOnMain {
        val state = state()

        state.open(Sample.desktop)
        state.reconnect()
        runCurrent()

        assertEquals(emptyMap(), state.ui.reconnects)
        assertEquals(emptyMap(), state.ui.failed)
    }

    @Test
    fun thisDeviceCannotBeRemoved() = runTestOnMain {
        val state = state()

        state.open(Sample.desktop)
        state.askRemove()
        state.remove()
        runCurrent()

        assertEquals(2, names().size)
        assertTrue(state.ui.sheetRow!!.isThis)
    }

    private fun device(id: DeviceId, name: String) = DeviceView(id, DeviceName(name), DeviceKind.DEVICE_KIND_LAPTOP)

    private fun linked(vararg devices: DeviceView): SampleAgent {
        val sample = sampleModel(clock.now())
        return SampleAgent(clock, sample.copy(me = sample.me!!.copy(devices = devices.toList())))
    }

    private fun DevicesState.shown() = ui.view.rows.map { it.name to it.number }

    @Test
    fun computersWithOneNameAreNumberedInTheOrderTheyWereLinked() = runTestOnMain {
        val agent = linked(
            device(DeviceId("a".encodeUtf8()), "laptop"),
            device(Sample.desktop, "laptop"),
            device(DeviceId("c".encodeUtf8()), "laptop 2"),
            device(DeviceId("d".encodeUtf8()), "laptop"),
            device(phone, "Pixel"),
        )

        val expected = listOf("laptop" to 3, "laptop" to null, "laptop 2" to null, "laptop" to 4, "Pixel" to null)
        assertEquals(expected, state(agent).shown())
    }

    @Test
    fun theRemoveDialogKeepsTheNumberOfTheDeviceItWasOpenedFor() = runTestOnMain {
        val first = DeviceId("a".encodeUtf8())
        val agent = linked(device(first, "laptop"), device(Sample.desktop, "Work PC"), device(phone, "laptop"))
        val state = state(agent)
        state.open(phone)
        state.askRemove()

        agent.revokeDevice(first)
        runCurrent()

        assertNull(state.ui.sheetRow?.number)
        assertEquals(2, (state.ui.sheet as DeviceSheet.Removing).row.number)
    }

    @Test
    fun anUnknownDeviceDoesNotOpen() = runTestOnMain {
        val state = state()

        state.open(Sample.theoPc)

        assertNull(state.ui.sheet)
    }

    private fun DevicesState.shownCode() = assertIs<LinkLayer.Show>(linking).state

    private fun accountCodes(codes: (Int) -> Flow<AccountCodeStep>) = object : Agent by agent {
        var asked = 0

        override fun accountCode(): Flow<AccountCodeStep> = codes(++asked)
    }

    @Test
    fun linkingByAShownCodeListsTheNewDevice() = runTestOnMain {
        val state = state()
        val before = names().size

        state.startLinking(camera = false)
        runCurrent()
        state.shownCode().link()
        runCurrent()

        assertEquals(AccountShowUi.Done, state.shownCode().ui.value)
        assertEquals(before + 1, state.ui.view.rows.size)
        state.leaveShownCode()
        assertNull(state.linking)
    }

    @Test
    fun closingTheLinkDialogWithdrawsTheShownCode() = runTestOnMain {
        var waiting = 0
        val state = state(
            accountCodes {
                flow {
                    waiting++
                    try {
                        emit(AccountCodeStep.Code("code"))
                        awaitCancellation()
                    } finally {
                        waiting--
                    }
                }
            },
        )
        state.startLinking(camera = false)
        runCurrent()
        assertEquals(1, waiting)

        state.stopLinking()
        runCurrent()

        assertEquals(0, waiting)
    }

    @Test
    fun aSecondOpeningStartsFromANewCodeNotFromDone() = runTestOnMain {
        val state = state(
            accountCodes { opening ->
                flow {
                    if (opening > 1) {
                        emit(AccountCodeStep.Code("second"))
                        awaitCancellation()
                    }
                }
            },
        )
        state.startLinking(camera = false)
        runCurrent()
        assertEquals(AccountShowUi.Done, state.shownCode().ui.value)

        state.stopLinking()
        state.startLinking(camera = false)
        runCurrent()

        assertEquals(AccountShowUi.Showing("second"), state.shownCode().ui.value)
    }

    @Test
    fun aRefusalOnTheOtherDeviceIsSaidAndANewCodeCanBeAsked() = runTestOnMain {
        val state = state(
            accountCodes { asked ->
                flow {
                    if (asked == 1) throw ClientError.InvalidCode(REASON_PROVISION_WITHDRAWN)
                    emit(AccountCodeStep.Code("again"))
                    awaitCancellation()
                }
            },
        )
        state.startLinking(camera = false)
        runCurrent()
        assertEquals(AccountShowUi.Stopped(LinkProblem.Refused), state.shownCode().ui.value)

        state.shownCode().retry()
        runCurrent()

        assertEquals(AccountShowUi.Showing("again"), state.shownCode().ui.value)
    }

    @Test
    fun goingBackFromAPhonesShownCodeReturnsToTheCamera() = runTestOnMain {
        val state = state()
        state.startLinking(camera = true)
        state.linkTheOtherWay()
        runCurrent()

        state.leaveShownCode()

        assertIs<LinkLayer.Scan>(state.linking)
    }

    @Test
    fun onlyADeviceAloneInItsAccountIsAloneThere() = runTestOnMain {
        val sample = sampleModel(clock.now())
        val me = sample.me!!
        val solo = SampleAgent(clock, sample.copy(me = me.copy(devices = me.devices.filter { it.id == me.device })))

        assertTrue(state(solo).ui.alone)
        assertFalse(state().ui.alone)
    }
}
