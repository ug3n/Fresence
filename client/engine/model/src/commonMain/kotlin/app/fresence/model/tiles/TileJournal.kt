package app.fresence.model.tiles

import app.fresence.model.toInstant
import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.datetime.TimeZone
import okio.ByteString
import kotlin.math.abs
import kotlin.time.Instant

enum class JournalRefusal { TOO_LARGE, GONE, FRIEND_FULL, TILE_FULL, ACCOUNT_FULL }

sealed interface JournalAdded {
    data class Added(val id: ByteString) : JournalAdded

    data class Refused(val why: JournalRefusal) : JournalAdded
}

/** What the owner set for the records of a tile; [own] is the amount the program declares, [dayStarts] minutes after midnight. */
data class JournalSetup(val tapAdds: Double?, val own: Double?, val dayStarts: Int, val min: Double?, val max: Double?)

data class JournalSpec(
    val field: String,
    val default: Double,
    val step: Double,
    val label: String = "",
    val unit: String = "",
    val setup: JournalSetup? = null,
)

/** What the entries say by themselves, for a tile whose program cannot be read here. */
fun journalSpecOf(records: List<TileRecord>): JournalSpec? = records
    .sortedByDescending { it.at?.toInstant() }
    .firstNotNullOfOrNull { record ->
        record.fields.entries.firstNotNullOfOrNull { (name, value) -> value.number?.let { journalSpecOf(name, it) } }
    }

fun journalSpecOf(field: String, default: Double, label: String = "", unit: String = "") = JournalSpec(field, default, stepFor(default), label, unit)

private fun stepFor(value: Double): Double {
    val size = abs(value)
    return when {
        size >= 1000 -> 100.0
        size >= 100 -> 50.0
        size >= 20 -> 5.0
        size >= 1 || size == 0.0 -> 1.0
        else -> 0.1
    }
}

/** The records of the owner's tiles, as the journal of the app reads and writes them. */
interface TileJournal {
    /** Without the deleted ones. */
    fun records(tile: String): Flow<List<TileRecord>>

    fun spec(tile: String): Flow<JournalSpec?> = records(tile).map { journalSpecOf(it) }

    suspend fun add(tile: String, at: Instant, zone: TimeZone, fields: Map<String, FieldValue>): JournalAdded

    /** Changes only the fields named in [fields], null takes one away. */
    suspend fun edit(tile: String, id: ByteString, at: Instant, zone: TimeZone, fields: Map<String, FieldValue?>): JournalRefusal?

    suspend fun delete(tile: String, id: ByteString, zone: TimeZone): JournalRefusal?

    /** The records as a CSV file, without the deleted ones and those in [without]; null where none can be written. */
    suspend fun csv(tile: String, without: Set<ByteString>): String? = null
}

object NoTileJournal : TileJournal {
    override fun records(tile: String): Flow<List<TileRecord>> = flowOf(emptyList())

    override suspend fun add(tile: String, at: Instant, zone: TimeZone, fields: Map<String, FieldValue>): JournalAdded =
        JournalAdded.Refused(JournalRefusal.GONE)

    override suspend fun edit(tile: String, id: ByteString, at: Instant, zone: TimeZone, fields: Map<String, FieldValue?>): JournalRefusal = JournalRefusal.GONE

    override suspend fun delete(tile: String, id: ByteString, zone: TimeZone): JournalRefusal = JournalRefusal.GONE
}
