package app.fresence.client

import app.fresence.client.tiles.records.RecordRefusal
import app.fresence.client.tiles.records.TileRecordBook
import app.fresence.model.tiles.JournalAdded
import app.fresence.model.tiles.JournalRefusal
import app.fresence.model.tiles.JournalSpec
import app.fresence.model.tiles.TileJournal
import app.fresence.model.tiles.journalSpecOf
import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.TimeZone
import okio.ByteString
import kotlin.time.Instant

internal class OwnTileJournal(
    private val book: TileRecordBook,
    private val declared: (tile: String, records: Flow<List<TileRecord>>) -> Flow<JournalSpec?> = { _, _ -> flowOf(null) },
) : TileJournal {
    override fun records(tile: String): Flow<List<TileRecord>> = book.records(tile)

    override fun spec(tile: String): Flow<JournalSpec?> = combine(declared(tile, records(tile)), records(tile)) { spec, held ->
        spec ?: journalSpecOf(held)
    }

    override suspend fun add(tile: String, at: Instant, zone: TimeZone, fields: Map<String, FieldValue>): JournalAdded {
        val id = book.newId()
        return book.add(tile, at, zone, fields, id)?.let { JournalAdded.Refused(it.shown()) } ?: JournalAdded.Added(id)
    }

    override suspend fun edit(tile: String, id: ByteString, at: Instant, zone: TimeZone, fields: Map<String, FieldValue?>): JournalRefusal? =
        book.edit(tile, id, at, zone, fields)?.shown()

    override suspend fun delete(tile: String, id: ByteString, zone: TimeZone): JournalRefusal? = book.delete(tile, id, zone)?.shown()
}

private fun RecordRefusal.shown(): JournalRefusal = when (this) {
    RecordRefusal.TOO_LARGE -> JournalRefusal.TOO_LARGE
    RecordRefusal.GONE -> JournalRefusal.GONE
    RecordRefusal.FRIEND_FULL -> JournalRefusal.FRIEND_FULL
    RecordRefusal.TILE_FULL -> JournalRefusal.TILE_FULL
    RecordRefusal.ACCOUNT_FULL -> JournalRefusal.ACCOUNT_FULL
}
