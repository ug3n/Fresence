package app.fresence.client

import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Element
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.emptyFlow
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class FreshFriendsSeeEachOtherScenarioTest {
    @Test
    fun twoFreshAccountsInOneRoomSeeEachOthersBattery() = scenario {
        try {
            val layout = Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), battery = BatteryTile(devices = listOf(okio.ByteString.EMPTY)))))
            val collector = object : Collector {
                override val changes = emptyFlow<Unit>()

                override suspend fun collect(request: CollectRequest): Readings = Readings.of(Element(id = "battery", battery = Battery(level = 0.5f)))

                override fun incognitoStarted(at: Instant) = Unit
            }
            val ann = harness.device("Ann", start = false, collector = collector, starterLayout = { layout })
            val bob = harness.device("Bob", start = false, collector = collector, starterLayout = { layout })
            for (d in listOf(ann, bob)) {
                d.core.setPresent(true)
                d.core.start()
            }
            ann.createAccount("Ann")
            bob.createAccount("Bob")
            ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout)) }
            bob.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout)) }
            val room = ann.createRoom("Friends")
            bob.join(ann.invite(room, 1, 1.days))
            bob.core.rooms.refresh()
            bob.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
            ann.core.rooms.refresh()

            val bobAccount = checkNotNull(bob.awaitModel { it.me != null }.me).account
            val annAccount = checkNotNull(ann.awaitModel { it.me != null }.me).account
            ann.awaitModel(45.seconds) { it.shows(room, annAccount) }
            bob.awaitModel(45.seconds) { it.shows(room, bobAccount) }
            ann.awaitModel(45.seconds) { it.shows(room, bobAccount) }
            bob.awaitModel(45.seconds) { it.shows(room, annAccount) }
        } finally {
            harness.stopDevices()
        }
    }

    private fun AppModel.shows(room: app.fresence.model.RoomId, account: AccountId) = cards[room]?.get(account)?.elements.orEmpty().values.any { element ->
        "battery" in element.keys.map { it.value }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
