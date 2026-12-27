package app.fresence.ui.editor

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoPackCode
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.WidgetState
import app.fresence.model.looksLike
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.warmStrings
import fresence.content.v1.ElementRef
import fresence.content.v1.FlightTile
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Pack
import fresence.content.v1.Place
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.toByteString
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val WEB = "https://fresence.ug3n.com/p#"
private const val SCHEME = "fresence://pack/"

private val Night = Pack(
    id = "night",
    name = "Night shift",
    layout = Layout(
        row = listOf(Widget(place = Place(col = 0, row = 0, cols = 4, rows = 1), text = TextTile(text = "rating to two"))),
        detail = listOf(
            Widget(
                place = Place(col = 0, row = 0, cols = 2, rows = 1),
                measure = MeasureTile(ref = ElementRef(element = "app", device = ByteArray(8) { 7 }.toByteString())),
            ),
        ),
    ),
)

class PackPreviewStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private fun TestScope.preview(link: String, on: Agent = agent) = closing(PackPreviewState(on, link, clock)).also { runCurrent() }

    @BeforeTest
    fun warm() = runBlocking { warmStrings() }

    private val main get() = agent.model.value.me!!.content.main_card?.layout

    @Test
    fun aPackLinkOpensTheNameAndTheCardWithItsTiles() = runTestOnMain {
        val state = preview(WEB + demoPackCode(Night))

        assertFalse(state.ui.loading)
        assertNull(state.ui.problem)
        assertEquals("Night shift", state.ui.name)
        val card = assertNotNull(state.ui.card)
        assertEquals(1, card.row.size)
        assertEquals(1, card.detail.size)
        assertTrue(state.ui.canUse)
    }

    @Test
    fun aTileWithoutAValueGetsASampleAndStaysAnExample() = runTestOnMain {
        val own = Widget(place = Place(col = 0, row = 0, cols = 2, rows = 1), measure = MeasureTile(ref = ElementRef(element = "app")))
        val missing = Widget(place = Place(col = 2, row = 0, cols = 2, rows = 1), measure = MeasureTile(ref = ElementRef(element = "uptime_of_nobody")))
        val noSample = Widget(place = Place(col = 0, row = 1, cols = 2, rows = 1), flight = FlightTile(ref = ElementRef(element = "flight")))
        val pack = Pack(id = "mixed", name = "Mixed", layout = Layout(row = listOf(own, missing), detail = listOf(noSample)))

        val ui = preview(WEB + demoPackCode(pack)).ui

        val card = assertNotNull(ui.card)
        assertEquals(setOf(missing, noSample), ui.examples)
        val sampled = card.row.single { it.widget == missing }
        assertTrue(sampled.state is WidgetState.Shown)
        assertTrue((sampled.state as WidgetState.Shown).elements.isNotEmpty())
        assertTrue(card.row.single { it.widget == own }.state is WidgetState.Shown)
        assertEquals(WidgetState.Absent, card.detail.single().state)
    }

    @Test
    fun usingThePackPutsItsTilesOnTheMainCardUnboundFromTheAuthorsDevices() = runTestOnMain {
        val before = main
        val state = preview(SCHEME + demoPackCode(Night))

        state.use()
        assertTrue(state.ui.applying)
        runCurrent()

        assertTrue(state.ui.applied)
        assertNotEquals(before, main)
        assertEquals(Night.layout!!.unbound(agent.model.value.me!!.device.bytes), main?.withoutIds())
        assertEquals(0, main!!.detail.single().measure!!.ref!!.device.size)
        assertFalse(state.ui.canUse)
    }

    @Test
    fun usingAPackKeepsTheCardLaidOutByHand() = runTestOnMain {
        val byHand = checkNotNull(main)
        val state = preview(WEB + demoPackCode(Night))
        state.use()
        runCurrent()
        assertTrue(state.ui.applied)
        val kept = agent.model.value.me!!.content.saved_cards.values.filter { it.layout?.looksLike(byHand) == true }
        assertEquals(listOf("My card"), kept.map { it.name })
    }

    @Test
    fun usingTheSameLinkTwiceChangesTheCardOnce() = runTestOnMain {
        val state = preview(WEB + demoPackCode(Night))
        state.use()
        runCurrent()
        val applied = main

        state.use()
        runCurrent()

        assertEquals(applied, main)
    }

    @Test
    fun garbageAfterThePackPrefixIsRefusedAndTheCardStaysTheSame() = runTestOnMain {
        val before = main
        val state = preview(WEB + "not-a-pack")

        assertEquals(PackProblem.InvalidLink, state.ui.problem)
        assertNull(state.ui.card)
        assertFalse(state.ui.canUse)
        state.use()
        runCurrent()
        assertEquals(before, main)
    }

    @Test
    fun textThatIsNotAPackLinkIsRefused() = runTestOnMain {
        val state = preview("see you at 8")

        assertEquals(PackProblem.InvalidLink, state.ui.problem)
        assertFalse(state.ui.loading)
    }

    @Test
    fun aPackWithoutTilesIsRefused() = runTestOnMain {
        val state = preview(WEB + demoPackCode(Pack(id = "empty", name = "Empty", layout = Layout())))

        assertEquals(PackProblem.InvalidLink, state.ui.problem)
    }

    private class Refusing(agent: Agent, private val error: ClientError) : Agent by agent {
        override suspend fun openPack(code: String): Pack = throw error
    }

    @Test
    fun packLinkOfflineKeepsTheInputAndRetries() = runTestOnMain {
        var online = false
        val flaky = object : Agent by agent {
            override suspend fun openPack(code: String): Pack = if (online) agent.openPack(code) else throw ClientError.Offline
        }
        val state = preview(WEB + demoPackCode(Night), flaky)
        assertEquals(PackProblem.Offline, state.ui.problem)

        online = true
        state.retry()
        runCurrent()

        assertNull(state.ui.problem)
        assertTrue(state.ui.canUse)
    }

    @Test
    fun anUnknownPackAndANewerServerAreTold() = runTestOnMain {
        assertEquals(PackProblem.NotFound, preview(WEB + "x", Refusing(agent, ClientError.NotFound("pack"))).ui.problem)
        assertEquals(PackProblem.UpdateNeeded, preview(WEB + "x", Refusing(agent, ClientError.UpgradeRequired("9.9"))).ui.problem)
    }
}
