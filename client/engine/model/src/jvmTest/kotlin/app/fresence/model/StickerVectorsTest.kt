package app.fresence.model

import com.squareup.wire.ProtoAdapter
import com.squareup.wire.ProtoWriter
import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Exchange
import fresence.content.v1.Hidden
import fresence.content.v1.HiddenOf
import fresence.content.v1.Ink
import fresence.content.v1.Note
import fresence.content.v1.Paper
import fresence.content.v1.Photo
import fresence.content.v1.PhotoAnswer
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerShape
import fresence.content.v1.StickerText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

// Runs every protocol/tests/cases/stickers/*.json: feed entries in, the stack of each target out.
class StickerVectorsTest {
    private val dir = File("../../../protocol/tests/cases/stickers")

    @Test
    fun everyVectorFoldsToItsExpectedStacks() {
        val files = dir.listFiles { file -> file.extension == "json" }.orEmpty().sorted()
        assertTrue(files.size >= 12, "vectors in ${dir.absolutePath}: ${files.size}")
        val failures = files.mapNotNull { file ->
            runCatching { run(Json.parseToJsonElement(file.readText()).jsonObject) }.exceptionOrNull()?.let { "${file.name}: ${it.message}" }
        }
        assertEquals(emptyList(), failures)
    }

    private fun run(vector: JsonObject) {
        val members = vector.getValue("members").jsonObject.entries.associate { (name, seq) -> AccountId(name.encodeUtf8()) to seq.jsonPrimitive.long }
        val tombstones = vector.list("tombstones").map { it.jsonObject }
            .map { AccountId(it.text("author").encodeUtf8()) to it.text("slot").decodeHex() }
            .toSet()
        val entries = vector.list("entries").map(::entry).filter { (it.author to it.slot) !in tombstones }
        val now = vector["now"]?.jsonPrimitive?.content?.let(Instant::parse)
        val stacks = foldStickers(if (now == null) entries else entries.standingAt(now), members)
        val expect = vector.getValue("expect").jsonObject
        expect["hidden"]?.jsonObject?.forEach { (owner, expected) ->
            val held = entries.single { it.author == AccountId(owner.encodeUtf8()) && it.content.hidden != null }.content.hidden!!
            val pruned = held.pruned(members.keys) { author, id -> (author to id) in tombstones }
            val want = expected.jsonArray.map { g -> g.jsonObject.text("author") to g.jsonObject.list("ids").map { it.jsonPrimitive.content } }
            assertEquals(want, pruned.authors.map { it.author.utf8() to it.ids.map(ByteString::hex) }, "$owner hidden")
        }
        expect.getValue("stacks").jsonObject.forEach { (target, expected) ->
            val stack = stacks[AccountId(target.encodeUtf8())] ?: StickerStack()
            fun hex(key: String) = expected.jsonObject.list(key).map { it.jsonPrimitive.content }
            assertEquals(hex("shown"), stack.shown.map { it.sticker.id.hex() }, "$target shown")
            assertEquals(hex("waiting"), stack.waiting.map { it.sticker.id.hex() }, "$target waiting")
            val exchanges = (stack.shown + stack.waiting)
                .mapNotNull { stuck -> stuck.exchange?.let { stuck.sticker.id.hex() to if (it.opened) "opened" else "closed" } }
                .toMap()
            val wanted = expected.jsonObject["exchanges"]?.jsonObject.orEmpty().mapValues { (_, state) -> state.jsonPrimitive.content }
            assertEquals(wanted, exchanges, "$target exchanges")
            expected.jsonObject["shapes"]?.let {
                assertEquals(it.jsonArray.map { name -> name.jsonPrimitive.content }, stack.shown.map { s -> s.sticker.shape.name }, "$target shapes")
            }
        }
    }

    private fun entry(e: JsonElement): FeedEntry {
        val o = e.jsonObject
        val content = o.getValue("content").jsonObject
        return FeedEntry(
            author = AccountId(o.text("author").encodeUtf8()),
            slot = o.text("slot").decodeHex(),
            seq = o.text("seq").toLong(),
            firstSeq = o.text("first_seq").toLong(),
            receivedAt = Instant.parse(o.text("received_at")),
            firstReceivedAt = Instant.parse(o.text("first_received_at")),
            content = Content(
                note = content["note"]?.jsonObject?.let {
                    Note(
                        target = it.bytes("target"),
                        sticker = sticker(it.getValue("sticker").jsonObject),
                        target_since_epoch = it.getValue("target_since_epoch").jsonPrimitive.long,
                        ends_at = it.time("ends_at"),
                        exchange = it["exchange"]?.jsonObject?.let { ask -> Exchange(photo = photo(ask)) },
                    )
                },
                answer = content["answer"]?.jsonObject?.let {
                    Answer(author = it.bytes("author"), sticker = it.bytes("sticker"), photo = PhotoAnswer(photo(it.getValue("photo").jsonObject)))
                },
                hidden = content["hidden"]?.jsonObject?.let { h ->
                    Hidden(authors = h.list("authors").map { it.jsonObject }.map { HiddenOf(author = it.bytes("author"), ids = it.list("ids").map(::base64)) })
                },
            ),
            pending = o["pending"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }

    private fun photo(of: JsonObject): Photo = of.getValue("photo").jsonObject.let {
        Photo(media_id = it.bytes("media_id"), key = it.bytes("key"), expires_at = it.time("expires_at"))
    }

    private fun JsonObject.time(key: String) = this[key]?.jsonPrimitive?.content?.let { Instant.parse(it).toWire() }

    private fun sticker(o: JsonObject): Sticker {
        val shape = o["shape"]?.jsonPrimitive
        val named = shape?.takeIf { it.isString }?.content?.let { StickerShape.valueOf(it) } ?: StickerShape.STICKER_SHAPE_UNSPECIFIED
        val sticker = Sticker(
            id = o.bytes("id"),
            made_at = Instant.parse(o.text("madeAt")).toWire(),
            paper = Paper.valueOf(o.text("paper")),
            shape = named,
            items = o.list("items").map { i ->
                val item = i.jsonObject
                val text = item.getValue("text").jsonObject
                StickerItem(
                    ink = Ink.valueOf(item.text("ink")),
                    text = StickerText(text.text("text"), text.int("x"), text.int("y"), text.int("size")),
                )
            },
            owner_items = o["ownerItems"]?.jsonPrimitive?.int ?: 0,
        )
        val number = shape?.takeUnless { it.isString }?.int
        val sent = number?.let { sticker.copy(unknownFields = shapeField(it)) } ?: sticker
        return Sticker.ADAPTER.decode(Sticker.ADAPTER.encodeByteString(sent))
    }

    private fun base64(e: JsonElement): ByteString = checkNotNull(e.jsonPrimitive.content.decodeBase64())

    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

    private fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.int

    private fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()

    private fun JsonObject.bytes(key: String): ByteString = checkNotNull(text(key).decodeBase64()) { "bad base64 in $key" }
}

private const val SHAPE_FIELD = 7

private fun shapeField(value: Int): ByteString = Buffer().also { ProtoAdapter.INT32.encodeWithTag(ProtoWriter(it), SHAPE_FIELD, value) }.readByteString()
