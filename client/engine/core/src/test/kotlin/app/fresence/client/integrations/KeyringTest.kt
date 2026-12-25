package app.fresence.client.integrations

import app.fresence.client.testEnv
import app.fresence.model.AccountContent
import app.fresence.model.IQAIR
import fresence.content.v1.IntegrationKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val OWN = "own-key"

private class Provider(private val answers: Map<String, KeyAnswer<String>>) {
    val used = mutableListOf<String>()

    suspend fun call(key: String): KeyAnswer<String> {
        used += key
        return answers[key] ?: KeyAnswer.Ok("air:$key")
    }
}

private fun TestScope.keyringOf(content: AccountContent): Pair<Keyring, MutableStateFlow<AccountContent>> {
    val state = MutableStateFlow(content)
    return Keyring(testEnv(), { state.value }, { if (it == IQAIR) 5 else null }) to state
}

private val withOwnKey = AccountContent(keys = listOf(IntegrationKey(provider = IQAIR, key = OWN)))

class KeyringTest {
    @Test
    fun usesTheOwnKeyWhileItWorks() = runTest {
        val (keyring, _) = keyringOf(withOwnKey)
        val provider = Provider(emptyMap())

        repeat(3) { assertEquals("air:$OWN", keyring.call(IQAIR) { provider.call(it) }) }

        assertEquals(List(3) { OWN }, provider.used)
    }

    @Test
    fun aRateLimitedKeyIsNotAskedAgainWhileItBacksOff() = runTest {
        val (keyring, _) = keyringOf(withOwnKey)
        val provider = Provider(mapOf(OWN to KeyAnswer.RateLimited))

        assertNull(keyring.call(IQAIR) { provider.call(it) })
        assertNull(keyring.call(IQAIR) { provider.call(it) })

        assertEquals(listOf(OWN), provider.used)
    }

    @Test
    fun aRejectedKeyIsAskedAgainAfterAnHour() = runTest {
        val (keyring, _) = keyringOf(withOwnKey)
        val provider = Provider(mapOf(OWN to KeyAnswer.Rejected))

        assertNull(keyring.call(IQAIR) { provider.call(it) })
        advanceTimeBy(30.minutes)
        assertNull(keyring.call(IQAIR) { provider.call(it) })
        assertEquals(listOf(OWN), provider.used)

        advanceTimeBy(31.minutes)
        keyring.call(IQAIR) { provider.call(it) }
        assertEquals(listOf(OWN, OWN), provider.used)
    }

    @Test
    fun theWaitAfterARateLimitAnswerGrowsAndAnAnswerResetsIt() = runTest {
        val (keyring, _) = keyringOf(withOwnKey)
        val answers = ArrayDeque<KeyAnswer<String>>(listOf(KeyAnswer.RateLimited, KeyAnswer.RateLimited, KeyAnswer.RateLimited))
        val calledAt = mutableListOf<Long>()
        suspend fun ask(): String? = keyring.call(IQAIR) {
            calledAt += testScheduler.currentTime
            answers.removeFirstOrNull() ?: KeyAnswer.Ok("air")
        }

        assertNull(ask())
        advanceTimeBy(59.seconds)
        assertNull(ask())
        advanceTimeBy(1.seconds)
        assertNull(ask())
        advanceTimeBy(1.minutes + 59.seconds)
        assertNull(ask())
        advanceTimeBy(1.seconds)
        assertNull(ask())
        advanceTimeBy(4.minutes)
        assertEquals("air", ask())

        assertEquals(listOf(0L, 60_000L, 180_000L, 420_000L), calledAt)
        answers.addFirst(KeyAnswer.RateLimited)
        assertNull(ask())
        advanceTimeBy(1.minutes)
        assertEquals("air", ask())
    }

    @Test
    fun aKeyIsCalledAtMostFiveTimesAMinute() = runTest {
        val (keyring, _) = keyringOf(withOwnKey)
        val provider = Provider(emptyMap())

        val results = List(7) { keyring.call(IQAIR) { provider.call(it) } }

        assertEquals(List(5) { "air:$OWN" } + listOf(null, null), results)
        assertEquals(List(5) { OWN }, provider.used)
        advanceTimeBy(1.minutes)
        assertEquals("air:$OWN", keyring.call(IQAIR) { provider.call(it) })
    }

    @Test
    fun aFailedCallDoesNotBlockTheKeyAndReturnsNull() = runTest {
        val (keyring, _) = keyringOf(withOwnKey)
        val provider = Provider(mapOf(OWN to KeyAnswer.Failed(java.io.IOException("offline"))))

        assertNull(keyring.call(IQAIR) { provider.call(it) })

        assertEquals(listOf(OWN), provider.used)
        assertTrue(keyring.has(IQAIR))
    }

    @Test
    fun hasFollowsTheAccountContent() = runTest {
        val (keyring, state) = keyringOf(AccountContent())
        val provider = Provider(emptyMap())

        assertFalse(keyring.has(IQAIR))
        assertNull(keyring.call(IQAIR) { provider.call(it) })
        assertTrue(provider.used.isEmpty())

        state.value = withOwnKey
        assertTrue(keyring.has(IQAIR))
        assertFalse(keyring.has("flights"))
        assertNull(keyring.call("flights") { provider.call(it) })

        state.value = AccountContent()
        assertFalse(keyring.has(IQAIR))
        assertNull(keyring.call(IQAIR) { provider.call(it) })
    }
}
