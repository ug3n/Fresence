package app.fresence.client.integrations

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.identity.IdentityState
import app.fresence.client.scenario
import app.fresence.model.AccountContent
import app.fresence.model.ClientError
import app.fresence.model.IQAIR
import app.fresence.model.IntegrationsState
import app.fresence.model.SessionState
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.ClassRule
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private val SLOW = 60.seconds
private const val ALICE_KEY = "alice-key"

private class FakeIqair {
    val checked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val valid = setOf(ALICE_KEY)

    val providers = mapOf(
        IQAIR to KeyProvider(
            { key ->
                checked += key
                if (key in valid) KeyAnswer.Ok(Unit) else KeyAnswer.Rejected
            },
            callsPerMinute = 5,
        ),
    )
}

private val iqair = FakeIqair()

private suspend fun NextHarness.person(name: String): TestDevice = device(name, keyProviders = iqair.providers).also { it.createAccount(name) }

private suspend fun NextHarness.second(first: TestDevice, name: String): TestDevice {
    val phone = device(name, keyProviders = iqair.providers)
    phone.joinAccountOf(first)
    phone.awaitModel(SLOW) { it.me?.devices?.size == 2 }
    return phone
}

private fun TestDevice.content(): AccountContent = (identity.state.value as IdentityState.Ready).content

private suspend fun TestDevice.awaitKeys(predicate: (IntegrationsState) -> Boolean): IntegrationsState = try {
    withTimeout(SLOW) { core.integrations.first(predicate) }
} catch (e: TimeoutCancellationException) {
    throw AssertionError("keys state ${core.integrations.value}, log ${log.events.toList()}", e)
}

private suspend fun TestDevice.used(provider: String = IQAIR): String? = core.integrationKeys.call(provider) { KeyAnswer.Ok(it) }

class IntegrationKeysScenarioTest {
    @Test
    fun aKeyAddedOnThePcIsUsableOnThePhone() = scenario(180.seconds) {
        val pc = harness.person("Alice")
        val phone = harness.second(pc, "phone")

        pc.core.addIntegrationKey(IQAIR, ALICE_KEY)

        assertEquals(ALICE_KEY, pc.used())
        phone.awaitKeys { it.own.any { key -> key.provider == IQAIR } }
        assertTrue(phone.core.integrationKeys.has(IQAIR))
        assertEquals(ALICE_KEY, phone.used())
    }

    @Test
    fun aClosedAccountGetsTheGoneErrorWhenAddingAKeyNotAGenericFailure() = scenario(120.seconds) {
        val alice = harness.person("Alice")

        alice.deleteAccount()
        alice.awaitModel(SLOW) { it.session is SessionState.Gone }

        assertFailsWith<ClientError.Gone> { alice.core.addIntegrationKey(IQAIR, ALICE_KEY) }
    }

    @Test
    fun aWrongKeyIsNotSavedAndTheProviderIsAskedOnce() = scenario(120.seconds) {
        val alice = harness.person("Alice")
        val before = iqair.checked.size

        val failure = assertFailsWith<ClientError.Failed> { alice.core.addIntegrationKey(IQAIR, "nonsense") }

        assertEquals("key_rejected", failure.reason)
        assertEquals(before + 1, iqair.checked.size)
        assertEquals(emptyList(), alice.content().keys)
        assertFalse(alice.core.integrationKeys.has(IQAIR))
        assertFailsWith<ClientError.Failed> { alice.core.addIntegrationKey("unknown", ALICE_KEY) }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
