package app.fresence.ui.security

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SecurityStateTest : MainClockTest() {
    private val agent = SampleAgent(DemoClock())

    private fun TestScope.state() = closing(SecurityState(agent)).also { runCurrent() }

    @Test
    fun theCardIsThisDeviceWithWhatFriendsSee() = runTestOnMain {
        val card = assertNotNull(state().card.value)

        assertEquals(agent.model.value.me!!.device.bytes.hex(), card.deviceId)
        assertEquals(Sample.ME_NAME, card.accountName)
        assertEquals("Work PC", card.deviceName)
        assertTrue(card.online)
    }

    @Test
    fun renamingTheAccountChangesTheCard() = runTestOnMain {
        val state = state()

        agent.editAccount(null) { it.copy(main_card = it.main_card?.copy(name = "Nika B")) }
        runCurrent()

        assertEquals("Nika B", state.card.value?.accountName)
    }
}
