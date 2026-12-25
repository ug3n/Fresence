package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.ClientError
import app.fresence.model.SessionState
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class IdentityUpgradeScenarioTest {
    @Test
    fun aClientBelowTheMinimumIsToldToUpgradeAndStopsCalling() = scenario {
        val device = harness.device("phone")

        val error = assertFailsWith<ClientError.UpgradeRequired> { device.createAccount("Ann") }

        assertEquals("99.0.0", error.minVersion)
        assertEquals(SessionState.UpgradeRequired("99.0.0"), device.awaitModel { it.session is SessionState.UpgradeRequired }.session)
        assertEquals(error, assertFailsWith<ClientError.UpgradeRequired> { device.createAccount("Ann") })
    }

    @Test
    fun aClientAtTheMinimumGetsThrough() = scenario {
        val device = harness.device("phone", version = "99.0.0")

        device.createAccount("Ann")

        assertEquals(SessionState.Online, device.awaitModel { it.me != null && it.session == SessionState.Online }.session)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(mapOf("FRESENCE_MIN_CLIENT" to "desktop-linux=99.0.0"))
    }
}
