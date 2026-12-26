package app.fresence.model

import com.squareup.wire.Instant
import fresence.content.v1.AccountEntry
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.HideSettings
import fresence.content.v1.Incognito
import fresence.content.v1.IntegrationKey
import fresence.content.v1.Layout
import fresence.content.v1.Pack
import fresence.content.v1.PersonSettings
import fresence.content.v1.PrivateContent
import fresence.content.v1.WeatherPlace
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import fresence.content.v1.AccountContent as ContentBlob

class AccountContentTest {
    private val at = Instant.ofEpochSecond(1_800_000_000, 0)

    private val full = AccountContent(
        main_card = Card(name = "Ann"),
        room_cards = mapOf("aa" to Card(name = "Work")),
        packs = listOf(Pack(id = "p1", name = "Evening", layout = Layout())),
        packs_hidden = listOf("p2"),
        devices = listOf(Device(device_id = "phone".encodeUtf8(), name = "Phone", kind = DeviceKind.DEVICE_KIND_PHONE)),
        incognito = Incognito(note = "away", until = at),
        settings = PersonSettings(weather_place = WeatherPlace(name = "Oslo"), chess_user = "ann"),
        hide = HideSettings(rules = listOf("r"), packs = listOf("p"), pack_off = listOf("o"), apps = listOf("a")),
        slot_secret = ByteArray(32) { 1 }.toByteString(),
        name_secret = ByteArray(32) { 2 }.toByteString(),
        feedback_devices = mapOf("f1" to "phone"),
        feedback_seen = mapOf("f1" to at),
        keys = listOf(IntegrationKey(provider = "iqair", key = "k1", added_at = at)),
    )

    private fun roundTrip(content: AccountContent): AccountContent {
        val card = ContentBlob.ADAPTER.decode(ContentBlob.ADAPTER.encode(content.contentBlob))
        val private = PrivateContent.ADAPTER.decode(PrivateContent.ADAPTER.encode(content.privateBlob))
        return assembleContent(card, private)
    }

    @Test
    fun `a full sample survives the two blobs`() {
        assertEquals(full, roundTrip(full))
    }

    @Test
    fun `the unknown fields of each blob survive`() {
        val contentFields = byteArrayOf(0xC0.toByte(), 0x06, 0x07).toByteString()
        val privateFields = byteArrayOf(0xC8.toByte(), 0x06, 0x09).toByteString()
        val sample = full.copy(contentUnknownFields = contentFields, privateUnknownFields = privateFields)

        val back = roundTrip(sample)

        assertEquals(contentFields, back.contentUnknownFields)
        assertEquals(privateFields, back.privateUnknownFields)
        assertEquals(sample, back)
    }

    @Test
    fun `restating an entry keeps the fields this version does not know`() {
        val cardFields = byteArrayOf(0xC0.toByte(), 0x06, 0x07).toByteString()
        val privateEntryFields = byteArrayOf(0xC8.toByte(), 0x06, 0x09).toByteString()
        val newer = AccountEntry(name = "from_the_future", key = "k", content = ContentBlob(unknownFields = cardFields))
        val read = full.entries.values.map {
            when (it.name) {
                "main_card" -> it.copy(content = it.content!!.copy(unknownFields = cardFields))
                "feedback_devices" -> it.copy(private_content = it.private_content!!.copy(unknownFields = privateEntryFields))
                else -> it
            }
        } + newer
        val held = assembleEntries(read.map { AccountEntry.ADAPTER.decode(AccountEntry.ADAPTER.encode(it)) })

        val restated = held.entries
        assertEquals(cardFields, restated.getValue("account/main_card").content!!.unknownFields)
        assertEquals(privateEntryFields, restated.getValue("account/feedback_devices/f1").private_content!!.unknownFields)
        assertEquals(newer, restated.getValue("account/from_the_future/k"))

        val edited = held.copy(packs_hidden = listOf("p9")).entries
        assertEquals(cardFields, edited.getValue("account/main_card").content!!.unknownFields)
        assertEquals(newer, edited.getValue("account/from_the_future/k"))
        assertEquals(listOf("p9"), edited.getValue("account/packs_hidden").content!!.packs_hidden)
    }

    @Test
    fun `a card is built from the content blob alone`() {
        val bare = full.contentBlob

        assertEquals(PrivateContent(), assembleContent(bare, PrivateContent()).privateBlob)
        assertEquals(bare, assembleContent(bare, PrivateContent()).contentBlob)
        assertNotEquals(full.privateBlob, PrivateContent())
    }

    @Test
    fun `replacing one half keeps the other`() {
        val replaced = full.withPrivate(PrivateContent())

        assertEquals(full.contentBlob, replaced.contentBlob)
        assertEquals(PrivateContent(), replaced.privateBlob)
        assertEquals(full.privateBlob, full.withContent(ContentBlob()).privateBlob)
    }

    @Test
    fun `every field is its own object and the objects assemble the whole value`() {
        val entries = full.entries

        assertEquals(full, assembleEntries(entries.values.map { AccountEntry.ADAPTER.decode(AccountEntry.ADAPTER.encode(it)) }))
        val device = "account/devices/${"phone".encodeUtf8().hex()}"
        val expected = listOf("account/main_card", "account/room_cards/aa", "account/packs", device, "account/feedback_devices/f1", "account/keys/iqair")
        assertTrue(entries.keys.containsAll(expected))
        val renamed = full.copy(main_card = Card(name = "Offline")).entries
        assertEquals(setOf("account/main_card"), renamed.filter { (key, entry) -> entries[key] != entry }.keys)
    }
}
