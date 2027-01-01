package app.fresence.client.tiles.drawings

import app.fresence.client.NextHarness
import app.fresence.client.RecordingLogger
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.WallJumpClock
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.Network
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.client.store.unpackedArt
import app.fresence.client.tiles.TileApi
import app.fresence.client.tiles.zoneMinutes
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.shownDrawing
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

private const val TOKYO = "Asia/Tokyo"
private const val BERLIN = "Europe/Berlin"

private val beforeAnyDrawingEnds = Instant.fromEpochSeconds(0)

private val soon = { 100.milliseconds }

private val ownersMidnight =
    TileProgram(
        code = "tile({ api: 2, name: 'T', on: { tap: { friends: true, run: (s) => s } }, " +
            "render(t) { return { nodes: [text(String((t.time.hour - new Date(t.now).getUTCHours() + 24) % 24), 0, 0, 12)] }; } });",
    )

private suspend fun TestDevice.deviceId(): DeviceId = checkNotNull(awaitModel { it.me != null }.me).device

private fun TestDevice.drawn(room: RoomId): String? {
    val contents = ContentStore(core.stores.mls, RecordingLogger()).all(room.bytes)
    val held = heldDrawings(contents.map { it.device.bytes to it.content })["day"].orEmpty()
    val shown = shownDrawing(held, beforeAnyDrawingEnds) ?: return null
    return unpackedArt(shown.drawing.art)?.sizes?.single()?.scene?.nodes?.single()?.text?.text
}

private suspend fun TestDevice.drawsHoursOf(room: RoomId, zone: String) {
    val hours = (zoneMinutes(core.serverClock.now(), TimeZone.of(zone)) / 60).toString()
    assertEquals(hours, awaitPasses(pass = {}, probe = { drawn(room) }, done = { it == hours }))
}

private suspend fun TestDevice.countsDaysIn(zone: String) = awaitModel { it.me?.content?.tile_zone?.zone == zone }

private suspend fun TestDevice.getsSharedZone(room: RoomId, zone: String) {
    val minutes = zoneMinutes(core.serverClock.now(), TimeZone.of(zone))
    assertEquals(minutes, awaitPasses(pass = {}, probe = { sharedZoneMinutes(room) }, done = { it == minutes }))
}

private fun TestDevice.sharedZoneMinutes(room: RoomId): Int? = ContentStore(core.stores.mls, RecordingLogger()).all(room.bytes)
    .mapNotNull { it.content.tile_snapshot }.singleOrNull()?.zone_minutes

private suspend fun TestDevice.placeTile(room: RoomId) {
    val place = Widget(
        place = Place(row = 0, cols = 2, rows = 1),
        scene = SceneTile(ref = ElementRef(element = "tile_day", device = deviceId().bytes)),
    )
    editAccount(null) {
        it.copy(main_card = it.main_card?.copy(layout = Layout(detail = listOf(place))), tiles = mapOf("day" to ownersMidnight))
    }
    awaitModel { it.cards[room] != null }
}

class TileZoneScenarioTest {
    @Test
    fun aComputerLeftOnAtHomeCountsTheDayOfThePhoneAbroad() = scenario {
        try {
            TileApi.builtAs("0-dev")
            val computer = harness.device("computer", zone = { TimeZone.of(BERLIN) }, tileDrawingGap = soon)
            computer.createAccount("Ann")
            val room = computer.createRoom("Friends")
            harness.device("friend").also { it.createAccount("Bob") }.joinAndWait(computer.invite(room, maxUses = 1, ttl = 1.days))
            val phone = harness.device("phone", zone = { TimeZone.of(TOKYO) }, tileDrawingGap = soon)
            phone.joinAccountOf(computer)
            computer.placeTile(room)

            computer.core.setPresent(true)
            phone.countsDaysIn(BERLIN)
            computer.drawsHoursOf(room, BERLIN)
            computer.getsSharedZone(room, BERLIN)

            phone.core.setPresent(true)
            computer.countsDaysIn(TOKYO)
            computer.drawsHoursOf(room, TOKYO)
            computer.getsSharedZone(room, TOKYO)

            computer.editAccount(null) { it.copy(tile_states = mapOf("other" to fresence.content.v1.TileState())) }
            phone.awaitModel { "other" in it.me?.content?.tile_states.orEmpty() }
            computer.countsDaysIn(TOKYO)
            computer.drawsHoursOf(room, TOKYO)
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aComputerWithAClockAYearAheadDoesNotBlockTheZoneOfThePhone() = scenario {
        try {
            TileApi.builtAs("0-dev")
            val clock = WallJumpClock()
            val first = harness.device("computer", clock = clock, zone = { TimeZone.of(BERLIN) })
            first.createAccount("Ann")
            val room = first.createRoom("Friends")
            val phone = harness.device("phone", zone = { TimeZone.of(TOKYO) })
            phone.joinAccountOf(first)
            first.placeTile(room)
            phone.awaitModel { "day" in it.me?.content?.tiles.orEmpty() }

            harness.setOffline(true)
            first.stop()
            clock.by = 365.days
            val computer = harness.device("computer", home = first.home, clock = clock, zone = { TimeZone.of(BERLIN) })
            computer.awaitModel { "day" in it.me?.content?.tiles.orEmpty() }
            computer.core.setPresent(true)
            computer.countsDaysIn(BERLIN)
            harness.setOffline(false)
            computer.core.setNetwork(Network(available = true, metered = false))
            phone.countsDaysIn(BERLIN)

            phone.core.setPresent(true)
            computer.countsDaysIn(TOKYO)
            assertNotEquals(BERLIN, phone.model.value.me?.content?.tile_zone?.zone)
        } finally {
            harness.stopDevices()
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
