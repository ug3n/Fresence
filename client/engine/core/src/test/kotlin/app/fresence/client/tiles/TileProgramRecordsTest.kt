package app.fresence.client.tiles

import app.fresence.model.tiles.JournalAdded
import app.fresence.model.tiles.JournalSpec
import app.fresence.model.tiles.NoTileJournal
import app.fresence.model.tiles.TileJournal
import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val NOON = Instant.parse("2026-12-22T12:00:00Z")

private val WATER = """
    tile({ api: 2, name: 'Water',
      record: { ml: { type: 'number', label: 'Volume', unit: 'ml', value: 250 } },
      on: { drink: { label: '+ glass', add: t => ({ ml: 250 + 10 * t.today.length }) } },
      sample: { records: [{ ml: 40 }] },
      moments: t => [t.nextDay],
      render: t => [text('today=' + sum(t.today, 'ml') + ';all=' + t.records.length + ';', 36, 36, 20)],
    });
""".trimIndent()

private class Kept : TileJournal by NoTileJournal {
    val held = MutableStateFlow(emptyList<TileRecord>())

    override fun records(tile: String): Flow<List<TileRecord>> = held

    override suspend fun add(tile: String, at: Instant, zone: TimeZone, fields: Map<String, FieldValue>): JournalAdded {
        val id = "${held.value.size}"
        held.update { it + record(id, at, fields) }
        return JournalAdded.Added(id.encodeUtf8())
    }
}

private fun record(id: String, at: Instant, fields: Map<String, FieldValue>) =
    TileRecord(id = id.encodeUtf8(), at = at.toJavaInstant(), zone = "UTC", fields = fields)

class TileProgramRecordsTest {
    private val journal = Kept()

    @Test
    fun anEmptyJournalTakesItsFieldUnitAndAmountFromTheProgram() = runTest {
        val declared = TileAsks({ WATER }, { null }, journal, { NOON }, { TimeZone.UTC }, newApi = true).declaration("t")!!

        assertEquals(JournalSpec("ml", 250.0, 50.0, "Volume", "ml"), declared.journalSpec(tapAdds = null, records = emptyList()))
        assertEquals(330.0, declared.journalSpec(tapAdds = 330.0, records = emptyList())?.default)
    }
    private val runner = TileRunner("t", WATER, newApi = true)
    private val asks = TileAsks({ WATER }, { null }, journal, { NOON }, { TimeZone.UTC }, newApi = true)

    private suspend fun input(at: Instant = NOON): TileInput {
        val declared = assertIs<TileResult.Ok<TileDeclaration>>(runner.describe(at.toEpochMilliseconds())).value
        return TileInput(
            cols = 1,
            rows = 1,
            now = at.toEpochMilliseconds(),
            records = declared.recordEntries(journal.held.value),
            dayStart = dayStart(at, TimeZone.UTC).toEpochMilliseconds(),
            nextDay = nextDayStart(at, TimeZone.UTC).toEpochMilliseconds(),
        )
    }

    private suspend fun drawn(input: TileInput) = runner.render(input).let { assertIs<TileResult.Ok<*>>(it).value.toString() }

    @Test
    fun twoTapsAddTwoRecordsAndTheDrawingSumsThem() = runTest {
        assertIs<OwnAct.Added>(asks.tap("t", "drink", null))
        assertIs<OwnAct.Added>(asks.tap("t", "drink", null))

        assertContains(drawn(input()), "today=510;all=2;")
    }

    @Test
    fun withNoRecordsTheSampleIsNotDrawn() = runTest {
        assertContains(drawn(input()), "today=0;all=0;")
    }

    @Test
    fun yesterdaysRecordIsNotInToday() = runTest {
        journal.held.value = listOf(
            record("old", NOON - 1.days, mapOf("ml" to FieldValue(number = 900.0))),
            record("new", NOON, mapOf("ml" to FieldValue(number = 250.0))),
        )

        assertContains(drawn(input()), "today=250;all=2;")
    }

    @Test
    fun todayIsEmptyAtTheMomentTheProgramNamesAtMidnight() = runTest {
        asks.tap("t", "drink", null)
        val midnight = Instant.parse("2026-12-23T00:00:00Z")

        assertEquals(TileResult.Ok(listOf(midnight.toEpochMilliseconds())), runner.moments(input()))
        assertContains(drawn(input(midnight)), "today=0;all=1;")
    }

    @Test
    fun aDayThatStartsAtFourHoldsTheNightBeforeIt() {
        val night = Instant.parse("2026-12-23T02:00:00Z")

        assertEquals(Instant.parse("2026-12-22T04:00:00Z"), dayStart(night, TimeZone.UTC, 240))
        assertEquals(Instant.parse("2026-12-23T04:00:00Z"), nextDayStart(night, TimeZone.UTC, 240))
    }
}
