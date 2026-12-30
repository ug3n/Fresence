package app.fresence.model

import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class CardProjectionTest {
    private val room = RoomId("room-a".encodeUtf8())
    private val other = RoomId("room-b".encodeUtf8())
    private val main = Layout(row = listOf(Widget(text = TextTile(text = "main"))))
    private val own = Layout(row = listOf(Widget(text = TextTile(text = "own"))))
    private val phone = Device(device_id = "phone".encodeUtf8(), name = "Phone", kind = DeviceKind.DEVICE_KIND_PHONE)

    private val content = AccountContent(
        main_card = Card(name = "Ann", layout = main),
        room_cards = mapOf(room.bytes.hex() to Card(name = "", layout = own)),
        devices = listOf(phone),
        incognito = Incognito(note = "away"),
    )

    @Test
    fun `a room with its own card takes its layout and the main card name`() {
        val card = cardFor(content, room)

        assertEquals(own, card.layout)
        assertEquals("Ann", card.name)
    }

    @Test
    fun `a room without a card shows the main card`() {
        assertEquals(main, cardFor(content, other).layout)
    }

    @Test
    fun `devices and incognito come from the account content in every room`() {
        for (r in listOf(room, other)) {
            val card = cardFor(content, r)
            assertEquals(listOf(phone), card.devices)
            assertEquals(Incognito(note = "away"), card.incognito)
        }
    }

    @Test
    fun `friends are not told which devices send readings`() {
        val told = content.copy(sends_readings = mapOf(phone.device_id.hex() to true))

        assertEquals(cardFor(content, room), cardFor(told, room))
    }

    @Test
    fun `a room incognito seals only that room`() {
        val held = content.copy(incognito = null, room_incognito = mapOf(room.bytes.hex() to Incognito(note = "game")))

        assertEquals(Incognito(note = "game"), cardFor(held, room).incognito)
        assertNull(cardFor(held, other).incognito)
    }

    @Test
    fun `a room under both seals carries the one that ends later`() {
        val soon = Incognito(note = "soon", until = Instant.fromEpochSeconds(100).toWire())
        val late = Incognito(note = "late", until = Instant.fromEpochSeconds(200).toWire())
        val forever = Incognito(note = "forever")
        val key = room.bytes.hex()

        assertEquals(late, cardFor(content.copy(incognito = soon, room_incognito = mapOf(key to late)), room).incognito)
        assertEquals(late, cardFor(content.copy(incognito = late, room_incognito = mapOf(key to soon)), room).incognito)
        assertEquals(forever, cardFor(content.copy(incognito = soon, room_incognito = mapOf(key to forever)), room).incognito)
        assertEquals(forever, cardFor(content.copy(incognito = forever, room_incognito = mapOf(key to late)), room).incognito)
    }

    @Test
    fun `a room is held until its record ends`() {
        val now = Instant.fromEpochSeconds(150)
        val ended = Incognito(until = Instant.fromEpochSeconds(100).toWire())
        val running = Incognito(until = Instant.fromEpochSeconds(200).toWire())
        val held = content.copy(room_incognito = mapOf("aa" to ended, "bb" to running, "cc" to Incognito()))

        assertEquals(setOf("bb", "cc"), heldRooms(held, now))
        assertNull(roomIncognitoInEffect(held, RoomId("aa".encodeUtf8()), now))
    }

    @Test
    fun `setting a room record drops the ended ones and clearing removes only that room`() {
        val now = Instant.fromEpochSeconds(150)
        val ended = Incognito(until = Instant.fromEpochSeconds(100).toWire())
        val kept = Incognito(until = Instant.fromEpochSeconds(200).toWire())
        val before = AccountContent(room_incognito = mapOf("aa" to ended, other.bytes.hex() to kept))
        val record = Incognito(note = "game")

        val set = before.withRoomIncognito(room, record, now)
        assertEquals(mapOf(other.bytes.hex() to kept, room.bytes.hex() to record), set.room_incognito)
        assertEquals(mapOf(other.bytes.hex() to kept), set.withRoomIncognito(room, null, now).room_incognito)
    }

    @Test
    fun `an account without cards projects an empty card`() {
        assertEquals(Card(), cardFor(AccountContent(), room))
    }

    @Test
    fun `avatar blobs do not change the card projection`() {
        val cards = content.copy(name_secret = ByteString.of(*ByteArray(32)))
            .withAvatar(null, "main avatar".encodeUtf8())
            .withAvatar(room, "room avatar".encodeUtf8())

        assertEquals("room avatar".encodeUtf8(), cards.avatarIn(room))
        assertEquals("main avatar".encodeUtf8(), cards.avatarIn(other))
        assertEquals(cardFor(content, room), cardFor(cards, room))
        assertEquals(cardFor(content, other), cardFor(cards, other))
        assertEquals("main avatar".encodeUtf8(), cards.withAvatar(room, ByteString.EMPTY).avatarIn(room))
    }

    @Test
    fun `incognito ends at its until`() {
        val now = Instant.fromEpochSeconds(1_000)
        val at = com.squareup.wire.Instant.ofEpochSecond(1_000, 0)
        val later = com.squareup.wire.Instant.ofEpochSecond(1_001, 0)
        val before = com.squareup.wire.Instant.ofEpochSecond(999, 0)

        assertEquals(Incognito(until = later), incognitoInEffect(AccountContent(incognito = Incognito(until = later)), now))
        assertNull(incognitoInEffect(AccountContent(incognito = Incognito(until = before)), now))
        assertNull(incognitoInEffect(AccountContent(incognito = Incognito(until = at)), now))
        assertNull(incognitoInEffect(AccountContent(), now))
        assertEquals(Incognito(note = "n"), incognitoInEffect(AccountContent(incognito = Incognito(note = "n")), now))
    }
}
