package app.fresence.ui.settings

import app.fresence.demo.DemoClock
import app.fresence.demo.SAMPLE_REJECTED_KEY
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.IQAIR
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IntegrationKeysStateTest : MainClockTest() {
    private val agent = SampleAgent(DemoClock())

    private fun TestScope.state(on: Agent = agent) = closing(IntegrationKeysState(on)).also { runCurrent() }

    private fun TestScope.act(state: IntegrationKeysState, block: IntegrationKeysState.() -> Unit) {
        state.block()
        runCurrent()
    }

    private fun IntegrationKeysState.iqair() = ui.view.providers.single { it.provider == IQAIR }

    private val key = "iqair-secret-key-12345"

    @Test
    fun anOwnKeyShowsItsTail() = runTestOnMain {
        val row = state().iqair()

        assertEquals("x7Qa", row.tail)
    }

    @Test
    fun aRejectedKeyIsNotSavedAndTheEntryStaysOpenWithTheReason() = runTestOnMain {
        val state = state()
        act(state) {
            askRemove(IQAIR)
            confirmRemove()
        }
        assertFalse(state.iqair().connected)

        act(state) {
            connect(IQAIR)
            typed(SAMPLE_REJECTED_KEY)
            save()
        }

        assertEquals(KeyProblem.Rejected, state.ui.entry?.problem)
        assertFalse(state.ui.entry!!.checking)
        assertFalse(state.iqair().connected)
    }

    @Test
    fun aCheckedKeyIsSavedAndTheEntryCloses() = runTestOnMain {
        val state = state()
        act(state) {
            askRemove(IQAIR)
            confirmRemove()
        }

        act(state) {
            connect(IQAIR)
            typed(key)
            save()
        }

        assertNull(state.ui.entry)
        assertEquals(key.takeLast(4), state.iqair().tail)
    }

    @Test
    fun anEmptyEntryIsRefusedWithoutAskingTheProvider() = runTestOnMain {
        var asked = false
        val recording = object : Agent by agent {
            override suspend fun addIntegrationKey(provider: String, key: String) {
                asked = true
            }
        }
        val state = state(recording)

        act(state) {
            connect(IQAIR)
            save()
        }

        assertFalse(asked)
        assertEquals(KeyProblem.Invalid, state.ui.entry?.problem)
    }

    @Test
    fun aPastedKeyIsCheckedAndSavedWithoutAnotherTap() = runTestOnMain {
        var saved: String? = null
        val recording = object : Agent by agent {
            override suspend fun addIntegrationKey(provider: String, key: String) {
                saved = key
            }
        }
        val state = state(recording)

        act(state) {
            connect(IQAIR)
            pasted("ab cd\n")
        }

        assertEquals("abcd", saved)
        assertNull(state.ui.entry)
    }

    @Test
    fun typingClearsTheProblemAndDropsWhitespace() = runTestOnMain {
        val state = state()
        act(state) {
            connect(IQAIR)
            typed(SAMPLE_REJECTED_KEY)
            save()
        }

        act(state) { typed("ab cd\n") }

        assertEquals("abcd", state.ui.entry?.text)
        assertNull(state.ui.entry?.problem)
    }

    @Test
    fun aFailureThatIsNotAboutTheKeyStaysInTheKeyDialog() = runTestOnMain {
        val offline = object : Agent by agent {
            override suspend fun addIntegrationKey(provider: String, key: String) = throw ClientError.Offline
        }
        val state = state(offline)

        act(state) {
            connect(IQAIR)
            typed(key)
            save()
        }

        assertEquals(ClientError.Offline, state.ui.entry?.failure)
        assertEquals(emptyMap(), state.ui.failed)
        assertNull(state.ui.entry?.problem)
        assertFalse(state.ui.entry!!.checking)
    }

    @Test
    fun integrationKeyOfflineKeepsTheInputAndRetries() = runTestOnMain {
        var saves = 0
        val flaky = object : Agent by agent {
            override suspend fun addIntegrationKey(provider: String, key: String) {
                if (saves++ == 0) throw ClientError.Offline
                agent.addIntegrationKey(provider, key)
            }
        }
        val state = state(flaky)

        act(state) {
            connect(IQAIR)
            typed(key)
            save()
        }

        assertEquals(ClientError.Offline, state.ui.entry?.failure)
        assertEquals(key, state.ui.entry?.text)
        assertFalse(state.ui.entry!!.checking)
        act(state) { save() }
        assertNull(state.ui.entry)
        assertEquals(2, saves)
    }

    @Test
    fun integrationKeyRemoveOfflineOffersNoRetryAndGoesOnceConfirmedAgain() = runTestOnMain {
        var removes = 0
        val flaky = object : Agent by agent {
            override suspend fun removeIntegrationKey(provider: String) {
                if (removes++ == 0) throw ClientError.Offline
                agent.removeIntegrationKey(provider)
            }
        }
        val state = state(flaky)

        act(state) {
            askRemove(IQAIR)
            confirmRemove()
        }

        val failed = state.ui.failed.getValue(IQAIR)
        assertEquals(ClientError.Offline, failed.error)
        assertTrue(state.iqair().connected)
        assertNull(failed.retry)
        act(state) {
            askRemove(IQAIR)
            confirmRemove()
        }
        assertFalse(state.iqair().connected)
    }

    @Test
    fun removingAKeyAsksFirstAndCancelLeavesItInPlace() = runTestOnMain {
        var removed = 0
        val recording = object : Agent by agent {
            override suspend fun removeIntegrationKey(provider: String) {
                removed++
                agent.removeIntegrationKey(provider)
            }
        }
        val state = state(recording)

        act(state) { askRemove(IQAIR) }
        assertEquals(IQAIR, state.ui.removing)
        assertEquals(0, removed)

        act(state) { cancelRemove() }
        assertNull(state.ui.removing)
        assertEquals(0, removed)
        assertTrue(state.iqair().connected)
    }

    @Test
    fun confirmingTheRemovalDeletesTheKeyOnce() = runTestOnMain {
        var removed = 0
        val recording = object : Agent by agent {
            override suspend fun removeIntegrationKey(provider: String) {
                removed++
                agent.removeIntegrationKey(provider)
            }
        }
        val state = state(recording)

        act(state) {
            askRemove(IQAIR)
            confirmRemove()
            confirmRemove()
        }

        assertEquals(1, removed)
        assertNull(state.ui.removing)
        assertFalse(state.iqair().connected)
    }

    @Test
    fun askingToRemoveAKeyThatIsNotThereOpensNoDialog() = runTestOnMain {
        val state = state()
        act(state) {
            askRemove(IQAIR)
            confirmRemove()
        }

        act(state) { askRemove(IQAIR) }

        assertNull(state.ui.removing)
    }
}
