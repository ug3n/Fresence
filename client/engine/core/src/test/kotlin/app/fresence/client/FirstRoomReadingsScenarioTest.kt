package app.fresence.client

import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.ClockTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.TimeZone
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import org.junit.ClassRule
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class FirstRoomReadingsScenarioTest {
    @Test
    fun tilesKeepTheirValuesWhileTheFirstRoomIsMade() = scenario {
        val layout = Layout(
            detail = listOf(
                Widget(place = Place(cols = 2, rows = 1), clock = ClockTile(ref = ElementRef(element = "time_zone"))),
                Widget(place = Place(col = 2, cols = 2, rows = 1), battery = BatteryTile(devices = listOf(okio.ByteString.EMPTY))),
            ),
        )
        val collector = object : Collector {
            override val changes = emptyFlow<Unit>()

            override suspend fun collect(request: CollectRequest): Readings = Readings.of(
                Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = 21600)),
                Element(id = "battery", battery = Battery(level = 0.75f)),
            )

            override fun incognitoStarted(at: Instant) = Unit
        }
        val ann = harness.device("Ann", start = false, collector = collector, starterLayout = { layout })
        ann.core.setPresent(true)
        ann.core.start()
        ann.awaitModel { "battery" in ownShown(it) }
        var step = "account"
        val seen = CopyOnWriteArrayList<Pair<String, Set<String>>>()
        val watch = launch { ann.model.collect { seen += step to ownShown(it) } }

        ann.createAccount("Ann")
        step = "layout"
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout)) }
        step = "room"
        val room = ann.createRoom("Friends")
        step = "delivered"
        ann.awaitModel { m ->
            val me = m.me?.account
            m.cards[room]?.get(me)?.elements.orEmpty().isNotEmpty()
        }
        watch.cancel()

        assertEquals(emptyList(), seen.filter { "battery" !in it.second }.map { it.first })
    }

    // What the own card reads, in the order the home screen falls back through.
    private fun ownShown(model: AppModel): Set<String> {
        val me = model.me?.account
        val readings: Map<DeviceId, Map<ElementId, Element>> = me?.let { account ->
            model.cards.values.firstNotNullOfOrNull { it[account]?.elements?.takeIf { e -> e.isNotEmpty() } }
        } ?: model.roomlessReadings
        return readings.values.flatMap { it.keys }.mapTo(HashSet()) { it.value }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
