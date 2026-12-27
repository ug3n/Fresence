package app.fresence.client.rooms

import app.fresence.client.crypto.instantOf
import app.fresence.client.runtime.CoreClock
import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.model.MAX_INVITE_DAYS
import fresence.local.v1.AskedInviter
import fresence.local.v1.AskedRow
import fresence.local.v1.GroupRow
import fresence.local.v1.OpenJoin
import okio.ByteString
import kotlin.time.Duration.Companion.days

private const val ASKED = "asked"

// The longest life of a Welcome is LogRetention of the server.
private val ASK_LIVES = MAX_INVITE_DAYS.days + 90.days

// Whom this device asked into a room. A live entry's Welcome joins, an ended one's is taken only to leave: refused, it
// would leave a member nobody can reach.
internal class AskedInviters(private val store: MlsStore, private val clock: CoreClock) {
    fun row(group: ByteString): ByteString? = store.row(ASKED, group)

    fun restored(group: ByteString, row: ByteString?) = RowWrite(ASKED, group, row)

    // The open join counts whatever the clock says, and a build without this row kept nothing else.
    fun of(group: ByteString, open: OpenJoin?): List<AskedInviter> {
        val kept = store.asked(group).filter { clock.now() < instantOf(checkNotNull(it.asked_at)) + ASK_LIVES }
        return if (open == null) kept else kept.with(open.asked())
    }

    fun asking(group: ByteString, open: OpenJoin, replaced: OpenJoin?): RowWrite = askedRow(group, of(group, replaced).with(open.asked()))

    fun joined(group: ByteString, asked: List<AskedInviter>, wanted: Boolean): RowWrite =
        askedRow(group, if (wanted) asked.map { it.copy(ended = false) } else asked)

    fun ended(group: ByteString): RowWrite = store.endedAsks(group)

    // A device already leaving may have asked again since: the end of that leave says nothing about the new ask.
    fun rows(group: ByteString, row: GroupRow?, event: LogEvent): List<RowWrite> =
        if (event.leafGone && row?.leaving == false) listOf(ended(group)) else emptyList()
}

internal fun MlsStore.endedAsks(group: ByteString): RowWrite = askedRow(group, asked(group).map { it.copy(ended = true) })

private fun MlsStore.asked(group: ByteString): List<AskedInviter> = row(ASKED, group)?.let { AskedRow.ADAPTER.decode(it).inviters }.orEmpty()

private fun askedRow(group: ByteString, asked: List<AskedInviter>) =
    RowWrite(ASKED, group, asked.takeIf { it.isNotEmpty() }?.let { AskedRow.ADAPTER.encodeByteString(AskedRow(it)) })

private fun OpenJoin.asked() = AskedInviter(inviter_account, inviter_name, asked_at, withdrawn)

private fun List<AskedInviter>.with(one: AskedInviter) = filter { it.account != one.account } + one
