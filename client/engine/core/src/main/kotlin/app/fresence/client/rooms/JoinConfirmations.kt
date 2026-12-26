package app.fresence.client.rooms

import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import com.squareup.wire.GrpcCall
import fresence.local.v1.UnconfirmedJoinRow
import fresence.rooms.v1.AckWelcomesRequest
import fresence.rooms.v1.RoomServiceClient
import okio.ByteString

private const val UNCONFIRMED = "unconfirmed"

// The server refuses a write of a device until it has the ack of its Welcome, and that call may be lost. The row of a
// join stays until an ack is answered, so a write sends the ack again first. No lock: a repeated ack changes nothing, and
// a newer Welcome of the group keeps its row.
class JoinConfirmations(private val rooms: RoomServiceClient, private val store: MlsStore) {
    fun joined(group: ByteString, welcome: Long) = RowWrite(UNCONFIRMED, group, UnconfirmedJoinRow.ADAPTER.encodeByteString(UnconfirmedJoinRow(welcome)))

    fun forgotten(group: ByteString) = RowWrite(UNCONFIRMED, group, null)

    suspend fun confirm(group: ByteString) {
        val row = store.row(UNCONFIRMED, group) ?: return
        rooms.AckWelcomes().execute(AckWelcomesRequest(joined_ids = listOf(welcomeOf(row))))
        store.removeRow(UNCONFIRMED, group, holding = row)
    }

    fun acked(welcomes: List<Long>) = store.rows(UNCONFIRMED).forEach { (group, row) ->
        if (welcomeOf(row) in welcomes) store.removeRow(UNCONFIRMED, group, holding = row)
    }

    private fun welcomeOf(row: ByteString) = UnconfirmedJoinRow.ADAPTER.decode(row).welcome_id
}

class GatedRoomService(private val real: RoomServiceClient, store: MlsStore) : RoomServiceClient by real {
    val joins = JoinConfirmations(real, store)

    override fun SendMessage() = real.SendMessage().confirming { it.group_id }

    override fun SendCommit() = real.SendCommit().confirming { it.group_id }

    override fun RegisterInvite() = real.RegisterInvite().confirming { it.group_id }

    override fun RevokeInvite() = real.RevokeInvite().confirming { it.group_id }

    override fun RefuseJoin() = real.RefuseJoin().confirming { it.group_id }

    private fun <Q : Any, R : Any> GrpcCall<Q, R>.confirming(groupOf: (Q) -> ByteString): GrpcCall<Q, R> {
        val call = this
        return object : GrpcCall<Q, R> by call {
            override suspend fun execute(request: Q): R {
                joins.confirm(groupOf(request))
                return call.execute(request)
            }
        }
    }
}
