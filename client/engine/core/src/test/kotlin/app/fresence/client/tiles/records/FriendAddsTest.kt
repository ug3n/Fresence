package app.fresence.client.tiles.records

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.awaitWhere
import app.fresence.client.delivery.MAYA
import app.fresence.client.delivery.Network
import app.fresence.client.delivery.PET
import app.fresence.client.delivery.SASHA
import app.fresence.client.delivery.SimDevice
import app.fresence.client.delivery.SimRoom
import app.fresence.client.delivery.TileFolder
import app.fresence.client.scenario
import app.fresence.client.tiles.FriendAdds
import app.fresence.client.tiles.TILE_RUNTIME
import app.fresence.client.tiles.TileEngine
import app.fresence.client.tiles.toStruct
import app.fresence.model.RoomId
import app.fresence.model.tiles.roundAfter
import app.fresence.model.tiles.waitingTouches
import fresence.content.v1.Content
import fresence.content.v1.TileRecord
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileView
import kotlinx.coroutines.flow.first
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val HOME = RoomId("home".encodeUtf8())
private val zone = TimeZone.of("Europe/Berlin")

private const val PROGRAM = "tile({ api: 2, name: 'T', record: { city: { type: 'text', label: 'City', friends: true } }, " +
    "sample: { records: [{ city: 'Oslo' }] }, on: { cheer: { label: 'Cheer', friends: true, add: t => ({ city: t.shared.last }) } }, " +
    "share: t => ({ last: t.records[0].city }), render: t => [] });"

private class Room {
    val log = SimRoom()
    val laptop = log.device(MAYA, "laptop")
    val tablet = log.device(MAYA, "tablet")
    val stale = log.device(MAYA, "stale")
    val friend = log.device(SASHA, "phone")
    private var clock = Duration.ZERO

    init {
        laptop.queue(Content(tile_view = TileView(tile = PET, code = PROGRAM, rev = 1, runtime = TILE_RUNTIME)))
        val shared = JsonObject(mapOf("last" to JsonPrimitive("Rome")))
        laptop.queue(Content(tile_snapshot = TileSnapshot(tile = PET, rev = 1, round = roundAfter(null, log.now), shared = shared.toStruct())))
        laptop.send()
    }

    fun friendCheers() {
        friend.read()
        check(friend.touch("cheer", "!"))
        friend.send()
        listOf(laptop, tablet, stale).forEach { it.read() }
    }

    suspend fun foldBy(device: SimDevice, by: TestDevice) {
        clock += 2.minutes
        val adds = FriendAdds(by.core.tileRecords, by.core.serverClock::now, { zone }, { mapOf(SASHA.bytes.hex() to "Sasha") }, { true })
        TileEngine(PET, PROGRAM, atOwner = true, newApi = true).use { engine ->
            TileFolder(
                monotonic = { clock },
                readHead = { log.headOf() },
                own = { listOf(device.held()) },
                replay = { engine },
                write = { _, content ->
                    device.queue(content)
                    device.send(readBack = false)
                },
                keep = adds::keep,
            ).fold(HOME)
        }
    }
}

private suspend fun TestDevice.await(count: Int): List<TileRecord> =
    core.tileRecords.records(PET).awaitWhere(60.seconds, "$name holds $count records", { it.toString() }) { it.size == count }

class FriendAddsTest {
    @After
    fun online() = harness.setOffline(false)

    @Test
    fun aFriendsActWithTheOwnerAwayIsOneRecordFromTwoDevicesAndStaysDeleted() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Maya") }
        val desk = harness.device("desk").also { it.joinAccountOf(phone) }
        val room = Room()
        room.friendCheers()

        harness.setOffline(true)
        room.foldBy(room.laptop, phone)
        room.foldBy(room.tablet, desk)
        harness.setOffline(false)
        listOf(phone, desk).forEach { device ->
            device.core.setNetwork(Network(available = true, metered = false))
            device.awaitModel(60.seconds) { m -> m.pending.isEmpty() }
        }

        val made = phone.await(1).single()
        assertEquals("Rome", made.fields.getValue("city").text)
        assertEquals(SASHA.bytes, made.by_)
        assertEquals(HOME.bytes, made.room)
        room.laptop.read()
        val held = room.laptop.held()
        assertEquals(emptyList(), waitingTouches(checkNotNull(held.snapshot), held.touches).run)

        phone.core.tileRecords.delete(PET, made.id, zone)
        desk.await(0)
        room.foldBy(room.stale, desk)

        assertEquals(emptyList(), desk.core.tileRecords.records(PET).first())
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
