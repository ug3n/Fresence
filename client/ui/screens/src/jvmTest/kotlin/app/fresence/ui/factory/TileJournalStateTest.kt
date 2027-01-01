package app.fresence.ui.factory

import app.fresence.model.tiles.JournalAdded
import app.fresence.model.tiles.JournalRefusal
import app.fresence.model.tiles.JournalSetup
import app.fresence.model.tiles.JournalSpec
import app.fresence.model.tiles.TileJournal
import app.fresence.model.tiles.journalSpecOf
import app.fresence.model.toInstant
import app.fresence.model.toWire
import app.fresence.ui.platform.FileSaver
import app.fresence.ui.rooms.UndoShown
import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val NOW = Instant.parse("2027-01-01T09:40:00Z")

internal fun glass(id: String, at: String, ml: Double) = TileRecord(
    id = id.encodeUtf8(),
    at = Instant.parse(at).toWire(),
    zone = "UTC",
    fields = mapOf("ml" to FieldValue(number = ml)),
)

internal class Records(vararg held: TileRecord) : TileJournal {
    val held = MutableStateFlow(held.toList())
    val edits = mutableListOf<Map<String, FieldValue?>>()
    val deleted = mutableListOf<ByteString>()
    var refusal: JournalRefusal? = null
    var dayStarts = 0

    override fun records(tile: String): Flow<List<TileRecord>> = held

    override fun spec(tile: String): Flow<JournalSpec?> =
        held.map { journalSpecOf(it)?.copy(setup = JournalSetup(tapAdds = null, own = null, dayStarts, min = null, max = null)) }

    override suspend fun add(tile: String, at: Instant, zone: TimeZone, fields: Map<String, FieldValue>): JournalAdded {
        refusal?.let { return JournalAdded.Refused(it) }
        val id = "new${held.value.size}".encodeUtf8()
        held.update { it + TileRecord(id = id, at = at.toWire(), zone = zone.id, fields = fields) }
        return JournalAdded.Added(id)
    }

    override suspend fun edit(tile: String, id: ByteString, at: Instant, zone: TimeZone, fields: Map<String, FieldValue?>): JournalRefusal? {
        refusal?.let { return it }
        edits += fields
        held.update { all ->
            all.map { record ->
                if (record.id != id) return@map record
                record.copy(at = at.toWire(), fields = record.fields + fields.mapNotNull { (name, value) -> value?.let { name to it } })
            }
        }
        return null
    }

    override suspend fun delete(tile: String, id: ByteString, zone: TimeZone): JournalRefusal? {
        refusal?.let { return it }
        deleted += id
        held.update { all -> all.filterNot { it.id == id } }
        return null
    }

    override suspend fun csv(tile: String, without: Set<ByteString>): String = held.value.filterNot { it.id in without }.joinToString(",") { it.id.utf8() }
}

private object Stopped : Clock {
    override fun now() = NOW
}

private class Saves : FileSaver {
    val files = mutableListOf<Pair<String, String>>()
    var writes = true
    var dialog = CompletableDeferred(Unit)

    override suspend fun save(name: String, mime: String, bytes: ByteArray): Boolean {
        files += name to bytes.decodeToString()
        dialog.await()
        return writes
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TileJournalStateTest {
    private val records = Records(glass("morning", "2027-01-01T08:00:00Z", 250.0), glass("yesterday", "2026-12-31T19:15:00Z", 500.0))

    private fun TestScope.journal(): TileJournalState {
        val state = TileJournalState(records, "water", backgroundScope, Stopped) { TimeZone.UTC }
        backgroundScope.launch { state.follow() }
        runCurrent()
        return state
    }

    private fun TileJournalState.values() = days.orEmpty().map { day -> day.date to day.entries.map { it.value } }

    private val today = LocalDate(2027, 1, 1)
    private val yesterday = LocalDate(2026, 12, 31)

    private fun TileJournalState.entryOfYesterday() = days!!.single { it.date == yesterday }.entries.single()

    @Test
    fun entriesAreListedByDayNewestFirst() = runTest {
        assertEquals(listOf(today to listOf<Double?>(250.0), yesterday to listOf<Double?>(500.0)), journal().values())
    }

    @Test
    fun aRecordBeforeTheDayStartIsListedUnderTheDayBefore() = runTest {
        records.dayStarts = 4 * 60
        records.held.value = listOf(glass("night", "2027-01-01T01:30:00Z", 250.0), glass("morning", "2027-01-01T08:00:00Z", 500.0))

        assertEquals(listOf(today to listOf<Double?>(500.0), yesterday to listOf<Double?>(250.0)), journal().values())
    }

    @Test
    fun aWrongGlassOfYesterdayIsCorrectedAndKeepsItsMoment() = runTest {
        val journal = journal()
        val wrong = journal.entryOfYesterday()
        journal.edit(wrong)
        repeat(5) { journal.less() }
        journal.done()
        runCurrent()

        assertNull(journal.form)
        assertEquals(250.0, journal.entryOfYesterday().value)
        assertEquals(wrong.at, records.held.value.single { it.id == wrong.id }.at?.toInstant())
    }

    @Test
    fun doneWithNothingChangedWritesNothing() = runTest {
        val journal = journal()
        journal.edit(journal.entryOfYesterday())
        journal.done()
        runCurrent()

        assertNull(journal.form)
        assertEquals(emptyList(), records.edits)
    }

    @Test
    fun donePressedTwiceAddsOneEntry() = runTest {
        val journal = journal()
        journal.add()
        journal.done()
        journal.done()
        runCurrent()

        assertEquals(listOf<Double?>(250.0, 250.0), journal.values().first().second)
    }

    @Test
    fun aRefusedEntryStaysInTheForm() = runTest {
        val journal = journal()
        records.refusal = JournalRefusal.TILE_FULL
        journal.add()
        journal.more()
        journal.done()
        runCurrent()

        assertEquals(JournalRefusal.TILE_FULL, journal.refusal)
        assertEquals(300.0, journal.form?.value)
    }

    @Test
    fun aDeletedEntryIsWrittenOnlyWhenTheUndoIsGone() = runTest {
        val journal = journal()
        journal.edit(journal.entryOfYesterday())
        journal.delete()
        advanceTimeBy(UndoShown - 1.seconds)
        runCurrent()

        assertEquals(listOf(today), journal.days?.map { it.date })
        assertEquals(emptyList(), records.deleted)

        advanceTimeBy(2.seconds)
        runCurrent()

        assertEquals(listOf("yesterday".encodeUtf8()), records.deleted)
        assertNull(journal.undoable)
    }

    @Test
    fun anUndoneDeletionWritesNothing() = runTest {
        val journal = journal()
        journal.edit(journal.entryOfYesterday())
        journal.delete()
        journal.undo()
        journal.close()
        advanceTimeBy(UndoShown * 2)
        runCurrent()

        assertEquals(500.0, journal.entryOfYesterday().value)
        assertEquals(emptyList(), records.deleted)
    }

    @Test
    fun closingThePageWritesTheDeletion() = runTest {
        val journal = journal()
        journal.edit(journal.entryOfYesterday())
        journal.delete()
        journal.close()
        runCurrent()

        assertEquals(listOf("yesterday".encodeUtf8()), records.deleted)
    }

    @Test
    fun anEntryCanBeAddedAfterTheLastOneIsDeleted() = runTest {
        val journal = journal()
        records.held.value = emptyList()
        runCurrent()
        journal.add()

        assertEquals("ml", journal.spec?.field)
        assertEquals(250.0, journal.form?.value)
    }

    @Test
    fun theSavedFileLeavesOutAnEntryDeletedAMomentAgo() = runTest {
        val journal = journal()
        val saves = Saves()
        journal.edit(journal.entryOfYesterday())
        journal.delete()
        journal.export(saves)
        runCurrent()

        assertEquals(listOf("2027-01-01.csv" to "morning"), saves.files)
        assertFalse(journal.exportFailed)
    }

    @Test
    fun theFileIsNamedAfterTheTileWithoutWhatAFileNameCannotHold() = runTest {
        val state = TileJournalState(records, "water", backgroundScope, Stopped, name = { " Water: a/b?\n<1>. " }) { TimeZone.UTC }
        val saves = Saves()
        state.export(saves)
        runCurrent()

        assertEquals("Water a b 1 2027-01-01.csv", saves.files.single().first)
    }

    @Test
    fun exportPressedTwiceAsksForOneFile() = runTest {
        val journal = journal()
        val saves = Saves().apply { dialog = CompletableDeferred() }
        journal.export(saves)
        runCurrent()
        journal.export(saves)
        runCurrent()
        assertEquals(1, saves.files.size)

        saves.dialog.complete(Unit)
        runCurrent()
        journal.export(saves)
        runCurrent()

        assertEquals(2, saves.files.size)
    }

    @Test
    fun aFileThatWasNotWrittenIsToldUntilTheNextTry() = runTest {
        val journal = journal()
        val saves = Saves().apply { writes = false }
        journal.export(saves)
        runCurrent()
        assertTrue(journal.exportFailed)

        saves.writes = true
        journal.export(saves)
        runCurrent()

        assertFalse(journal.exportFailed)
    }

    @Test
    fun anEmptyJournalHasNothingToExport() = runTest {
        val journal = journal()
        assertTrue(journal.exportable)

        records.held.value = emptyList()
        runCurrent()

        assertFalse(journal.exportable)
    }
}
