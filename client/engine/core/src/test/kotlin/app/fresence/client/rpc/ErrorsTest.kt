package app.fresence.client.rpc

import app.fresence.client.RecordingLogger
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.ClientError
import app.fresence.model.GoneReason
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private fun grpc(status: GrpcStatus, reason: String? = null, metadata: Map<String, String> = emptyMap()): GrpcException {
    val details = reason?.let { listOf(AnyMessage.pack(ErrorInfo(reason = it, domain = "fresence", metadata = metadata))) }.orEmpty()
    return GrpcException(status, "message", Status(code = status.code, details = details).encode(), null)
}

class ErrorsTest {
    @Test
    fun `unavailable and deadline are offline`() {
        assertEquals(ClientError.Offline, grpc(GrpcStatus.UNAVAILABLE).toClientError())
        assertEquals(ClientError.Offline, grpc(GrpcStatus.DEADLINE_EXCEEDED).toClientError())
        assertEquals(ClientError.Offline, grpc(GrpcStatus.UNAVAILABLE, "bus_lost").toClientError())
        assertEquals(ClientError.Offline, IOException("reset").toClientError())
    }

    @Test
    fun `upgrade_required carries the minimum version`() {
        val error = grpc(GrpcStatus.FAILED_PRECONDITION, "upgrade_required", mapOf("platform" to "android", "minimum_version" to "0.30.0"))
        assertEquals(ClientError.UpgradeRequired("0.30.0"), error.toClientError())
    }

    @Test
    fun `unauthenticated is gone as a revoked device`() {
        assertEquals(ClientError.Gone(GoneReason.DeviceRevoked), grpc(GrpcStatus.UNAUTHENTICATED).toClientError())
        assertEquals(ClientError.Gone(GoneReason.DeviceRevoked), grpc(GrpcStatus.UNAUTHENTICATED, "access_revoked").toClientError())
        assertEquals(ClientError.Gone(GoneReason.DeviceRevoked), grpc(GrpcStatus.PERMISSION_DENIED, "device_revoked").toClientError())
    }

    @Test
    fun `a closed or erased account is gone`() {
        assertEquals(ClientError.Gone(GoneReason.AccountClosed), grpc(GrpcStatus.FAILED_PRECONDITION, "account_closed").toClientError())
        assertEquals(ClientError.Gone(GoneReason.AccountErased), grpc(GrpcStatus.FAILED_PRECONDITION, "account_erased").toClientError())
    }

    @Test
    fun `not found keeps the reason`() {
        assertEquals(ClientError.NotFound("room_not_found"), grpc(GrpcStatus.NOT_FOUND, "room_not_found").toClientError())
        assertEquals(ClientError.NotFound("media_not_found"), grpc(GrpcStatus.NOT_FOUND, "media_not_found").toClientError())
        assertEquals(ClientError.NotFound("pack_not_found"), grpc(GrpcStatus.NOT_FOUND, "pack_not_found").toClientError())
        assertEquals(ClientError.NotFound("not_found"), grpc(GrpcStatus.NOT_FOUND).toClientError())
    }

    @Test
    fun `permission denied is not allowed`() {
        assertEquals(ClientError.NotAllowed("not_admin"), grpc(GrpcStatus.PERMISSION_DENIED, "not_admin").toClientError())
        assertEquals(ClientError.NotAllowed("invite_proof_rejected"), grpc(GrpcStatus.PERMISSION_DENIED, "invite_proof_rejected").toClientError())
        assertEquals(ClientError.NotAllowed("denied"), grpc(GrpcStatus.PERMISSION_DENIED).toClientError())
    }

    @Test
    fun `resource exhausted is a limit with the server's delay`() {
        val limited = grpc(GrpcStatus.RESOURCE_EXHAUSTED, "put_state_rate_limited", mapOf("retry_after_ms" to "750"))
        assertEquals(ClientError.Limit("put_state_rate_limited", 750.milliseconds), limited.toClientError())
        assertEquals(ClientError.Limit("mailbox_quota", null), grpc(GrpcStatus.RESOURCE_EXHAUSTED, "mailbox_quota").toClientError())
        assertEquals(ClientError.Limit("section_quota", null), grpc(GrpcStatus.RESOURCE_EXHAUSTED, "section_quota").toClientError())
        assertEquals(ClientError.Limit("limit", null), grpc(GrpcStatus.RESOURCE_EXHAUSTED).toClientError())
    }

    @Test
    fun `a rate limited registration is a limit that keeps the wait`() {
        val limited = grpc(GrpcStatus.RESOURCE_EXHAUSTED, "registration_rate_limited", mapOf("retry_after_ms" to "1500000"))
        assertEquals(ClientError.Limit("registration_rate_limited", 25.minutes), limited.toClientError())
    }

    @Test
    fun `a missing or zero or garbled retry_after_ms is no wait at all`() {
        assertEquals(ClientError.Limit("registration_rate_limited", null), grpc(GrpcStatus.RESOURCE_EXHAUSTED, "registration_rate_limited").toClientError())
        for (value in listOf("0", "-5", "soon", "")) {
            val error = grpc(GrpcStatus.RESOURCE_EXHAUSTED, "registration_rate_limited", mapOf("retry_after_ms" to value))
            assertEquals(ClientError.Limit("registration_rate_limited", null), error.toClientError(), value)
        }
    }

    @Test
    fun `an integrity outage is a limit with the wait and never offline`() {
        val outage = grpc(GrpcStatus.UNAVAILABLE, "registration_integrity_unavailable", mapOf("retry_after_ms" to "30000"))
        assertEquals(ClientError.Limit("registration_integrity_unavailable", 30.seconds), outage.toClientError())
        val bare = grpc(GrpcStatus.UNAVAILABLE, "registration_integrity_unavailable")
        assertEquals(ClientError.Limit("registration_integrity_unavailable", null), bare.toClientError())
        assertTrue(outage.toWriteError().provesNotStored())
    }

    @Test
    fun `a missing or invalid registration proof is a failure named by its reason`() {
        assertEquals(ClientError.Failed("registration_proof_required"), grpc(GrpcStatus.INVALID_ARGUMENT, "registration_proof_required").toClientError())
        assertEquals(ClientError.Failed("registration_proof_invalid"), grpc(GrpcStatus.INVALID_ARGUMENT, "registration_proof_invalid").toClientError())
    }

    @Test
    fun `an unlinked refusal names the limit`() {
        for (name in listOf("media_upload", "rooms", "packs", "account_data", "search")) {
            val refusal = grpc(GrpcStatus.PERMISSION_DENIED, "account_unlinked", mapOf("limit" to name))
            assertEquals(ClientError.NotAllowed("account_unlinked", name), refusal.toClientError(), name)
        }
        val unknown = grpc(GrpcStatus.PERMISSION_DENIED, "account_unlinked", mapOf("limit" to "something_new"))
        assertEquals(ClientError.NotAllowed("account_unlinked", "something_new"), unknown.toClientError())
    }

    @Test
    fun `an unlinked refusal without a limit name is still an unlinked refusal`() {
        assertEquals(ClientError.NotAllowed("account_unlinked", null), grpc(GrpcStatus.PERMISSION_DENIED, "account_unlinked").toClientError())
        val blank = grpc(GrpcStatus.PERMISSION_DENIED, "account_unlinked", mapOf("limit" to " "))
        assertEquals(ClientError.NotAllowed("account_unlinked", null), blank.toClientError())
    }

    @Test
    fun `unusable codes are invalid code`() {
        listOf("offer_missing", "offer_used", "offer_expired", "verifier_sig", "pack_id_invalid").forEach {
            assertEquals(ClientError.InvalidCode(it), grpc(GrpcStatus.INVALID_ARGUMENT, it).toClientError(), it)
        }
        assertEquals(ClientError.Failed("invalid_blob"), grpc(GrpcStatus.INVALID_ARGUMENT, "invalid_blob").toClientError())
    }

    @Test
    fun `aborted never surfaces its reason`() {
        listOf("room_head_moved", "chain_head_moved", "account_data_seq_moved", "publish_conflict").forEach {
            assertEquals(ClientError.Failed("conflict"), grpc(GrpcStatus.ABORTED, it).toClientError(), it)
        }
    }

    @Test
    fun `every other code is a failure named by reason or code`() {
        assertEquals(ClientError.Failed("search_unavailable"), grpc(GrpcStatus.FAILED_PRECONDITION, "search_unavailable").toClientError())
        assertEquals(ClientError.Failed("no_stream"), grpc(GrpcStatus.FAILED_PRECONDITION, "no_stream").toClientError())
        assertEquals(ClientError.Failed("account_exists"), grpc(GrpcStatus.ALREADY_EXISTS, "account_exists").toClientError())
        assertEquals(ClientError.Failed("internal"), grpc(GrpcStatus.INTERNAL).toClientError())
        assertEquals(ClientError.Failed("unimplemented"), grpc(GrpcStatus.UNIMPLEMENTED).toClientError())
        assertEquals(ClientError.Failed("cancelled"), grpc(GrpcStatus.CANCELLED).toClientError())
        assertEquals(ClientError.Failed("unknown"), grpc(GrpcStatus.UNKNOWN).toClientError())
        assertEquals(ClientError.Failed("data_loss"), grpc(GrpcStatus.DATA_LOSS).toClientError())
        assertEquals(ClientError.Failed("out_of_range"), grpc(GrpcStatus.OUT_OF_RANGE).toClientError())
        assertEquals(ClientError.Failed("internal"), IllegalStateException("bug").toClientError())
    }

    @Test
    fun `a malformed status detail does not hide the code`() {
        val garbled = GrpcException(GrpcStatus.NOT_FOUND, "message", byteArrayOf(-1, -1, -1), null)
        assertEquals(ClientError.NotFound("not_found"), garbled.toClientError())
    }

    @Test
    fun `raw route statuses`() {
        assertEquals(ClientError.UpgradeRequired(""), fromHttp(426))
        assertEquals(ClientError.Gone(GoneReason.DeviceRevoked), fromHttp(401))
        assertEquals(ClientError.NotAllowed("forbidden"), fromHttp(403))
        assertEquals(ClientError.NotFound("not_found"), fromHttp(404))
        assertEquals(ClientError.Limit("too_large", null), fromHttp(413))
        assertEquals(ClientError.Limit("rate_limited", 2000.milliseconds), fromHttp(429, 2000.milliseconds))
        assertEquals(ClientError.Offline, fromHttp(503))
        assertEquals(ClientError.Failed("http_400"), fromHttp(400))
    }

    @Test
    fun `a server failure is a warning and a bug in the call is an error with its cause`() {
        val log = RecordingLogger()
        grpc(GrpcStatus.NOT_FOUND, "room_not_found").toClientError(log)
        grpc(GrpcStatus.UNAVAILABLE).toClientError(log)
        assertEquals(emptyList(), log.events)

        grpc(GrpcStatus.INTERNAL).toClientError(log)
        val bug = IllegalStateException("bug")
        bug.toClientError(log)

        assertEquals(listOf("warn:rpc_failed", "error:rpc_failed"), log.events)
        assertEquals(listOf<Throwable?>(bug), log.causes("error:rpc_failed"))
    }

    @Test
    fun `a failure logs the server message`() {
        val log = RecordingLogger()
        GrpcException(GrpcStatus.INVALID_ARGUMENT, "name: value length must be at most 64 characters", null, null).toClientError(log)

        assertEquals(
            listOf("name: value length must be at most 64 characters"),
            log.fields("warn:rpc_failed").map { it["server_message"] },
        )
    }

    @Test
    fun `an unreachable server is logged with the transport message`() {
        val log = RecordingLogger()
        assertEquals(ClientError.Offline, IOException("Unexpected response code for CONNECT: 404").toClientError(log))
        assertEquals(listOf("info:rpc_unreachable"), log.events)
        assertEquals("Unexpected response code for CONNECT: 404", log.causes("info:rpc_unreachable").single()?.message)
    }

    @Test
    fun `a client error passes through unchanged`() {
        val error = ClientError.Limit("sections", null)
        assertTrue(error === error.toClientError())
    }

    @Test
    fun `mapErrors converts failures and rethrows its own cancellation`() = runTest {
        val log = RecordingLogger()
        assertEquals(ClientError.Offline, assertFailsWith<ClientError> { mapErrors(log) { throw IOException("down") } })
        assertEquals(7, mapErrors(log) { 7 })
        val running = launch(start = CoroutineStart.UNDISPATCHED) {
            mapErrors(log) { awaitCancellation() }
        }
        running.cancelAndJoin()
        assertTrue(running.isCancelled)
    }

    @Test
    fun `catchNonCancel hands a foreign cancellation to onFailure while its own coroutine is active`() = runTest {
        val foreign = CompletableDeferred<Unit>().apply { cancel(CancellationException("channel cancelled")) }
        assertEquals(Unit, catchNonCancel({ Unit }) { foreign.await() })
        assertEquals("failed", catchNonCancel({ "failed" }) { throw CancellationException("x") })
        assertEquals(2, catchNonCancel({ 2 }) { throw IllegalStateException("x") })
    }

    @Test
    fun `catchNonCancel rethrows when the calling coroutine itself is cancelled`() = runTest {
        var handed = false
        val running = launch(start = CoroutineStart.UNDISPATCHED) {
            catchNonCancel({ handed = true }) { awaitCancellation() }
        }
        running.cancelAndJoin()
        assertTrue(running.isCancelled)
        assertEquals(false, handed)
    }

    @Test
    fun `a lost connection passed up stays lost after the caller swallowed a server answer`() = runTest {
        val judged = mutableListOf<Boolean>()
        val judge: (Exception, Boolean) -> Unit = { failure, lost ->
            judged += lost
            throw failure
        }
        assertFailsWith<ClientError> {
            tellingLost(judge) {
                assertFailsWith<ClientError> { mapErrors(RecordingLogger()) { throw grpc(GrpcStatus.UNAVAILABLE) } }
                tellingLost(judge) { mapErrors(RecordingLogger()) { throw IOException("reset") } }
            }
        }
        assertEquals(listOf(true, true), judged)
    }

    @Test
    fun `only a write that never left or a refusal of the server proves it was not stored`() {
        val inDoubt = listOf(
            IOException("reset"),
            grpc(GrpcStatus.UNAVAILABLE),
            grpc(GrpcStatus.DEADLINE_EXCEEDED),
            grpc(GrpcStatus.INTERNAL),
            grpc(GrpcStatus.INTERNAL, "store_failed"),
            grpc(GrpcStatus.UNKNOWN),
            grpc(GrpcStatus.CANCELLED),
            grpc(GrpcStatus.DATA_LOSS),
            IllegalStateException("decode"),
        )
        val refused = listOf(
            grpc(GrpcStatus.UNAUTHENTICATED),
            grpc(GrpcStatus.PERMISSION_DENIED, "not_member"),
            grpc(GrpcStatus.NOT_FOUND, "room_unknown"),
            grpc(GrpcStatus.RESOURCE_EXHAUSTED, "rate_limited"),
            grpc(GrpcStatus.FAILED_PRECONDITION, "feed_stale_rev"),
            grpc(GrpcStatus.INVALID_ARGUMENT, "feed_op_too_large"),
            grpc(GrpcStatus.ABORTED),
        )
        assertEquals(emptyList(), inDoubt.filter { it.toWriteError().provesNotStored() })
        assertEquals(emptyList(), refused.filterNot { it.toWriteError().provesNotStored() })
        assertTrue(ClientError.NotSent.provesNotStored())
    }
}
