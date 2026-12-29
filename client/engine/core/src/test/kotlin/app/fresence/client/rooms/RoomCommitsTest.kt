package app.fresence.client.rooms

import app.fresence.client.RecordingLogger
import app.fresence.client.SeededRunner
import app.fresence.client.TestClock
import app.fresence.client.TestEpoch
import app.fresence.client.aesKey
import app.fresence.client.crypto.Committed
import app.fresence.client.identity.Addressed
import app.fresence.client.rpc.KeyStoreSigner
import app.fresence.client.rpc.RequestNotSent
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.TokenCache
import app.fresence.client.rpc.fromHttp
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.store.MlsStore
import app.fresence.client.store.Stores
import app.fresence.client.tempDir
import app.fresence.client.testDispatcher
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.GoneReason
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.identity.v1.SessionServiceClient
import fresence.rooms.v1.DeviceRef
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.runner.RunWith
import java.io.IOException
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.hours

private val GROUP = "group".encodeToByteArray()

private inline fun <reified T : Any> unused(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
    error("unexpected ${method.name}")
} as T

private class Staging(val commits: RoomCommits, val store: MlsStore) {
    fun pending(): ByteString? = store.row("pending", GROUP.toByteString())

    fun requestOf(removed: List<DeviceRef>, added: List<Addressed> = emptyList()): SendCommitRequest {
        store.writeRows(commits.stage(GROUP, added, removed)(Committed(byteArrayOf(1), null, 4)))
        return SendCommitRequest.ADAPTER.decode(checkNotNull(store.row("pending", GROUP.toByteString())))
    }
}

private fun TestScope.staging(rooms: RoomServiceClient = unused<RoomServiceClient>()): Staging {
    val dispatcher = testDispatcher()
    val env = CoreEnv(
        scope = backgroundScope + dispatcher,
        dispatchers = CoreDispatchers.of(dispatcher),
        clock = TestClock(testScheduler),
        log = RecordingLogger(),
    )
    val stores = Stores.open(env, tempDir(), key = aesKey().let { key -> { key } })
    val tokens = TokenCache(env.clock).also { it.set("t", TestEpoch + 1.hours, issuedAt = TestEpoch) }
    val session = Session(env, unused<SessionServiceClient>(), stores.keys, "http://127.0.0.1:1", KeyStoreSigner(stores.keys), tokens)
    return Staging(RoomCommits(GatedRoomService(rooms, stores.mls), session, stores.mls), stores.mls)
}

private typealias CommitCall = GrpcCall<SendCommitRequest, SendCommitResponse>

private fun answering(error: Throwable) = answering { error }

private fun answering(next: () -> Throwable): RoomServiceClient = object : RoomServiceClient by unused<RoomServiceClient>() {
    override fun SendCommit(): CommitCall = object : CommitCall by unused<CommitCall>() {
        override suspend fun execute(request: SendCommitRequest): SendCommitResponse = throw next()
    }
}

private fun answer(status: GrpcStatus, reason: String, metadata: Map<String, String> = emptyMap()): GrpcException {
    val info = AnyMessage.pack(ErrorInfo(reason = reason, domain = "fresence", metadata = metadata))
    return GrpcException(status, "message", Status(code = status.code, details = listOf(info)).encode(), null)
}

@RunWith(SeededRunner::class)
class RoomCommitsTest {
    private suspend fun TestScope.sendAfter(error: Throwable, rethrown: ClientError? = null) {
        val staging = staging(answering(error))
        staging.requestOf(emptyList())
        if (rethrown != null) {
            assertEquals(rethrown, assertFailsWith<ClientError> { staging.commits.send(GROUP) })
        } else {
            assertEquals(false, staging.commits.send(GROUP))
        }
        assertNotNull(staging.pending())
    }

    @Test
    fun aRemovedDevicesCommitIsDroppedNotRethrown() = runTest {
        sendAfter(answer(GrpcStatus.PERMISSION_DENIED, "device_removed"))
    }

    @Test
    fun aCommitRefusedWithAReasonTheClientNeverSawIsDropped() = runTest {
        sendAfter(answer(GrpcStatus.PERMISSION_DENIED, "some_new_reason"))
    }

    @Test
    fun aProxyForbiddenKeepsTheStagedCommit() = runTest {
        sendAfter(fromHttp(403), fromHttp(403))
    }

    @Test
    fun aPermissionDeniedWithoutAReasonKeepsTheStagedCommit() = runTest {
        sendAfter(answer(GrpcStatus.PERMISSION_DENIED, ""), ClientError.NotAllowed("denied"))
    }

    @Test
    fun aMalformedCommitRefusedAsNotAllowedIsDropped() = runTest {
        sendAfter(answer(GrpcStatus.PERMISSION_DENIED, "malformed"))
    }

    @Test
    fun aCommitOfAGroupTheDeviceLeftIsDropped() = runTest {
        sendAfter(answer(GrpcStatus.NOT_FOUND, "group_not_found"))
    }

    @Test
    fun aCommitOfAStaleEpochIsDropped() = runTest {
        sendAfter(answer(GrpcStatus.ABORTED, "epoch_moved"))
    }

    @Test
    fun aCommitRefusedByAFinalLimitReportsTheLimit() = runTest {
        sendAfter(answer(GrpcStatus.RESOURCE_EXHAUSTED, "room_log_quota"), ClientError.Limit("room_log_quota", null))
    }

    @Test
    fun aCommitOfAnUnlinkedAccountReportsTheLimit() = runTest {
        sendAfter(answer(GrpcStatus.PERMISSION_DENIED, "account_unlinked"), ClientError.NotAllowed("account_unlinked"))
    }

    @Test
    fun aRevokedDeviceKeepsItsStagedCommit() = runTest {
        sendAfter(answer(GrpcStatus.PERMISSION_DENIED, "device_revoked"), ClientError.Gone(GoneReason.DeviceRevoked))
    }

    @Test
    fun anOutdatedClientKeepsItsStagedCommit() = runTest {
        sendAfter(answer(GrpcStatus.FAILED_PRECONDITION, "upgrade_required", mapOf("minimum_version" to "9.0.0")), ClientError.UpgradeRequired("9.0.0"))
    }

    @Test
    fun anInternalAnswerWithAReasonKeepsTheStagedCommit() = runTest {
        sendAfter(answer(GrpcStatus.INTERNAL, "database_down"), ClientError.Failed("internal"))
    }

    @Test
    fun aRepeatThatNeverLeftDoesNotHideThatTheFirstCopyMayHaveArrived() = runTest {
        val failures = ArrayDeque(listOf(IOException("answer lost"), IOException("unreachable").apply { addSuppressed(RequestNotSent()) }))
        val staging = staging(answering { failures.removeFirst() })
        staging.requestOf(emptyList())

        assertEquals(ClientError.Offline, assertFailsWith<ClientError> { staging.commits.send(GROUP) })
    }

    @Test
    fun aLaterCommitOfTheGroupCarriesNoRemovedDevicesOfAnEarlierOne() = runTest {
        val staging = staging()
        val gone = listOf(DeviceRef("account".encodeUtf8(), "device".encodeUtf8()))

        assertEquals(gone, staging.requestOf(gone).meta?.removed)
        assertEquals(emptyList(), staging.requestOf(emptyList()).meta?.removed)
    }

    @Test
    fun theAddedDevicesOfTheMetaAreTheWelcomeTargets() = runTest {
        val added = Addressed(DeviceId("device".encodeUtf8()), "account".encodeToByteArray(), byteArrayOf(9))

        val request = staging().requestOf(emptyList(), listOf(added))

        assertEquals(listOf(DeviceRef("account".encodeUtf8(), "device".encodeUtf8())), request.meta?.added)
    }
}
