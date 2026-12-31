package app.fresence.model

import app.fresence.model.tiles.compareRank
import app.fresence.model.tiles.tileBodyFits
import com.squareup.wire.ProtoAdapter
import fresence.content.v1.Content
import fresence.content.v1.Date
import fresence.content.v1.FieldValue
import fresence.content.v1.GlyphSet
import fresence.content.v1.InputFailure
import fresence.content.v1.InputProblem
import fresence.content.v1.InputValue
import fresence.content.v1.SceneStep
import fresence.content.v1.TileArt
import fresence.content.v1.TileDrawing
import fresence.content.v1.TileInput
import fresence.content.v1.TilePicture
import fresence.content.v1.TilePlace
import fresence.content.v1.TileRecord
import fresence.content.v1.TileRecords
import fresence.content.v1.TileRenewal
import fresence.content.v1.TileSetup
import fresence.content.v1.TileSize
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileView
import fresence.content.v1.TileWithdrawal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class TileWireCasesTest {
    @Test
    fun `every viewer picks the same drawing`() = listOf("order", "renewal", "withdrawal").forEach { file ->
        cases("tile-drawings/$file") { c ->
            val held = c.objects("held").map { one ->
                HeldDrawing(
                    device = one.bytes("device"),
                    drawing = one.part("drawing")?.let(::drawing),
                    renewal = one.part("renewal")?.let(::renewal),
                    withdrawal = one.part("withdrawal")?.let(::withdrawal),
                )
            }
            val want = c.part("want")?.let { ShownDrawing(it.bytes("device"), drawing(it.getValue("drawing").jsonObject)) }
            want to shownDrawing(held, c.time("now")!!)
        }
    }

    @Test
    fun `the halves of an input are joined over the devices`() = cases("tile-inputs/merge") { c ->
        val want = c.getValue("want").jsonObject
        InputReading(
            value = want.part("value")?.let(::value),
            valueDevice = want.bytesOrNull("value_device"),
            failure = want.part("failure")?.let(::failure),
            failureDevice = want.bytesOrNull("failure_device"),
            failed = want.flag("failed"),
        ) to mergeInputs(c.objects("inputs").map(::input), c.long("asked"))
    }

    @Test
    fun `a value says what was asked`() = cases("tile-inputs/asked") { c ->
        val asked = askedOf(c.text("part"), c.text("line"), c.getValue("settings").jsonObject.mapValues { field(it.value.jsonObject) })
        c.text("want") to asked.toULong().toString(16).padStart(16, '0')
    }

    @Test
    fun `records are joined over the objects of a tile`() {
        cases("tile-records/merge") { c ->
            val objects = c.objects("objects").map { TileRecords(device = it.bytes("device"), records = it.objects("records").map(::record)) }
            c.objects("want").map(::record) to mergeRecords(objects)
        }
        cases("tile-records/edited") { c -> c.time("want") to editedAt(c.time("now")!!, c.time("replaced")) }
        cases("tile-records/folded") { c ->
            c.bytes("want") to foldedRecordId(c.bytes("room"), c.bytes("device"), c.int("round"), c.text("n").toULong().toLong())
        }
    }

    @Test
    fun `every viewer draws the same moment`() = cases("tile-drawings/moment") { c ->
        val want = c.getValue("want").jsonObject
        ShownMoment(want.int("moment"), want.flag("old")) to drawing(c.getValue("drawing").jsonObject).momentAt(c.time("now")!!)
    }

    @Test
    fun `every device holds the same state of a tile`() = cases("tile-snapshots/order") { c ->
        val log = c.objects("log").map {
            TileSnapshot(rev = it.long("rev"), round = it.long("round").toInt(), upto = it.long("upto"), seq = it.long("seq"))
        }
        c.int("want") to log.indices.reversed().maxWith { one, other -> compareRank(log[one], log[other]) }
    }

    @Test
    fun `a room gets its own acts only`() = cases("tile-records/room") { c ->
        val want = c.getValue("want").jsonArray.map { it.jsonPrimitive.content.decodeBase64()!! }
        want to roomRecords(c.objects("records").map(::record), c.bytes("room")).map { it.id }
    }

    @Test
    fun `a body over its bound is not taken`() {
        cases("tile-bounds/fits") { c -> c.flag("want") to fits(c) }
        cases("tile-bounds/records") { c ->
            c.text("want").ifEmpty { null } to boundOfRecords(c.int("object"), c.int("tile"), c.int("account"), c.int("objects"))?.name?.lowercase()
        }
        cases("tile-bounds/friend") { c ->
            val made = c.objects("made").flatMap { one -> List(one.int("count")) { record(JsonObject(one - "count")) } }
            c.flag("want") to friendMayAdd(made, c.bytes("by"), c.time("at")!!)
        }
    }

    private fun fits(c: JsonObject): Boolean = when (val body = c.text("of")) {
        "drawing" -> TileDrawing(
            art = ByteArray(c.int("bytes")).toByteString(),
            starts = List(c.int("starts")) { (Instant.fromEpochSeconds(1_800_000_000) + (it * c.int("step", 1)).seconds).toWire() },
        ).fits()
        "art" -> TileArt(
            sizes = c.getValue("later").jsonArray.map { count -> TileSize(later = List(count.jsonPrimitive.int) { SceneStep() }) },
            glyphs = List(c.int("glyphs")) { GlyphSet() },
            pictures = List(c.int("pictures")) { TilePicture() },
        ).fits(c.int("starts"))
        "unpacked-art" -> padded(c.int("bytes"), { TileArt(glyphs = listOf(GlyphSet(name = it))) }, TileArt.ADAPTER::encodedSize).fits(1)
        "program" -> programFits(c.int("bytes"), c.int("unpacked"), c.text("text").repeat(c.int("times")))
        "knobs" -> TileSetup(knobs = List(c.int("knobs")) { "$it" to FieldValue(on = true) }.toMap()).fits()
        "shared" -> tileBodyFits(Content(tile_snapshot = TileSnapshot(shared = sharedOf(c.int("bytes")))))
        "view" -> tileBodyFits(Content(tile_view = viewOf(c.int("bytes"), c.int("knobs"))))
        "input" -> padded(c.int("bytes"), { TileInput(tile = it) }, TileInput.ADAPTER::encodedSize).fits()
        "asked" -> padded(c.int("bytes"), { FieldValue(text = it) }, FieldValue.ADAPTER::encodedSize).fitsTouch()
        "record" -> TileRecord(fields = List(c.int("fields")) { "$it" to FieldValue(text = c.text("text").repeat(c.int("times"))) }.toMap()).fits()
        else -> error("unknown body $body")
    }

    private fun sharedOf(bytes: Int) = padded(bytes, { mapOf("a" to it) }, ProtoAdapter.STRUCT_MAP::encodedSize)

    private fun viewOf(packed: Int, knobs: Int) = TileView(
        packed = ByteArray(packed).toByteString(),
        knobs = List(knobs) { "$it" to "a" }.toMap(),
    )

    private fun <T> padded(bytes: Int, make: (String) -> T, size: (T) -> Int): T =
        (bytes downTo 0).asSequence().map { make("a".repeat(it)) }.first { size(it) <= bytes }.also { assertEquals(bytes, size(it)) }

    private fun cases(path: String, run: (JsonObject) -> Pair<Any?, Any?>) {
        val cases = Json.parseToJsonElement(File("../../../protocol/tests/cases/$path.json").readText()).jsonArray.map { it.jsonObject }
        assertTrue(cases.isNotEmpty(), path)
        val failures = cases.mapNotNull { c ->
            val (want, got) = run(c)
            if (want == got) null else "$path: ${c.text("name")}: want $want, got $got"
        }
        assertEquals(emptyList(), failures)
    }

    private fun drawing(o: JsonObject) = TileDrawing(
        seq = o.long("seq"),
        upto = o.long("upto"),
        rev = o.long("rev"),
        format = o.int("format"),
        starts = o.getValue("starts").jsonArray.map { Instant.parse(it.jsonPrimitive.content).toWire() },
        valid_until = o.time("valid_until")?.toWire(),
    )

    private fun renewal(o: JsonObject) = drawing(o).let {
        TileRenewal(seq = it.seq, upto = it.upto, rev = it.rev, starts = it.starts, valid_until = it.valid_until)
    }

    private fun withdrawal(o: JsonObject) = TileWithdrawal(seq = o.long("seq"), until = o.time("until")?.toWire())

    private fun input(o: JsonObject) = TileInput(
        device = o.bytes("device"),
        asked = o.long("asked"),
        value_ = o.part("value")?.let(::value),
        failure = o.part("failure")?.let(::failure),
    )

    private fun value(o: JsonObject) = InputValue(data_ = o.getValue("data").jsonPrimitive.double, at = o.time("at")?.toWire())

    private fun failure(o: JsonObject) = InputFailure(
        at = o.time("at")?.toWire(),
        status = o.int("status"),
        problem = InputProblem.valueOf(o.text("problem")),
        since = o.time("since")?.toWire(),
    )

    private fun record(o: JsonObject) = TileRecord(
        id = o.bytesOrNull("id") ?: ByteString.EMPTY,
        at = o.time("at")?.toWire(),
        by_ = o.bytesOrNull("by") ?: ByteString.EMPTY,
        room = o.bytesOrNull("room") ?: ByteString.EMPTY,
        fields = o.part("fields")?.mapValues { field(it.value.jsonObject) }.orEmpty(),
        edited_at = o.time("edited_at")?.toWire(),
        deleted = o.flag("deleted"),
    )

    private fun field(o: JsonObject): FieldValue {
        val (kind, value) = o.entries.single()
        return when (kind) {
            "number" -> FieldValue(number = value.jsonPrimitive.double)
            "text" -> FieldValue(text = value.jsonPrimitive.content)
            "choice" -> FieldValue(choice = value.jsonPrimitive.content)
            "on" -> FieldValue(on = value.jsonPrimitive.boolean)
            "date" -> value.jsonObject.let { FieldValue(date = Date(it.int("year"), it.int("month"), it.int("day"))) }
            "time" -> FieldValue(time = value.jsonPrimitive.int)
            "place" -> value.jsonObject.let { FieldValue(place = TilePlace(it.text("name"), it.text("area"), it.int("lat_e4"), it.int("lon_e4"))) }
            "picture" -> FieldValue(picture = TilePicture(media_id = value.jsonObject.bytes("media_id")))
            "key" -> FieldValue(key = value.jsonPrimitive.content)
            else -> error("unknown kind $kind")
        }
    }

    private fun JsonObject.part(name: String): JsonObject? = this[name] as? JsonObject

    private fun JsonObject.objects(name: String): List<JsonObject> = getValue(name).jsonArray.map { it.jsonObject }

    private fun JsonObject.text(name: String): String = this[name]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun JsonObject.int(name: String, absent: Int = 0): Int = this[name]?.jsonPrimitive?.int ?: absent

    private fun JsonObject.long(name: String): Long = this[name]?.jsonPrimitive?.long ?: 0

    private fun JsonObject.flag(name: String): Boolean = this[name]?.jsonPrimitive?.boolean ?: false

    private fun JsonObject.time(name: String): Instant? = this[name]?.jsonPrimitive?.content?.let(Instant::parse)

    private fun JsonObject.bytesOrNull(name: String): ByteString? = this[name]?.jsonPrimitive?.content?.decodeBase64()

    private fun JsonObject.bytes(name: String): ByteString = bytesOrNull(name) ?: error("no $name")
}
