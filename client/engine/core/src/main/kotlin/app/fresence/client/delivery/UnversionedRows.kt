package app.fresence.client.delivery

import app.fresence.client.runtime.Logger
import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.protocol.decodeUntrusted
import fresence.content.v1.Content
import fresence.local.v1.StoredObject
import okio.Buffer
import okio.ByteString
import java.io.IOException
import java.time.Instant

private const val UNVERSIONED = "content"
private const val FOUR_NUMBERS = 4L * Long.SIZE_BYTES

/**
 * Moves the rows of builds up to 2026-12 (#767) into `StoredObject` rows of `kind`, in one transaction. They held bare
 * numbers before the content, two or four, with no mark of which. A row that does not read is dropped.
 */
internal fun MlsStore.moveUnversionedRows(kind: String, log: Logger) {
    val moves = rows(UNVERSIONED).flatMap { (id, row) ->
        val stored = try {
            unversioned(row)
        } catch (e: IOException) {
            log.warn("content_row_unreadable", cause = e)
            null
        }
        listOfNotNull(stored?.let { RowWrite(kind, id, it.encodeByteString()) }, RowWrite(UNVERSIONED, id, null))
    }
    writeRows(moves)
}

private fun unversioned(row: ByteString): StoredObject {
    val input = Buffer().write(row)
    val seq = input.readLong()
    val receivedAt = Instant.ofEpochMilli(input.readLong())
    val carriesFirst = row.size >= FOUR_NUMBERS && input.peek().readLong() in 0..seq
    return StoredObject(
        seq = seq,
        received_at = receivedAt,
        first_seq = if (carriesFirst) input.readLong() else seq,
        first_received_at = if (carriesFirst) Instant.ofEpochMilli(input.readLong()) else receivedAt,
        content = Content.ADAPTER.decodeUntrusted(input.readByteString()),
    )
}
