package app.fresence.client

import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.HeldTile
import app.fresence.client.delivery.heldTile
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import app.fresence.model.tiles.TileReplay
import app.fresence.model.tiles.roundAfter
import fresence.content.v1.Content
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileView
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private const val PET = "pet"
private val AT = Instant.fromEpochSeconds(1_700_000_000)
private const val FEEDS =
    "tile({ state: { fed: [] }, on: { feed: { friends: true, label: 'Feed', run: (s, { value }) => ({ fed: [...s.fed, value] }) } }, render: () => [] });"

private val FEED = TileReplay { state, touches, _, _ ->
    val fed = (state.keys?.get("fed") as List<*>?).orEmpty()
    state.copy(keys = state.keys.orEmpty() + ("fed" to fed + touches.map { checkNotNull(it.touch.text) }))
}

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

internal suspend fun TestDevice.held(room: RoomId, owner: AccountId): HeldTile {
    val me = checkNotNull(awaitModel { it.me != null }.me)
    return heldTile(ContentStore(core.stores.mls, RecordingLogger()).all(room.bytes), emptyList(), owner, PET, me.account, me.device)
}

private suspend fun TestDevice.feed(room: RoomId, owner: AccountId, value: String) {
    val next = checkNotNull(held(room, owner).touched("feed", AT, text = value))
    core.feed.put(room, Content(tile_touches = next))
}

private suspend fun TestDevice.sees(room: RoomId, owner: AccountId, fed: List<String>) {
    val seen = awaitPasses(
        pass = {},
        probe = { held(room, owner).shown(FEED)?.keys?.get("fed") },
        done = { it == fed },
    )
    assertEquals(fed, seen, name)
}

class TileTouchScenarioTest {
    @Test
    fun touchesMadeWhileTheOwnerIsAwayReachALateDeviceAndANewcomer() = scenario {
        try {
            val (ann, bob, cara) = harness.people("Ann", "Bob", "Cara")
            val (dan) = harness.people("Dan")
            val room = ann.createRoom("Friends")
            val annId = ann.account()
            for (guest in listOf(bob, cara, dan)) guest.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            val desk = harness.device("desk")
            desk.joinAccountOf(bob)
            desk.awaitModel { it.rooms.any { joined -> joined.id == room && !joined.joining } }
            ann.core.feed.put(room, Content(tile_view = TileView(tile = PET, code = FEEDS, rev = 1)))
            val state = TileSnapshot(tile = PET, rev = 1, round = roundAfter(null, AT), state = mapOf("fed" to emptyList<String>()))
            ann.core.feed.put(room, Content(tile_snapshot = state))
            for (guest in listOf(bob, desk, cara, dan)) guest.sees(room, annId, emptyList())
            val second = ann.createRoom("Work")
            bob.joinAndWait(ann.invite(second, maxUses = 1, ttl = 1.days))
            ann.core.feed.put(second, Content(tile_view = TileView(tile = PET, code = "tile({})", rev = 1)))
            ann.core.feed.put(second, Content(tile_snapshot = state))
            bob.sees(second, annId, emptyList())

            dan.stop()
            ann.stop()
            bob.feed(room, annId, "b1")
            cara.sees(room, annId, listOf("b1"))
            cara.feed(room, annId, "c1")
            desk.sees(room, annId, listOf("b1", "c1"))
            desk.feed(room, annId, "d1")
            bob.sees(room, annId, listOf("b1", "c1", "d1"))
            bob.feed(room, annId, "b2")
            val all = listOf("b1", "c1", "d1", "b2")
            cara.sees(room, annId, all)
            bob.sees(second, annId, emptyList())

            val late = harness.device("Dan", home = dan.home)
            late.sees(room, annId, all)
            val owner = harness.device("Ann", home = ann.home)
            owner.sees(room, annId, all)
            val (eve) = harness.people("Eve")
            eve.joinAndWait(owner.invite(room, maxUses = 1, ttl = 1.days))
            eve.sees(room, annId, all)

            for (guest in listOf(bob, desk, cara, late, eve)) {
                guest.sees(room, annId, all)
                val folded = guest.awaitPasses(pass = {}, probe = { guest.held(room, annId).snapshot?.folded?.size }, done = { it == 3 })
                assertEquals(3, folded, guest.name)
            }
        } finally {
            harness.stopDevices()
        }
    }

    companion object {
        @JvmField
        @ClassRule
        val harness = NextHarness(pace = TestPace())
    }
}
