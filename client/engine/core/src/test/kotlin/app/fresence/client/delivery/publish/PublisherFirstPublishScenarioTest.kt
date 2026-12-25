package app.fresence.client.delivery.publish

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import fresence.content.v1.ClockTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.TimeZone
import fresence.content.v1.Widget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.emptyFlow
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun offsetIn(model: AppModel, room: RoomId, author: AccountId): Int? =
    model.cards[room]?.get(author)?.elements.orEmpty().values.firstNotNullOfOrNull { it[ElementId("time_zone")]?.time_zone?.utc_offset_s }

class PublisherFirstPublishScenarioTest {
    @Test
    fun aFriendWhoJoinedBeforeTheInvitersFirstPublishSeesTheirClock() = scenario {
        val layout = Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), clock = ClockTile(ref = ElementRef(element = "time_zone")))))
        val gate = CompletableDeferred<Unit>()
        val collector = object : Collector {
            override val changes = emptyFlow<Unit>()

            override suspend fun collect(request: CollectRequest): Readings {
                gate.await()
                return Readings.of(Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = 21600)))
            }

            override fun incognitoStarted(at: Instant) = Unit
        }
        val ann = harness.device("ann", collector = collector, starterLayout = { layout }, start = false).also {
            it.core.setPresent(true)
            it.core.start()
            it.createAccount("Ann")
        }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout)) }
        val room = ann.createRoom("Friends")
        val annId = ann.account()
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))

        gate.complete(Unit)

        val model = bob.awaitModel("the inviter's clock", 10.seconds) { offsetIn(it, room, annId) != null }
        assertEquals(21600, offsetIn(model, room, annId))
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
