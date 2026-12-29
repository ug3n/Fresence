package app.fresence.client.rooms

import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.mls.WelcomeView
import fresence.local.v1.GroupRow
import fresence.local.v1.OpenJoin
import fresence.local.v1.ReplacedLeaveRow
import okio.ByteString

private const val REPLACED_LEAVE = "replaced_leave"

// The leaves stored on a leaf that a commit replaced. Only the Welcome of that commit goes on with one: a later one is
// the person back in the room.
internal class ReplacedLeaves(private val store: MlsStore) {
    fun rows(group: ByteString, row: GroupRow?, event: LogEvent): List<RowWrite> {
        val epoch = event.leafReplacedAt?.takeIf { row?.leaving == true && !row.withdrawn } ?: return emptyList()
        return listOf(RowWrite(REPLACED_LEAVE, group, ReplacedLeaveRow.ADAPTER.encodeByteString(ReplacedLeaveRow(epoch))))
    }

    fun cleared(group: ByteString) = RowWrite(REPLACED_LEAVE, group, null)

    fun goesOn(group: ByteString, welcome: WelcomeView?, open: OpenJoin?): Boolean {
        val left = store.row(REPLACED_LEAVE, group)?.let { ReplacedLeaveRow.ADAPTER.decode(it).epoch }
        return left != null && left == welcome?.epoch?.toLong() && open?.withdrawn != false
    }
}
