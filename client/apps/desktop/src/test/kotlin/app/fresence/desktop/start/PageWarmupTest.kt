package app.fresence.desktop.start

import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.ProcessLog
import app.fresence.desktop.installTestMediaDecoders
import app.fresence.model.Agent
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.Platform
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Dimension
import java.awt.EventQueue
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private val Reads = setOf(
    "getModel",
    "getIntegrations",
    "flightCallsign",
    "knownAirport",
    "cardsOnScreen",
    "mediaOnScreen",
    "getCustomTiles",
    "getCustomCards",
    "getTileJournal",
)

class PageWarmupTest {
    @Test
    fun warmingThePagesAfterLaunchChangesNothingOnTheAccount() {
        installTestMediaDecoders()
        val calls = ConcurrentLinkedQueue<String>()
        val sample = SampleAgent(DemoClock(), sampleModel(DEMO_START))
        val recorded = Proxy.newProxyInstance(Agent::class.java.classLoader, arrayOf(Agent::class.java)) { _, method, args ->
            calls += method.name
            try {
                method.invoke(sample, *args.orEmpty())
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        } as Agent
        val errors = ConcurrentLinkedQueue<Throwable>()

        runBlocking { composePages(readOnly(recorded), DesktopPlatform(), "dev", Dimension(1280, 800), 1f) { errors += it } }

        assertEquals(emptyList(), errors.toList(), "the off-screen pages failed")
        assertTrue("getModel" in calls, "the pages never read the account, so nothing was composed")
        assertEquals(emptySet(), calls.toSet() - Reads, "the warm-up reached the account with more than reads")
    }

    @Test
    fun everyPageOfTheCacheTrainingComposes() {
        installTestMediaDecoders()
        val errors = ConcurrentLinkedQueue<String>()
        val account = SampleAgent(DemoClock(), sampleModel(DEMO_START))

        runBlocking {
            composeTrainedPages(account, DesktopPlatform(), "dev", ProcessLog) { page, e -> errors += "$page: ${e.stackTraceToString()}" }
        }

        assertEquals(emptyList(), errors.toList(), "a page the release build trains its cache on failed")
    }

    @Test
    fun theWarmedPagesSeeCustomTilesButCannotTapThem() {
        val sample = SampleAgent(DemoClock(), sampleModel(DEMO_START)).apply { placeCoffee() }
        val before = sample.customTiles.view.value
        val agent = readOnly(sample)
        val warmed = agent.customTiles

        assertEquals(warmed, agent.customTiles, "a recomposition compares the tiles it was given")
        assertEquals(before, warmed.view.value)
        assertFailsWith<CancellationException> { runBlocking { warmed.actOnTile("coffee", "cup") } }
        assertEquals(before, sample.customTiles.view.value)
    }

    @Test
    fun aCancellationThrownByAPageIsAFailureOfTheWarmUpNotOfItsCaller() = runTest {
        val refused = CancellationException("page warm-up is read-only")
        val failures = mutableListOf<Throwable>()

        guarded({ failures += it }) { throw refused }

        assertEquals(listOf<Throwable>(refused), failures)
    }

    @Test
    fun theLeftoversOfTheWarmedPagesAreCollectedEvenWhenAPageFails() = runTest {
        val steps = mutableListOf<String>()

        warmThenCollect({ steps += "failed" }, collect = { steps += "collected" }) { steps += "warmed" }
        warmThenCollect({ steps += "failed" }, collect = { steps += "collected" }) { error("page") }

        assertEquals(listOf("warmed", "collected", "failed", "collected"), steps)
    }

    @Test
    fun aWarmUpThatTakesTooLongIsGivenUpWithoutAFailure() = runTest {
        val failures = mutableListOf<Throwable>()

        assertNull(withTimeoutOrNull(2.seconds) { guarded({ failures += it }) { awaitCancellation() } })

        assertEquals(emptyList(), failures)
    }

    @Test
    fun aWindowRecomposingWhileThePagesWarmUpKeepsWorking() = assertComposesOnTheWindowThread(::composePages)

    private fun assertComposesOnTheWindowThread(compose: suspend (Agent, Platform, String, Dimension, Float, (Throwable) -> Unit) -> Unit) {
        installTestMediaDecoders()
        val sample = SampleAgent(DemoClock(), sampleModel(DEMO_START))
        val readThreads = ConcurrentLinkedQueue<Boolean>()
        val recorded = Proxy.newProxyInstance(Agent::class.java.classLoader, arrayOf(Agent::class.java)) { _, method, args ->
            readThreads += EventQueue.isDispatchThread()
            try {
                method.invoke(sample, *args.orEmpty())
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        } as Agent
        val errors = ConcurrentLinkedQueue<Throwable>()

        runBlocking { compose(readOnly(recorded), DesktopPlatform(), "dev", Dimension(1280, 800), 1f) { errors += it } }

        assertEquals(emptyList(), errors.toList(), "the off-screen scene failed")
        assertTrue(readThreads.isNotEmpty(), "the scene never read the account, so nothing was composed")
        assertTrue(readThreads.all { it }, "the scene composed off the window's thread, where it races the window's own composition")
    }
}
