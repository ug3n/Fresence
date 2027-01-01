package app.fresence.client

import app.fresence.model.tiles.journalSpecOf
import fresence.content.v1.Date
import fresence.content.v1.FieldValue
import fresence.content.v1.TilePlace
import fresence.content.v1.TileRecord
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private const val ZONE = "Europe/Moscow"

class JournalCsvTest {
    @Test
    fun aRowHasTheLocalMomentTheFriendAndAColumnPerFieldOldestFirst() {
        val records = listOf(
            record("2026-03-02T21:05:00Z", "ml" to FieldValue(number = 250.0), "note" to FieldValue(text = "tea")),
            record(
                "2026-03-01T09:00:00Z",
                "ml" to FieldValue(number = -5.5),
                "day" to FieldValue(date = Date(2026, 4, 9)),
                "where" to FieldValue(place = TilePlace(name = "Home")),
                by = "bo",
            ),
        )

        assertEquals(
            listOf(
                "date,time,who,Volume (ml),day,note,where",
                "2026-03-01,12:00,Bo,-5.5,2026-04-09,,Home",
                "2026-03-03,00:05,,250,,tea,",
            ),
            lines(records),
        )
    }

    @Test
    fun aCommaAQuoteAndANewlineStayInsideTheirCell() {
        val records = listOf(record("2026-03-01T09:00:00Z", "note" to FieldValue(text = "a, \"b\"\nc")))

        assertEquals("date,time,who,note\r\n2026-03-01,12:00,,\"a, \"\"b\"\"\nc\"\r\n", csv(records).removePrefix("\uFEFF"))
    }

    @Test
    fun aTextThatASpreadsheetWouldRunIsEscapedAndANumberIsNot() {
        val typed = listOf("=1+1", "+7", "-x", "@a")
        val records = typed.mapIndexed { at, text ->
            record("2026-03-01T09:0$at:00Z", "ml" to FieldValue(number = -1.0), "note" to FieldValue(text = text), by = "eq")
        }

        assertEquals(
            typed.mapIndexed { at, text -> "2026-03-01,12:0$at,'=Eq,-1,'$text" },
            lines(records).drop(1),
        )
    }

    @Test
    fun aHugeOrTinyNumberIsWrittenWithoutAnExponent() {
        val typed = listOf(1.5e7, -2.5e-5, 1e21, -0.0)
        val records = typed.mapIndexed { at, number -> record("2026-03-01T09:0$at:00Z", "ml" to FieldValue(number = number)) }

        assertEquals(
            listOf("15000000", "-0.000025", "1000000000000000000000", "0"),
            lines(records).drop(1).map { it.substringAfterLast(',') },
        )
    }

    @Test
    fun aDeletedRecordIsLeftOut() {
        val records = listOf(
            record("2026-03-01T09:00:00Z", "ml" to FieldValue(number = 1.0)),
            record("2026-03-01T10:00:00Z", "ml" to FieldValue(number = 2.0)).copy(deleted = true),
        )

        assertEquals(listOf("date,time,who,Volume (ml)", "2026-03-01,12:00,,1"), lines(records))
    }

    private fun record(at: String, vararg fields: Pair<String, FieldValue>, by: String = "") = TileRecord(
        id = at.encodeUtf8(),
        at = Instant.parse(at).toJavaInstant(),
        zone = ZONE,
        by_ = by.encodeUtf8(),
        fields = mapOf(*fields),
    )

    private fun csv(records: List<TileRecord>) = journalCsv(records, journalSpecOf("ml", 250.0, "Volume", "ml")) { record ->
        mapOf("bo" to "Bo", "eq" to "=Eq")[record.by_.utf8()].orEmpty()
    }

    private fun lines(records: List<TileRecord>) = csv(records).removePrefix("\uFEFF").removeSuffix("\r\n").split("\r\n")
}
