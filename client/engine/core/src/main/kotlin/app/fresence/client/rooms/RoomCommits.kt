package app.fresence.client.rooms

import app.fresence.client.crypto.Committed
import app.fresence.client.identity.Addressed
import app.fresence.client.identity.CommitTransport
import app.fresence.client.identity.dropsCommit
import app.fresence.client.identity.waitsOut
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.commitRefused
import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.model.ClientError
import fresence.rooms.v1.DeviceRef
import fresence.rooms.v1.Meta
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.WelcomeSend
import kotlinx.coroutines.delay
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration.Companion.seconds

private const val SEND_ATTEMPTS = 4
private const val OFFLINE_ATTEMPTS = 2
private const val PENDING = "pending"
private val DEFAULT_RETRY_AFTER = 1.seconds

// The request of a commit is a store row written in the same file write as the commit, and SendCommit posts that row. The
// row stays until the log shows the commit or the DS answers a refusal that stored nothing, and the caller drops it with the pending commit; a lost reply is an exception and the next pass
// sends the same bytes again, which the DS answers as the original.
class RoomCommits(private val rooms: GatedRoomService, private val session: Session, private val store: MlsStore) : CommitTransport {
    override fun stage(groupId: ByteArray, welcomeFor: List<Addressed>, removed: List<DeviceRef>): (Committed) -> List<RowWrite> = { committed ->
        val welcome = committed.welcome?.toByteString()
        val request = SendCommitRequest(
            group_id = groupId.toByteString(),
            epoch = committed.epoch,
            commit = committed.commit.toByteString(),
            welcomes = welcome?.let { w ->
                welcomeFor.map { WelcomeSend(DeviceRef(it.account.toByteString(), it.device.bytes), it.keyPackageRef.toByteString(), w) }
            }.orEmpty(),
            meta = Meta(added = welcomeFor.map { DeviceRef(it.account.toByteString(), it.device.bytes) }, removed = removed),
        )
        listOf(RowWrite(PENDING, groupId.toByteString(), SendCommitRequest.ADAPTER.encodeByteString(request)))
    }

    override suspend fun send(groupId: ByteArray): Boolean {
        val id = groupId.toByteString()
        val request = SendCommitRequest.ADAPTER.decode(checkNotNull(store.row(PENDING, id)) { "no staged commit" })
        var attempt = 0
        var offline = 0
        var inDoubt = false
        while (true) {
            try {
                session.write { rooms.SendCommit().execute(request) }
                return true
            } catch (e: ClientError.Offline) {
                inDoubt = true
                if (++offline >= OFFLINE_ATTEMPTS) throw e
            } catch (e: ClientError.NotSent) {
                if (++offline >= OFFLINE_ATTEMPTS) throw if (inDoubt) ClientError.Offline else e
            } catch (e: ClientError) {
                when {
                    e.waitsOut() -> {
                        if (++attempt >= SEND_ATTEMPTS) throw e
                        delay((e as ClientError.Limit).retryAfter ?: DEFAULT_RETRY_AFTER)
                    }
                    e.dropsCommit() || !e.commitRefused() -> throw e
                    else -> return false
                }
            }
        }
    }

    override fun unstage(groupId: ByteArray) = listOf(RowWrite(PENDING, groupId.toByteString(), null))
}
