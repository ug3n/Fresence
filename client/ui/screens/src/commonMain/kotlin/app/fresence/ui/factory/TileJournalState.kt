package app.fresence.ui.factory

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.model.tiles.JournalAdded
import app.fresence.model.tiles.JournalRefusal
import app.fresence.model.tiles.JournalSpec
import app.fresence.model.tiles.TileJournal
import app.fresence.model.toInstant
import app.fresence.ui.platform.FileSaver
import app.fresence.ui.rooms.UndoWindow
import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import okio.ByteString
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Instant

private const val PRECISION = 1000.0
private const val CSV_MIME = "text/csv"
private const val FILE_NAME_TILE = 80
private const val NOT_IN_FILE_NAMES = "\\/:*?\"<>|"
private val SPACES = Regex("\\s+")

internal data class JournalEntry(val id: ByteString, val value: Double?, val at: Instant, val zone: TimeZone) {
    val local: LocalDateTime get() = at.toLocalDateTime(zone)
}

internal data class JournalDay(val date: LocalDate, val entries: List<JournalEntry>)

internal data class JournalForm(val entry: JournalEntry?, val value: Double, val date: LocalDate, val time: LocalTime)

/**
 * A deleted entry leaves the list at once and is written only when its [UndoWindow] lapses, another is deleted
 * or the page [close]s. [scope] has to outlive the page.
 */
@Stable
internal class TileJournalState(
    private val journal: TileJournal,
    private val tile: String,
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val name: () -> String = { "" },
    private val zone: () -> TimeZone,
) {
    var spec by mutableStateOf<JournalSpec?>(null)
        private set

    private var records by mutableStateOf<List<TileRecord>?>(null)
    private var deleted by mutableStateOf(emptySet<ByteString>())

    val days: List<JournalDay>? by derivedStateOf {
        records?.filterNot { it.id in deleted }
            ?.map(::entryOf)
            ?.sortedByDescending { it.at }
            ?.groupBy { dayOf(it.local) }
            ?.map { (date, entries) -> JournalDay(date, entries) }
            ?.sortedByDescending { it.date }
    }

    fun dayOf(moment: LocalDateTime): LocalDate {
        val startMinute = spec?.setup?.dayStarts ?: 0
        val beforeStart = moment.hour * 60 + moment.minute < startMinute
        return if (beforeStart) moment.date.minus(1, DateTimeUnit.DAY) else moment.date
    }

    var form by mutableStateOf<JournalForm?>(null)
        private set

    private var opened: JournalForm? = null

    var refusal by mutableStateOf<JournalRefusal?>(null)
        private set

    var undoable by mutableStateOf<ByteString?>(null)
        private set

    val exportable: Boolean get() = !days.isNullOrEmpty()

    var exportFailed by mutableStateOf(false)
        private set

    private val window = UndoWindow(scope)
    private var saving = false
    private var exporting = false

    suspend fun follow(): Unit = coroutineScope {
        // Kept after the last entry is gone, so one can still be added.
        launch { journal.spec(tile).collect { if (it != null) spec = it } }
        journal.records(tile).collect { records = it }
    }

    fun add() {
        val spec = spec ?: return
        val now = clock.now().toLocalDateTime(zone())
        open(JournalForm(null, spec.default, now.date, LocalTime(now.hour, now.minute)))
    }

    fun edit(entry: JournalEntry) {
        val spec = spec ?: return
        val local = entry.local
        open(JournalForm(entry, entry.value ?: spec.default, local.date, LocalTime(local.hour, local.minute)))
    }

    private fun open(next: JournalForm) {
        opened = next
        form = next
        refusal = null
        exportFailed = false
    }

    fun less() = step(-1)

    fun more() = step(1)

    private fun step(by: Int) {
        val shown = form ?: return
        val next = ((shown.value + by * (spec ?: return).step) * PRECISION).roundToLong() / PRECISION
        form = shown.copy(value = if (shown.value >= 0) next.coerceAtLeast(0.0) else next)
    }

    fun moment(date: LocalDate, time: LocalTime) {
        form = form?.copy(date = date, time = time)
    }

    fun dismiss() {
        form = null
        refusal = null
    }

    fun done() {
        val asked = form ?: return
        val from = opened ?: return
        val field = (spec ?: return).field
        if (saving) return
        val entry = asked.entry
        if (entry != null && asked == from) return dismiss()
        val moved = asked.date != from.date || asked.time != from.time
        val value = FieldValue(number = asked.value)
        saving = true
        scope.launch {
            try {
                refusal = if (entry == null) {
                    val here = zone()
                    (journal.add(tile, asked.date.atTime(asked.time).toInstant(here), here, mapOf(field to value)) as? JournalAdded.Refused)?.why
                } else {
                    val at = if (moved) asked.date.atTime(asked.time).toInstant(entry.zone) else entry.at
                    val fields = if (asked.value != from.value) mapOf(field to value) else emptyMap()
                    journal.edit(tile, entry.id, at, entry.zone, fields)
                }
                if (refusal == null && form === asked) form = null
            } finally {
                saving = false
            }
        }
    }

    fun delete() {
        val entry = form?.entry ?: return
        dismiss()
        close()
        deleted += entry.id
        undoable = entry.id
        window.restart(::close)
    }

    fun undo() {
        val id = undoable ?: return
        window.stop()
        undoable = null
        deleted -= id
    }

    fun close() {
        val id = undoable ?: return
        undoable = null
        window.stop()
        scope.launch {
            withContext(NonCancellable) {
                journal.delete(tile, id, zone())?.let {
                    deleted -= id
                    refusal = it
                }
            }
        }
    }

    fun export(saver: FileSaver) {
        if (exporting) return
        exporting = true
        exportFailed = false
        scope.launch {
            try {
                val csv = journal.csv(tile, deleted)
                exportFailed = csv == null || !saver.save(fileName(), CSV_MIME, csv.encodeToByteArray())
            } finally {
                exporting = false
            }
        }
    }

    private fun fileName(): String {
        val tileName = name()
            .map { if (it in NOT_IN_FILE_NAMES || it.isISOControl()) ' ' else it }
            .joinToString("")
            .replace(SPACES, " ")
            .take(FILE_NAME_TILE)
            .dropLastWhile { it.isHighSurrogate() }
            .trim(' ', '.')
        val today = clock.now().toLocalDateTime(zone()).date
        return "$tileName $today".trim() + ".csv"
    }

    private fun entryOf(record: TileRecord): JournalEntry = JournalEntry(
        record.id,
        spec?.let { record.fields[it.field]?.number },
        record.at?.toInstant() ?: Instant.DISTANT_PAST,
        zoneNamed(record.zone),
    )

    private fun zoneNamed(id: String): TimeZone = try {
        TimeZone.of(id)
    } catch (_: IllegalTimeZoneException) {
        zone()
    }
}
