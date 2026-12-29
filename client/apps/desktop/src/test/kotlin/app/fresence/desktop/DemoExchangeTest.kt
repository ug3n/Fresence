package app.fresence.desktop

import app.fresence.card.sticker.StickerMechanic
import app.fresence.demo.DemoClock
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.firstHomeStickerFeed
import app.fresence.ui.onboarding.sample.regularModel
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.onboarding.sample.withSampleExchange
import app.fresence.ui.rooms.RoomState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val Noon = Instant.parse("2026-12-29T12:00:00Z")

class DemoExchangeTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun close() {
        scope.cancel()
        System.clearProperty("fresence.demo")
    }

    @Test
    fun theDemoPutsAnAnsweredExchangeInFrontOfAFriendsPile() = runBlocking {
        System.setProperty("fresence.demo", "regular")
        val app = checkNotNull(demoStart(scope, "test"))
        withTimeout(10.seconds) { app.exchanges.first { faces -> faces.values.all { it.sender != null && it.friend != null } } }

        val room = RoomState(app.agent, Sample.friends, DemoClock(Noon), app.exchanges)
        val theo = checkNotNull(room.ui).cards.filterIsInstance<PersonUi>().single { it.account == Sample.theo }

        assertEquals(StickerMechanic.EXCHANGE, theo.stickers.last().mechanic)
        assertEquals(1, theo.stickers.count { it.mechanic != null })
    }

    @Test
    fun theSamplesOfTheWebDemoAndTheFirstHomeHoldNoExchange() {
        val now = Noon
        val exchange = regularModel(now).withSampleExchange(now).feed.getValue(Sample.friends).last()
        val shipped = listOf(regularModel(now), sampleModel(now)).flatMap { it.feed.values.flatten() } + firstHomeStickerFeed(now)

        assertTrue(shipped.none { it.slot == exchange.slot })
    }
}
