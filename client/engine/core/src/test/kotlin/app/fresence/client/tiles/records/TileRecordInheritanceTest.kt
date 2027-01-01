package app.fresence.client.tiles.records

import app.fresence.model.mergeRecords
import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private const val TILE = "water"
private const val YEAR = "2027"
private val MONTHS = listOf("2025-03", "2026-11", "2027-01")
private val start = Instant.parse("2027-01-10T12:00:00Z")

private fun version(id: String, edit: Int, deleted: Boolean = false, text: String = "") = TileRecord(
    id = id.encodeUtf8(),
    at = start.toJavaInstant(),
    edited_at = (start + edit.seconds).toJavaInstant(),
    fields = if (deleted) emptyMap() else mapOf("note" to FieldValue(text = text)),
    deleted = deleted,
)

class TileRecordInheritanceTest {
    private val log = RecordLog(start)
    private val phone = RecordDevice(log, "phone")
    private val tablet = RecordDevice(log, "tablet")
    private val laptop = RecordDevice(log, "laptop")

    private fun ids(vararg devices: RecordDevice): Set<ByteString> = devices.map { it.id }.toSet()

    @Test
    fun aLiveDeviceMissingFromADeviceListBehindKeepsItsObject() {
        phone.write(TILE, "2027-01", version("a", 1))
        phone.send()
        tablet.read()

        repeat(2) {
            tablet.inherit(ids(tablet), YEAR, removed = { false })
            tablet.send()
        }

        assertEquals(1, tablet.objectsOf(ids(phone)).size)
        assertEquals(emptyList(), tablet.objectsOf(ids(tablet)))
    }

    @Test
    fun anOldObjectOfARemovedDeviceGoesOnlyAfterItsCopyIsLogged() {
        phone.write(TILE, "2027-01", version("a", 1))
        phone.send()
        tablet.read()

        tablet.inherit(ids(tablet, laptop), YEAR)
        laptop.read()
        assertEquals(1, laptop.objectsOf(ids(phone)).size)

        tablet.send()
        tablet.inherit(ids(tablet, laptop), YEAR)
        tablet.send()
        laptop.read()

        assertEquals(emptyList(), laptop.objectsOf(ids(phone)))
        assertEquals(listOf(version("a", 1)), laptop.records(TILE))
    }

    @Test
    fun theMonthsOfAPastYearAreCopiedIntoOneObjectOfThatYear() {
        phone.write(TILE, "2025-03", version("a", 1))
        phone.write(TILE, "2025-07", version("b", 2))
        phone.write(TILE, "2027-01", version("c", 3))
        phone.send()
        tablet.read()

        tablet.inherit(ids(tablet), YEAR)
        tablet.send()

        assertEquals(listOf("2025", "2027-01"), tablet.objectsOf(ids(tablet)).map { it.month }.sorted())
    }

    @Test
    fun theOwnMonthsOfAPastYearStayUntilTheirObjectOfThatYearIsLogged() {
        val written = listOf(version("a", 1), version("b", 2), version("c", 3))
        written.zip(listOf("2025-03", "2025-07", "2027-01")).forEach { (record, month) -> phone.write(TILE, month, record) }
        phone.send()
        fun monthsSeenByTheTablet() = tablet.apply { read() }.objectsOf(ids(phone)).map { it.month }.sorted()

        repeat(2) { phone.inherit(ids(phone, tablet), YEAR) }
        assertEquals(listOf("2025-03", "2025-07", "2027-01"), monthsSeenByTheTablet())

        phone.send()
        assertEquals(listOf("2025", "2025-03", "2025-07", "2027-01"), monthsSeenByTheTablet())

        phone.inherit(ids(phone, tablet), YEAR)
        phone.send()
        assertEquals(listOf("2025", "2027-01"), monthsSeenByTheTablet())
        assertEquals(written, tablet.records(TILE).sortedBy { it.edited_at })
    }

    @Test
    fun copiesThatFillAnObjectGoOnInTheNextPart() {
        val long = "x".repeat(200)
        val written = (1..400).map { version("r$it", it, text = long) }
        written.forEach { phone.write(TILE, "2027-01", it) }
        phone.send()
        tablet.read()

        tablet.inherit(ids(tablet), YEAR)
        tablet.send()
        tablet.inherit(ids(tablet), YEAR)
        tablet.send()

        assertEquals(emptyList(), tablet.objectsOf(ids(phone)))
        assertEquals(written.size, tablet.records(TILE).size)
        assertEquals(true, tablet.objectsOf(ids(tablet)).size > 1)
    }

    @Test
    fun noRecordThatReachedTheLogIsLostWhenDevicesAreRemovedAtAnyMoment() {
        repeat(40) { seed -> removeDevicesAtRandom(Random(seed), seed) }
    }

    private fun removeDevicesAtRandom(random: Random, seed: Int) {
        val log = RecordLog(start)
        val live = mutableListOf("phone", "tablet", "laptop").map { RecordDevice(log, it) }.toMutableList()
        var edit = 0
        repeat(60) {
            val device = live.random(random)
            when (random.nextInt(8)) {
                0, 1, 2 -> device.write(TILE, MONTHS.random(random), version("r${random.nextInt(12)}", ++edit, deleted = random.nextInt(4) == 0))
                3 -> device.read()
                4, 5 -> device.send()
                6 -> device.inherit(live.map { it.id }.toSet(), YEAR)
                else -> if (live.size > 1 && random.nextInt(3) == 0) live.remove(device)
            }
        }
        val devices = live.map { it.id }.toSet()
        repeat(3) {
            live.forEach { it.send() }
            live.forEach { it.inherit(devices, YEAR) }
        }
        live.forEach { it.send() }
        live.forEach { it.read() }

        val sent = log.sent.mapNotNull { it.tile_records }.flatMap { it.records }
        val newest = sent.groupBy { it.id }.mapValues { (_, versions) -> versions.maxBy { checkNotNull(it.edited_at) } }
        val gone = setOf("phone", "tablet", "laptop").map { it.encodeUtf8() }.toSet() - devices
        for (device in live) {
            assertEquals(newest, device.records(TILE).associateBy { it.id }, "seed $seed")
            assertEquals(emptyList(), device.objectsOf(gone), "seed $seed")
        }
        assertEquals(mergeRecords(live.first().objectsOf(devices)), live.first().records(TILE), "seed $seed")
    }
}
