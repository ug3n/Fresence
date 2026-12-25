package app.fresence.client.rooms

import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.model.RoomId
import fresence.local.v1.GroupRow
import fresence.local.v1.RemovedRow
import okio.ByteString

private const val REMOVED = "removed"

// The rooms an admin took this account out of, until the person has been told.
internal class Removals(private val store: MlsStore) {
    fun rows(group: ByteString, row: GroupRow?, event: LogEvent): List<RowWrite> {
        val name = event.kickedFrom?.takeIf { row?.leaving == false } ?: return emptyList()
        return listOf(RowWrite(REMOVED, group, RemovedRow.ADAPTER.encodeByteString(RemovedRow(name))))
    }

    fun cleared(group: ByteString) = RowWrite(REMOVED, group, null)

    fun dismiss(group: ByteString) = store.removeRow(REMOVED, group)

    // The group row outlives the commit until the group is forgotten: a removal shows once its room is gone.
    fun shown(held: Set<ByteString>): Map<RoomId, String> =
        store.rows(REMOVED).filterKeys { it !in held }.map { (id, row) -> RoomId(id) to RemovedRow.ADAPTER.decode(row).name }.toMap()
}
