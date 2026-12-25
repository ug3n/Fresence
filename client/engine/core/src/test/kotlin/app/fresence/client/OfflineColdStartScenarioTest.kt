package app.fresence.client

import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.crypto.instantOf
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.ElementId
import app.fresence.model.LocalFile
import app.fresence.model.RoomId
import app.fresence.model.WidgetState
import app.fresence.model.resolveCard
import fresence.content.v1.ClockTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.TimeZone
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.emptyFlow
import org.junit.ClassRule
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import app.fresence.model.MediaKind as PostKind

class OfflineColdStartScenarioTest {
    @Test
    fun aFriendsPostsAreStillThereAfterAColdStartWithNoNetwork() = scenario {
        try {
            val layout = Layout(
                detail = listOf(
                    Widget(place = Place(cols = 2, rows = 1), clock = ClockTile(ref = ElementRef(element = "time_zone"))),
                    Widget(place = Place(col = 2, cols = 2, rows = 1), media = MediaTile(ref = ElementRef(element = "media"))),
                ),
                row = listOf(Widget(photos = PhotosTile())),
            )
            val collector = object : Collector {
                override val changes = emptyFlow<Unit>()

                override suspend fun collect(request: CollectRequest): Readings = Readings.of(
                    Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = 3600)),
                    Element(id = "media", media = Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Song", player = "player")),
                )

                override fun incognitoStarted(at: Instant) = Unit
            }
            val ann = harness.device("Ann", start = false, collector = collector, starterLayout = { layout })
            val bob = harness.device("Bob", start = false, starterLayout = { layout })
            for (d in listOf(ann, bob)) {
                d.core.setPresent(true)
                d.core.start()
            }
            ann.createAccount("Ann")
            bob.createAccount("Bob")
            ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout)) }
            val room = ann.createRoom("Friends")
            bob.join(ann.invite(room, 1, 1.days))
            bob.core.rooms.refresh()
            bob.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
            ann.core.rooms.refresh()
            val annAccount = checkNotNull(ann.awaitModel { it.me != null }.me).account
            val photo = checkNotNull(javaClass.getResource("/photos/avatar.jpg"))
            ann.post(LocalFile(File(photo.toURI()).path), PostKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
            bob.awaitModel(45.seconds) { it.holdsPosts(room, annAccount) }

            harness.setOffline(true)
            bob.kill()
            val back = harness.device("Bob again", start = false, home = bob.home, starterLayout = { layout })
            back.core.setPresent(true)
            back.core.start()

            val restarted = back.awaitModel("Ann's posts after the restart", 20.seconds) { it.holdsPosts(room, annAccount) }
            val card = checkNotNull(restarted.cards[room]?.get(annAccount))
            val zone = card.elements.values.firstNotNullOf { it[ElementId("time_zone")] }
            val expired = instantOf(checkNotNull(zone.observed_at)) + checkNotNull(zone.valid_for).getSeconds().seconds + 1.seconds
            val active = restarted.people.getValue(annAccount).devices.map { it.id }.toSet()
            val clock = resolveCard(card.card, active, card.elements, expired).detail.single { it.widget.clock != null }
            assertTrue(assertIs<WidgetState.Shown>(clock.state).offline, "an expired tile is dimmed with no network")
            assertNull(restarted.people.getValue(annAccount).online, "nothing is known of Ann's presence with no network")

            harness.setOffline(false)
            back.awaitModel("presence over the same posts", 45.seconds) { it.people[annAccount]?.online == true && it.holdsPosts(room, annAccount) }

            back.kill()
            val widget = harness.device("Bob widget", start = false, platform = "android", home = bob.home, starterLayout = { layout })
            widget.core.start()
            val streamless = widget.awaitModel("Ann's posts with no stream", 20.seconds) { it.holdsPosts(room, annAccount) }
            assertNull(streamless.people.getValue(annAccount).online)
        } finally {
            harness.setOffline(false)
            harness.stopDevices()
        }
    }

    @Test
    fun aRevokedDeviceAndAKickedMemberDoNotComeBackAfterAColdStartWithNoNetwork() = scenario {
        try {
            val ann = harness.device("Ann")
            val bob = harness.device("Bob")
            val cara = harness.device("Cara")
            ann.createAccount("Ann")
            bob.createAccount("Bob")
            cara.createAccount("Cara")
            val tablet = harness.device("Tablet")
            tablet.joinAccountOf(ann)
            val tabletId = checkNotNull(tablet.awaitModel { it.me != null }.me).device
            val room = ann.createRoom("Friends")
            val invite = ann.invite(room, 2, 1.days)
            bob.join(invite)
            cara.join(invite)
            bob.core.rooms.refresh()
            val annAccount = checkNotNull(ann.awaitModel { it.me != null }.me).account
            val caraAccount = checkNotNull(cara.awaitModel { it.me != null }.me).account
            bob.awaitModel(45.seconds) { m -> tabletId in m.devicesOf(annAccount) && caraAccount in m.membersOf(room) }

            ann.revokeDevice(tabletId)
            ann.kick(room, caraAccount)
            bob.awaitModel(45.seconds) { m -> tabletId !in m.devicesOf(annAccount) && caraAccount !in m.membersOf(room) }

            harness.setOffline(true)
            bob.kill()
            val back = harness.device("Bob again", home = bob.home)

            val restarted = back.awaitModel("Bob's room after the restart", 20.seconds) { annAccount in it.membersOf(room) }
            assertTrue(restarted.devicesOf(annAccount).isNotEmpty())
            assertFalse(tabletId in restarted.devicesOf(annAccount))
            assertFalse(caraAccount in restarted.membersOf(room))
            assertNull(restarted.cards[room]?.get(caraAccount))
        } finally {
            harness.setOffline(false)
            harness.stopDevices()
        }
    }

    private fun AppModel.devicesOf(account: AccountId) = people[account]?.devices.orEmpty().map { it.id }

    private fun AppModel.membersOf(room: RoomId) = rooms.firstOrNull { it.id == room }?.members.orEmpty().map { it.account }

    private fun AppModel.holdsPosts(room: RoomId, account: AccountId): Boolean {
        val active = people[account]?.devices.orEmpty().map { it.id }.toSet()
        return cards[room]?.get(account)?.elements.orEmpty().any { (device, element) ->
            val ids = element.keys.map { it.value }
            device in active && ids.containsAll(listOf("time_zone", "media")) && ids.any { it.startsWith("photo:") }
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
