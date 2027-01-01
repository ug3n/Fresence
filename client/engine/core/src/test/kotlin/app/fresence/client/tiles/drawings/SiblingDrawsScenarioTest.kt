package app.fresence.client.tiles.drawings

import app.fresence.client.NextHarness
import app.fresence.client.RecordingLogger
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.delivery.ContentStore
import app.fresence.client.identity.accountGroupId
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.client.store.unpackedArt
import app.fresence.client.tiles.TileApi
import app.fresence.client.tiles.TileStatus
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.shownDrawing
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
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
            assertEquals(setOf(named), friend.awaitPasses(pass = {}, probe = { friend.sceneWriters(room) }, done = { named in it }))

            laptop.stop()
            desk.editAccount(null) { it.copy(tiles = mapOf("new" to program("two"), "old" to oldProgram("two"))) }

            assertEquals(sibling, friend.seesDrawing(room, "new", "two"))
            assertEquals(setOf(named), friend.sceneWriters(room))
            assertFalse("old" in desk.core.tiles.status.value)
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aTabletAddedBeforeItsRecordsArriveDrawsOnlyTheTileMadeOnIt() = scenario {
        try {
            val (room, friend, desk) = deskHoldingARecordOfTheLaptop(recordCopyWait = 1.hours)
            val tablet = harness.device("tablet", tileDrawingGap = { 100.milliseconds })
            tablet.joinAccountOf(desk)
            tablet.awaitModel { it.cards[room] != null }
            tablet.awaitPasses(pass = {}, probe = { tablet.core.tiles.status.value["new"] }, done = { it == TileStatus.Drawn })
            desk.stop()

            val here = tablet.deviceId()
            tablet.editAccount(null) {
                val placed = it.main_card?.layout?.detail.orEmpty() + tileOf("own", here, row = 1)
                it.copy(
                    main_card = it.main_card?.copy(layout = Layout(detail = placed)),
                    tiles = mapOf("new" to program("two"), "own" to program("mine")),
                )
            }

            assertEquals(here, friend.seesDrawing(room, "own", "mine"))
            assertEquals("one", friend.shown(room, "new")?.second)
            assertEquals(emptyList(), friend.contents(room).mapNotNull { it.content.tile_withdrawal })
            assertEquals(emptyList(), tablet.core.tileRecords.now("new"))
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aTabletDrawsTheTileOnceASiblingHasRepeatedTheRecords() = scenario {
        try {
            val (room, friend, desk) = deskHoldingARecordOfTheLaptop()
            val tablet = harness.device("tablet", tileDrawingGap = { 100.milliseconds })
            tablet.joinAccountOf(desk)
            tablet.awaitRepeatsDone()
            assertEquals(1, tablet.core.tileRecords.now("new").size)
            desk.stop()
            tablet.editAccount(null) { it.copy(tiles = mapOf("new" to program("two"))) }

            assertEquals(tablet.deviceId(), friend.seesDrawing(room, "new", "two"))
        } finally {
            harness.stopDevices()
        }
    }

    private suspend fun deskHoldingARecordOfTheLaptop(recordCopyWait: Duration = 100.milliseconds): Triple<RoomId, TestDevice, TestDevice> {
        TileApi.builtAs("0-dev")
        val (laptop, friend) = harness.people("Cleo", "Dan")
        val room = laptop.createRoom("Family")
        friend.joinAndWait(laptop.invite(room, maxUses = 1, ttl = 1.days))
        val desk = harness.device("tower", recordCopyWait = recordCopyWait)
        desk.joinAccountOf(laptop)
        desk.awaitRepeatsDone()
        val layout = Layout(detail = listOf(tileOf("new", laptop.deviceId(), row = 0)))
        laptop.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout), tiles = mapOf("new" to program("one"))) }
        friend.seesDrawing(room, "new", "one")
        val glass = mapOf("ml" to FieldValue(number = 250.0))
        assertNull(laptop.core.tileRecords.add("new", laptop.core.serverClock.now(), TimeZone.UTC, glass))
        assertEquals(1, desk.awaitPasses(pass = {}, probe = { desk.core.tileRecords.now("new").size }, done = { it == 1 }))
        laptop.stop()
        return Triple(room, friend, desk)
    }

    private suspend fun TestDevice.awaitRepeatsDone() {
        val me = checkNotNull(awaitModel { it.me != null }.me)
        val group = RoomId(accountGroupId(me.account).toByteString())
        awaitPasses(pass = {}, probe = { contents(group).any { it.content.repeats_done?.device == me.device.bytes } }, done = { it })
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
