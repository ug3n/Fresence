package app.fresence.model

import fresence.errors.v1.ErrorReason
import kotlin.time.Duration

enum class GoneReason { DeviceRevoked, AccountClosed, AccountErased, AccountDeletedHere }

val ErrorReason.wire: String get() = name.removePrefix("ERROR_REASON_").lowercase()

val REASON_REGISTRATION_RATE_LIMITED = ErrorReason.ERROR_REASON_REGISTRATION_RATE_LIMITED.wire
val REASON_INTEGRITY_UNAVAILABLE = ErrorReason.ERROR_REASON_REGISTRATION_INTEGRITY_UNAVAILABLE.wire
val REASON_ACCOUNT_UNLINKED = ErrorReason.ERROR_REASON_ACCOUNT_UNLINKED.wire

const val REASON_ROOM_NOT_FOUND = "room_not_found"
const val REASON_POST_LIMIT = "post_limit"
const val REASON_SERVER_ADDRESS = "server_address"
const val REASON_SERVER_INSECURE = "server_insecure"
const val REASON_ACCOUNT_IN_USE = "account_in_use"
const val REASON_ACCOUNT_SHARED = "account_shared"
const val REASON_DELETION_CANCELLED = "deletion_cancelled"
const val REASON_DELETION_EXPIRED = "deletion_expired"
const val REASON_DELETION_WAITING = "deletion_waiting"
const val REASON_SERVER_MOVING = "server_moving"
const val REASON_PROVISION_WRONG_SIDE = "provision_wrong_side"
const val REASON_PROVISION_WITHDRAWN = "provision_withdrawn"
const val REASON_PROVISION_EXPIRED = "provision_expired"
const val REASON_PROVISION_USED = "provision_used"
const val REASON_EXCHANGE_GONE = "exchange_gone"
const val REASON_EXCHANGE_UNSUPPORTED = "exchange_unsupported"

// The UI branches on these cases only. ABORTED never reaches it: owners retry, and what survives
// five tries is Failed("conflict"). NotSent is an Offline write whose request never reached the server; the UI
// treats it as Offline.
sealed class ClientError : Exception() {
    data object Offline : ClientError()

    data object NotSent : ClientError()

    data class UpgradeRequired(val minVersion: String) : ClientError()

    data class Gone(val why: GoneReason) : ClientError()

    data class NotFound(val reason: String) : ClientError()

    data class NotAllowed(val reason: String, val limit: String? = null) : ClientError()

    data class Limit(val reason: String, val retryAfter: Duration?) : ClientError()

    data class InvalidCode(val reason: String) : ClientError()

    data class Failed(val reason: String) : ClientError()

    override val message: String
        get() = toString()
}
