package app.fresence.client.tiles.records

import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private const val WATER = "water"
private const val MARCH = "2027-03"
private val spring = Instant.parse("2027-03-10T12:00:00Z")

private fun glass(id: String, at: Instant = spring) =
    TileRecord(id = id.encodeUtf8(), at = at.toJavaInstant(), edited_at = at.toJavaInstant(), fields = mapOf("ml" to FieldValue(number = 200.0)))

private fun RecordDevice.names(): List<String> = records(WATER).filterNot { it.deleted }.map { it.id.utf8() }.sorted()

class TileRecordMeetingTest {
    private val log = RecordLog(spring)

    @Test
    fun aGlassAddedByADeviceThatLostTheAccountGroupDoesNotReplaceItsOlderOnes() {
        val phone = RecordDevice(log, "phone")
        val tablet = RecordDevice(log, "tablet")
        phone.write(WATER, MARCH, glass("a"))
        phone.write(WATER, MARCH, glass("b"))
        phone.send()
        tablet.read()

        phone.loseTheGroup()
        phone.write(WATER, MARCH, glass("c"))
        phone.send()
        tablet.repeatOwed()
        phone.read()

        assertEquals(listOf("a", "b", "c"), tablet.names())
        assertEquals(listOf("a", "b", "c"), phone.names())
    }
}
