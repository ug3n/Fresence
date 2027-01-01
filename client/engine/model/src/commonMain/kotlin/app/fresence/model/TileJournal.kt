package app.fresence.model

import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.TimeZone
import okio.ByteString
import kotlin.time.Instant

enum class JournalRefusal { TOO_LARGE, GONE, FRIEND_FULL, TILE_FULL, ACCOUNT_FULL }

/** The records of the owner's tiles, as the journal of the app reads and writes them. */
interface TileJournal {
    /** Without the deleted ones. */
    fun records(tile: String): Flow<List<TileRecord>>

    suspend fun add(tile: String, at: Instant, zone: TimeZone, fields: Map<String, FieldValue>): JournalRefusal?

    /** Changes only the fields named in [fields], null takes one away. */
    suspend fun edit(tile: String, id: ByteString, at: Instant, zone: TimeZone, fields: Map<String, FieldValue?>): JournalRefusal?

    suspend fun delete(tile: String, id: ByteString, zone: TimeZone): JournalRefusal?
}

object NoTileJournal : TileJournal {
    override fun records(tile: String): Flow<List<TileRecord>> = flowOf(emptyList())

    override suspend fun add(tile: String, at: Instant, zone: TimeZone, fields: Map<String, FieldValue>): JournalRefusal = JournalRefusal.GONE

    override suspend fun edit(tile: String, id: ByteString, at: Instant, zone: TimeZone, fields: Map<String, FieldValue?>): JournalRefusal = JournalRefusal.GONE

    override suspend fun delete(tile: String, id: ByteString, zone: TimeZone): JournalRefusal = JournalRefusal.GONE
}
