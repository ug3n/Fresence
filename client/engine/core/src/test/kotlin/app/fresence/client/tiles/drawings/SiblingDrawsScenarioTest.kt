package app.fresence.client.tiles.drawings

import app.fresence.client.NextHarness
import app.fresence.client.RecordingLogger
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.delivery.ContentStore
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.client.store.unpackedArt
import app.fresence.client.tiles.TileApi
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.shownDrawing
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private val beforeAnyDrawingEnds = Instant.fromEpochSeconds(0)

private fun program(text: String) = TileProgram(
    code = "tile({ api: 2, name: 'T', render() { return { nodes: [text('$text', 0, 0, 12)] }; } });",
)

private fun oldProgram(text: String) = TileProgram(code = "tile({ render: () => [text('$text', 0, 0, 12)] });")

private fun tileOf(tile: String, device: DeviceId, row: Int) = Widget(
    place = Place(row = row, cols = 2, rows = 1),
    scene = SceneTile(ref = ElementRef(element = "tile_$tile", device = device.bytes)),
)

private suspend fun TestDevice.deviceId(): DeviceId = checkNotNull(awaitModel { it.me != null }.me).device

private fun TestDevice.contents(room: RoomId) = ContentStore(core.stores.mls, RecordingLogger()).all(room.bytes)

private fun TestDevice.shown(room: RoomId, tile: String): Pair<DeviceId, String?>? {
    val held = heldDrawings(contents(room).map { it.device.bytes to it.content })[tile].orEmpty()
    val shown = shownDrawing(held, beforeAnyDrawingEnds) ?: return null
    return DeviceId(shown.device) to unpackedArt(shown.drawing.art)?.sizes?.single()?.scene?.nodes?.single()?.text?.text
}

private suspend fun TestDevice.seesDrawing(room: RoomId, tile: String, text: String): DeviceId =
    checkNotNull(awaitPasses(pass = {}, probe = { shown(room, tile) }, done = { it?.second == text })).first

class SiblingDrawsScenarioTest {
    @Test
    fun aSiblingTakesOverTheTileOfASilentDeviceAndLeavesItsOldTileAlone() = scenario {
        try {
            TileApi.builtAs("0-dev")
            val (laptop, friend) = harness.people("Ann", "Bob")
            val room = laptop.createRoom("Friends")
            friend.joinAndWait(laptop.invite(room, maxUses = 1, ttl = 1.days))
            val desk = harness.device("desk")
            desk.joinAccountOf(laptop)
            desk.awaitModel { it.cards[room] != null }
            val named = laptop.deviceId()
            val sibling = desk.deviceId()
            val layout = Layout(detail = listOf(tileOf("new", named, row = 0), tileOf("old", named, row = 1)))
            laptop.editAccount(null) {
                it.copy(main_card = it.main_card?.copy(layout = layout), tiles = mapOf("new" to program("one"), "old" to oldProgram("one")))
            }
            friend.seesDrawing(room, "new", "one")
            friend.awaitPasses(pass = {}, probe = { friend.sceneWriters(room) }, done = { named in it })

            laptop.stop()
            desk.editAccount(null) { it.copy(tiles = mapOf("new" to program("two"), "old" to oldProgram("two"))) }

            assertEquals(sibling, friend.seesDrawing(room, "new", "two"))
            assertEquals(setOf(named), friend.sceneWriters(room))
            assertFalse("old" in desk.core.tiles.status.value)
        } finally {
            harness.stopDevices()
        }
    }

    private fun TestDevice.sceneWriters(room: RoomId): Set<DeviceId> = contents(room)
        .filter { it.content.scene?.tile == "old" }
        .mapTo(HashSet()) { it.device }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
