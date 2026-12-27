package app.fresence.client.rpc

import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.ClientError
import app.fresence.model.GoneReason
import app.fresence.model.REASON_ACCOUNT_UNLINKED
import app.fresence.model.REASON_INTEGRITY_UNAVAILABLE
import app.fresence.model.wire
import app.fresence.protocol.decodeUntrusted
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.errors.v1.ErrorReason
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val REASON_UPGRADE_REQUIRED = ErrorReason.ERROR_REASON_UPGRADE_REQUIRED.wire
const val REASON_CONFLICT = "conflict"
val REASON_EPOCH_MOVED = ErrorReason.ERROR_REASON_EPOCH_MOVED.wire
val REASON_LOG_MOVED = ErrorReason.ERROR_REASON_LOG_MOVED.wire
val REASON_DEVICE_REMOVED = ErrorReason.ERROR_REASON_DEVICE_REMOVED.wire
val REASON_GROUP_NOT_FOUND = ErrorReason.ERROR_REASON_GROUP_NOT_FOUND.wire

private const val RETRY_AFTER_MS = "retry_after_ms"
private const val LIMIT_NAME = "limit"
private const val MINIMUM_VERSION = "minimum_version"
private const val ERROR_INFO_TYPE = "type.googleapis.com/google.rpc.ErrorInfo"
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
internal const val HTTP_NOT_FOUND = 404
private const val HTTP_TOO_LARGE = 413
private const val HTTP_UPGRADE_REQUIRED = 426
private const val HTTP_RATE_LIMITED = 429
internal const val HTTP_SERVER_ERROR = 500

// The refusals of a send that a log read answers.
val REREAD_REASONS = setOf(REASON_EPOCH_MOVED, REASON_LOG_MOVED)

// Refusals a client meets in normal use and answers itself: another device won a feed slot, the account chain moved.
private val routineRefusals = setOf("feed_stale_rev", "feed_stale_chain", REASON_LOG_MOVED)

private val REASON_PACK_ID_INVALID = ErrorReason.ERROR_REASON_PACK_ID_INVALID.wire

suspend inline fun <T> mapErrors(log: Logger, block: () -> T): T = catchNonCancel({
    noteServerAnswer(it)
    throw it.toClientError(log)
}, block)

// ClientError.Offline is a lost connection and also a server that answered with UNAVAILABLE, a deadline or a 5xx: the
// UI and the retries treat both alike, what contains the failure of one group or notice must not.
internal class ServerAnswers : AbstractCoroutineContextElement(Key) {
    private val mutableAnswered = MutableStateFlow(false)
    val answered: StateFlow<Boolean> = mutableAnswered

    fun note(answered: Boolean) {
        mutableAnswered.value = answered
    }

    companion object Key : CoroutineContext.Key<ServerAnswers>
}

// Runs block and gives failed its failure with whether the connection was lost. The mark is this block's own, read as
// block fails; a lost connection clears the enclosing one, so a caller it is thrown on to reads it as lost too.
internal suspend fun <T> tellingLost(failed: (failure: Exception, lost: Boolean) -> T, block: suspend () -> T): T {
    val enclosing = currentCoroutineContext()[ServerAnswers]
    val server = ServerAnswers()
    return catchNonCancel({
        val lost = it is ClientError.Offline && !server.answered.value
        if (lost) enclosing?.note(false)
        failed(it, lost)
    }) { withContext(server) { block() } }
}

@PublishedApi
internal suspend fun noteServerAnswer(failure: Throwable) {
    if (failure is ClientError) return
    val answered = generateSequence(failure) { it.cause }.any { it is GrpcException || it is ServerErrorStatus }
    currentCoroutineContext()[ServerAnswers]?.note(answered)
}

// An answer of the server, the network or a file system, so not a bug here. A ClientError is one already mapped.
fun Throwable.isIoOutcome(): Boolean = this is IOException || this is ClientError

// The wait a refusal names: it is waited out and is not a failure of what was asked.
fun Throwable.namedWait(): Duration? = (this as? ClientError.Limit)?.retryAfter

fun Throwable.toClientError(log: Logger? = null): ClientError {
    val mapped = when (this) {
        is ClientError -> this
        is GrpcException -> fromGrpc(this)
        is IOException -> ClientError.Offline
        else -> ClientError.Failed("internal")
    }
    if (mapped is ClientError.Failed && mapped !== this && mapped.reason in routineRefusals) {
        log?.info("rpc_refused", "reason" to mapped.reason)
    } else if (this is GrpcException && mapped is ClientError.Failed) {
        log?.warn("rpc_failed", "reason" to mapped.reason, "server_message" to grpcMessage?.takeIf { it.isNotBlank() }, cause = this)
    } else if (mapped is ClientError.Failed && mapped !== this) {
        log?.error("rpc_failed", "reason" to mapped.reason, cause = this)
    }
    if (this is IOException && this !is GrpcException) {
        log?.info("rpc_unreachable", cause = this)
    }
    return mapped
}

private val inDoubtStatuses = setOf(GrpcStatus.UNKNOWN, GrpcStatus.CANCELLED, GrpcStatus.INTERNAL, GrpcStatus.DATA_LOSS)

// The Failed reasons of a write that may have been stored: a gRPC status that is no refusal, or a local error after
// the call began.
val IN_DOUBT_REASONS = inDoubtStatuses.map { it.name.lowercase() }.toSet()

// Of a write, only a failure before any attempt began sending is NotSent; anything later may have stored it, including
// UNAVAILABLE, DEADLINE_EXCEEDED and a 5xx, which are Offline.
fun Throwable.toWriteError(log: Logger? = null): ClientError {
    val mapped = toClientError(log)
    return when {
        mapped == ClientError.Offline && this is IOException && requestNotSent() -> ClientError.NotSent
        this is GrpcException && grpcStatus in inDoubtStatuses -> ClientError.Failed(grpcStatus.name.lowercase())
        else -> mapped
    }
}

// True when the failure of a write proves the server did not store it: the request never left, or the server answered
// with a refusal.
fun ClientError.provesNotStored(): Boolean = when (this) {
    ClientError.NotSent -> true
    ClientError.Offline -> false
    is ClientError.Failed -> reason !in IN_DOUBT_REASONS
    is ClientError.UpgradeRequired, is ClientError.Gone, is ClientError.NotFound, is ClientError.NotAllowed, is ClientError.Limit,
    is ClientError.InvalidCode,
    -> true
}

// True when the server evaluated a commit and refused it, so the same bytes can never succeed: a stale epoch, a member
// that is gone, any permission refusal, a limit that does not clear. Gone and UpgradeRequired are about the device or the
// client, and a write in doubt may be stored: the staged commit stays. A refusal the table does not list yet is final.
private const val REASON_FORBIDDEN = "forbidden"
private const val REASON_DENIED = "denied"

val LOCAL_DENIALS = setOf(REASON_FORBIDDEN, REASON_DENIED)

fun ClientError.commitRefused(): Boolean = when (this) {
    is ClientError.Failed -> reason == REASON_EPOCH_MOVED || provesNotStored()
    is ClientError.NotFound -> true
    is ClientError.NotAllowed -> reason !in LOCAL_DENIALS
    is ClientError.Limit -> !clears()
    else -> false
}

fun fromHttp(status: Int, retryAfter: Duration? = null): ClientError = when {
    status == HTTP_UNAUTHORIZED -> ClientError.Gone(GoneReason.DeviceRevoked)
    status == HTTP_FORBIDDEN -> ClientError.NotAllowed(REASON_FORBIDDEN)
    status == HTTP_NOT_FOUND -> ClientError.NotFound("not_found")
    status == HTTP_TOO_LARGE -> ClientError.Limit("too_large", null)
    status == HTTP_UPGRADE_REQUIRED -> ClientError.UpgradeRequired("")
    status == HTTP_RATE_LIMITED -> ClientError.Limit(ErrorReason.ERROR_REASON_RATE_LIMITED.wire, retryAfter)
    status >= HTTP_SERVER_ERROR -> ClientError.Offline
    else -> ClientError.Failed("http_$status")
}

fun fromHttp(response: Response): ClientError = fromHttp(response.code, response.header("Retry-After")?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.seconds)

fun errorInfoOf(e: GrpcException): ErrorInfo? {
    val details = e.grpcStatusDetails ?: return null
    return try {
        Status.ADAPTER.decodeUntrusted(details).details.firstOrNull { it.typeUrl == ERROR_INFO_TYPE }?.let { ErrorInfo.ADAPTER.decodeUntrusted(it.value) }
    } catch (_: IOException) {
        null
    }
}

private fun fromGrpc(e: GrpcException): ClientError {
    val info = errorInfoOf(e)
    val reason = info?.reason.orEmpty()
    return when (e.grpcStatus) {
        GrpcStatus.UNAVAILABLE -> if (reason == REASON_INTEGRITY_UNAVAILABLE) ClientError.Limit(reason, retryAfterOf(info)) else ClientError.Offline
        GrpcStatus.DEADLINE_EXCEEDED -> ClientError.Offline
        GrpcStatus.UNAUTHENTICATED -> ClientError.Gone(GoneReason.DeviceRevoked)
        GrpcStatus.NOT_FOUND -> ClientError.NotFound(reason.ifEmpty { "not_found" })
        GrpcStatus.PERMISSION_DENIED -> permissionDenied(reason, info)
        GrpcStatus.RESOURCE_EXHAUSTED -> ClientError.Limit(reason.ifEmpty { "limit" }, retryAfterOf(info))
        GrpcStatus.FAILED_PRECONDITION -> failedPrecondition(reason, info)
        GrpcStatus.INVALID_ARGUMENT ->
            if (reason == REASON_PACK_ID_INVALID) ClientError.InvalidCode(reason) else ClientError.Failed(reason.ifEmpty { "invalid_argument" })
        GrpcStatus.ABORTED -> ClientError.Failed(if (reason in REREAD_REASONS) reason else REASON_CONFLICT)
        else -> ClientError.Failed(reason.ifEmpty { e.grpcStatus.name.lowercase() })
    }
}

private fun permissionDenied(reason: String, info: ErrorInfo?): ClientError = when (reason) {
    "device_revoked" -> ClientError.Gone(GoneReason.DeviceRevoked)
    REASON_ACCOUNT_UNLINKED -> ClientError.NotAllowed(reason, info?.metadata?.get(LIMIT_NAME)?.takeIf { it.isNotBlank() })
    else -> ClientError.NotAllowed(reason.ifEmpty { REASON_DENIED })
}

private fun failedPrecondition(reason: String, info: ErrorInfo?): ClientError = when (reason) {
    REASON_UPGRADE_REQUIRED -> ClientError.UpgradeRequired(info?.metadata?.get(MINIMUM_VERSION).orEmpty())
    ErrorReason.ERROR_REASON_ACCOUNT_CLOSED.wire -> ClientError.Gone(GoneReason.AccountClosed)
    ErrorReason.ERROR_REASON_ACCOUNT_ERASED.wire -> ClientError.Gone(GoneReason.AccountErased)
    else -> ClientError.Failed(reason.ifEmpty { "failed_precondition" })
}

private fun retryAfterOf(info: ErrorInfo?): Duration? = info?.metadata?.get(RETRY_AFTER_MS)?.toLongOrNull()?.milliseconds?.takeIf { it.isPositive() }
