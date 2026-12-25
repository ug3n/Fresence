package app.fresence.ui.onboarding

import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkDeviceStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val newDevice = OnboardingAgent(clock)
    private val phone = SampleAgent(clock)

    private fun TestScope.shown() = closing(LinkDeviceState(newDevice, LinkRole.NewDevice)).also { runCurrent() }

    private fun TestScope.entering() = closing(LinkDeviceState(phone, LinkRole.ExistingDevice))

    private fun devices() = phone.model.value.me?.devices.orEmpty().size

    @Test
    fun theNewDeviceShowsACodeTheExistingDeviceAccepts() = runTestOnMain {
        val shown = shown()
        val code = assertNotNull(shown.ui.value.code)
        assertFalse(shown.ui.value.linked)

        val entering = entering()
        val before = devices()
        entering.type(code)
        entering.add()
        runCurrent()

        assertTrue(entering.ui.value.added)
        assertEquals(before + 1, devices())
    }

    @Test
    fun leavingTheCodeScreenEndsItsPairingAndOnlyOneRunsAtATime() = runTestOnMain {
        var pairing = 0
        val waiting = object : Agent by newDevice {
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
        val shown = closing(LinkDeviceState(waiting, LinkRole.NewDevice)).also { runCurrent() }
        shown.show()
        shown.retry()
        runCurrent()
        assertEquals(1, pairing)

        shown.dismiss()
        runCurrent()
        assertEquals(0, pairing)

        shown.show()
        runCurrent()
        assertEquals(1, pairing)
    }

    @Test
    fun theNewDeviceShowsNoCodeAndIsNotLinkedUntilTheAccountsCardArrives() = runTestOnMain {
        val model = MutableStateFlow(newDevice.model.value)
        val adding = object : Agent by newDevice {
            override val model = model
        }
        val shown = closing(LinkDeviceState(adding, LinkRole.NewDevice)).also { runCurrent() }
        assertNotNull(shown.ui.value.code)

        val account = assertNotNull(phone.model.value.me)
        assertTrue(account.devices.size > 1)
        model.value = model.value.copy(me = account.copy(content = account.content.copy(main_card = null)))
        runCurrent()
        assertNull(shown.ui.value.code)
        assertFalse(shown.ui.value.linked)

        model.value = model.value.copy(me = account)
        runCurrent()
        assertTrue(shown.ui.value.linked)
    }

    @Test
    fun theAccountBeingLeftIsNotTakenForTheLinkedOne() = runTestOnMain {
        val leaving = closing(LinkDeviceState(phone, LinkRole.NewDevice))
        runCurrent()

        assertFalse(leaving.ui.value.linked)
        assertNull(leaving.ui.value.code)
        assertNull(leaving.ui.value.problem)
    }

    @Test
    fun theCodeOnScreenIsAskedForOnlyOnceTheOldAccountIsGoneAndLeavesWithEveryNewOne() = runTestOnMain {
        val without = newDevice.model.value
        val own = without.copy(me = phone.model.value.me)
        val model = MutableStateFlow(own)
        val leaving = object : Agent by newDevice {
            override val model = model
        }
        val link = closing(LinkDeviceState(leaving, LinkRole.NewDevice))
        repeat(2) {
            link.show()
            runCurrent()
            assertNull(link.ui.value.code)

            model.value = without
            runCurrent()
            assertNotNull(link.ui.value.code)

            link.dismiss()
            model.value = own
            runCurrent()
            assertNull(link.ui.value.code)
        }
    }

    @Test
    fun aDeviceLinkOpenedFromOutsideAddsTheDeviceOnlyAfterTheOwnerConfirms() = runTestOnMain {
        val link = assertNotNull(shown().ui.value.code)
        val before = devices()

        val opened = closing(LinkDeviceState(phone, LinkRole.ExistingDevice, link))
        runCurrent()
        assertEquals(before, devices())

        opened.add()
        runCurrent()

        assertTrue(opened.ui.value.added)
        assertEquals(before + 1, devices())
    }

    @Test
    fun bothDevicesShowTheSamePicturesAndAnotherCodeShowsOthers() = runTestOnMain {
        val link = assertNotNull(shown().ui.value.code)
        val swapped = link.dropLast(1) + if (link.last() == 'A') 'B' else 'A'

        assertEquals(4, linkPictures(link).size)
        assertEquals(linkPictures(link), linkPictures("fresence://link#" + link.substringAfter('#')))
        assertEquals(linkPictures(link), linkPictures("  $link\n"))
        assertNotEquals(linkPictures(link), linkPictures(swapped))
    }

    @Test
    fun aScannedCodeIsAddedAtOnce() = runTestOnMain {
        val code = assertNotNull(shown().ui.value.code)
        val entering = entering()
        val before = devices()

        entering.scanned("  $code\n")
        runCurrent()

        assertTrue(entering.ui.value.added)
        assertEquals(before + 1, devices())
    }

    @Test
    fun aCodeThatIsNotACodeIsRefusedAndNothingIsAdded() = runTestOnMain {
        val entering = entering()
        val before = devices()

        entering.type("not-a-code")
        entering.add()
        runCurrent()

        assertEquals(LinkProblem.InvalidCode, entering.ui.value.problem)
        assertFalse(entering.ui.value.added)
        assertEquals(before, devices())

        entering.type("not-a-code!")
        assertNull(entering.ui.value.problem)
    }

    @Test
    fun aCodeTheServerAnswersAsExhaustedIsReportedAsUsedNotAsAFailedLink() = runTestOnMain {
        val used = object : Agent by phone {
            override suspend fun addDevice(code: String) = throw ClientError.Limit("provision_quota", null)
        }
        val entering = closing(LinkDeviceState(used, LinkRole.ExistingDevice))

        entering.type(assertNotNull(shown().ui.value.code))
        entering.add()
        runCurrent()

        assertEquals(LinkProblem.CodeUsed, entering.ui.value.problem)
    }

    @Test
    fun anotherLimitIsNotReportedAsAUsedCode() = runTestOnMain {
        val limit = ClientError.Limit("device_quota", null)
        val full = object : Agent by phone {
            override suspend fun addDevice(code: String) = throw limit
        }
        val entering = closing(LinkDeviceState(full, LinkRole.ExistingDevice))

        entering.type(assertNotNull(shown().ui.value.code))
        entering.add()
        runCurrent()

        assertEquals(LinkProblem.Limited(limit), entering.ui.value.problem)
    }

    @Test
    fun deviceLinkOfflineKeepsTheInputAndRetries() = runTestOnMain {
        var codes = 0
        val flakyNew = object : Agent by newDevice {
            override fun newDeviceCode(): Flow<String> = flow {
                if (codes++ == 0) throw ClientError.Offline
                emitAll(newDevice.newDeviceCode())
            }
        }
        val shown = closing(LinkDeviceState(flakyNew, LinkRole.NewDevice)).also { runCurrent() }
        assertEquals(LinkProblem.Offline, shown.ui.value.problem)
        assertNull(shown.ui.value.code)
        shown.retry()
        runCurrent()
        val code = assertNotNull(shown.ui.value.code)
        assertNull(shown.ui.value.problem)

        var adds = 0
        val flakyPhone = object : Agent by phone {
            override suspend fun addDevice(code: String) {
                if (adds++ == 0) throw ClientError.Offline
                phone.addDevice(code)
            }
        }
        val entering = closing(LinkDeviceState(flakyPhone, LinkRole.ExistingDevice))
        val before = devices()
        entering.type(code)
        entering.add()
        runCurrent()

        assertEquals(LinkProblem.Offline, entering.ui.value.problem)
        assertEquals(code, entering.ui.value.input)
        assertTrue(entering.ui.value.canAdd)
        assertEquals(before, devices())
        entering.add()
        runCurrent()
        assertTrue(entering.ui.value.added)
        assertEquals(before + 1, devices())
    }

    @Test
    fun aBlankFieldCannotBeSubmitted() = runTestOnMain {
        val entering = entering()
        entering.type("   ")

        assertFalse(entering.ui.value.canAdd)
        entering.add()
        runCurrent()

        assertFalse(entering.ui.value.added)
        assertNull(entering.ui.value.problem)
    }
}
