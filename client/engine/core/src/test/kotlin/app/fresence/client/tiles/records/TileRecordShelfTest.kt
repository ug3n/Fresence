package app.fresence.client.tiles.records

import app.fresence.client.delivery.fits
import app.fresence.model.RecordsBound
import app.fresence.protocol.ACCOUNT_RECORDS_MAX_OBJECTS
import app.fresence.protocol.TILE_RECORDS_OBJECT_MAX_BYTES
import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import fresence.content.v1.TileRecords
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private const val WATER = "water"
private const val MARCH = "2027-03"
private const val APRIL = "2027-04"
private val phone = "phone".encodeUtf8()
private val tablet = "tablet".encodeUtf8()
private val noon = Instant.parse("2027-03-10T12:00:00Z")

private fun note(id: String, text: String = "x".repeat(200), minute: Int = 0) = TileRecord(
    id = id.encodeUtf8(),
    at = noon.toJavaInstant(),
    fields = mapOf("note" to FieldValue(text = text)),
    edited_at = (noon + minute.minutes).toJavaInstant(),
)

private fun TileRecord.deletedAt(minute: Int) = copy(fields = emptyMap(), deleted = true, edited_at = (noon + minute.minutes).toJavaInstant())

private fun objectOf(records: List<TileRecord>, device: ByteString = phone, month: String = MARCH, part: Int = 0, tile: String = WATER) =
    TileRecords(tile, month, device, part, records)

private fun full(device: ByteString = phone, part: Int = 0, tile: String = WATER): TileRecords {
    val one = TileRecords.ADAPTER.encodedSize(objectOf(listOf(note("$tile-$part-1000"))))
    return objectOf(List(TILE_RECORDS_OBJECT_MAX_BYTES / one) { note("$tile-$part-${1000 + it}") }, device, part = part, tile = tile)
        .let { held -> generateSequence(held) { it.copy(records = it.records + note("$tile-$part-more-${it.records.size}")) } }
        .takeWhile { it.fits() }.last()
}

private const val DRAWN = 700

private fun shelfOf(objects: List<TileRecords>, device: ByteString) = TileRecordShelf(objects, device) { DRAWN }

private fun TileRecordShelf.write(record: TileRecord, month: String = MARCH): TileRecords = (put(WATER, month, record) as Shelved.In).written

class TileRecordShelfTest {
    @Test
    fun aRecordThatDoesNotFitGoesToAPartWithADrawnNumberWhichAnUnseenPartDoesNotHave() {
        val march = full()

        val written = shelfOf(listOf(march), phone).write(note("new"))

        assertEquals(objectOf(listOf(note("new")), part = DRAWN), written)
    }

    @Test
    fun aRecordGoesToTheOpenPartThoughTheFullOneHasAHigherNumber() {
        val open = objectOf(listOf(note("first")), part = 3)

        val written = shelfOf(listOf(full(part = 9), open), phone).write(note("new"))

        assertEquals(objectOf(listOf(note("first"), note("new")), part = 3), written)
    }

    @Test
    fun anEditThatNoLongerFitsItsPartWinsFromTheNextOneAndIsEditedThereAgain() {
        val short = note("short", text = "")
        val march = full().let { it.copy(records = it.records.dropLast(1) + short) }
            .let { held -> generateSequence(held) { it.copy(records = it.records + note("pad-${it.records.size}", "")) }.takeWhile { it.fits() }.last() }
        val longer = note("short", minute = 1)

        val moved = shelfOf(listOf(march), phone).write(longer)
        assertEquals(objectOf(listOf(longer), part = DRAWN), moved)

        val both = shelfOf(listOf(march, moved), phone)
        assertEquals(longer, both.recordsOf(WATER).single { it.id == short.id })
        assertEquals(objectOf(listOf(short.deletedAt(2)), part = DRAWN), both.write(short.deletedAt(2)))
    }

    @Test
    fun anEditOfAnotherDevicesRecordGoesToTheOwnObjectOfTheMonthTheRecordWasMadeIn() {
        val theirs = objectOf(listOf(note("glass")), device = tablet)
        val edited = note("glass", "less", minute = 1)

        val written = shelfOf(listOf(theirs), phone).write(edited, month = APRIL)

        assertEquals(objectOf(listOf(edited), device = phone, month = MARCH, part = DRAWN), written)
        assertEquals(listOf(edited), shelfOf(listOf(theirs, written), phone).recordsOf(WATER))
    }

    @Test
    fun aTileOverItsBoundAfterDevicesMetTakesNoRecordButLetsOldOnesBeDeletedAndOtherTilesGrow() {
        val parts = List(17) { full(device = if (it == 0) tablet else phone, part = it) }
        val shelf = shelfOf(parts, phone)

        assertEquals(Shelved.Full(RecordsBound.TILE), shelf.put(WATER, MARCH, note("new")))
        assertTrue(shelf.put(WATER, MARCH, parts[1].records.first().deletedAt(1)) is Shelved.In)
        assertTrue(shelf.put(WATER, MARCH, parts[0].records.first().deletedAt(1)) is Shelved.In)
        assertTrue(shelf.put("coffee", MARCH, note("new")) is Shelved.In)
    }

    @Test
    fun anAccountWithAllItsObjectsStartsNoOtherButFillsTheOnesItHas() {
        val shelf = shelfOf(List(ACCOUNT_RECORDS_MAX_OBJECTS) { objectOf(listOf(note("r$it")), tile = "tile$it") }, phone)

        assertEquals(Shelved.Full(RecordsBound.ACCOUNT), shelf.put(WATER, MARCH, note("new")))
        assertTrue(shelf.put("tile7", MARCH, note("new")) is Shelved.In)
    }

    @Test
    fun anObjectOverItsBoundOrWithoutAProperNameIsNotTaken() {
        val march = full()

        assertTrue(march.fits())
        assertTrue(march.copy(month = "2027").fits())
        assertFalse(march.copy(records = march.records + note("more")).fits())
        assertFalse(march.copy(month = "03/2027").fits())
        assertFalse(march.copy(device = ByteString.EMPTY).fits())
    }
}
