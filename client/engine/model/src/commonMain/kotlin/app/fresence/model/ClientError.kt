package app.fresence.model

import kotlin.time.Duration

enum class GoneReason { DeviceRevoked, AccountClosed, AccountErased, AccountDeletedHere }

const val REASON_REGISTRATION_RATE_LIMITED = "registration_rate_limited"
const val REASON_INTEGRITY_UNAVAILABLE = "registration_integrity_unavailable"
const val REASON_ACCOUNT_UNLINKED = "account_unlinked"

const val REASON_ROOM_NOT_FOUND = "room_not_found"
const val REASON_SERVER_ADDRESS = "server_address"
const val REASON_SERVER_INSECURE = "server_insecure"
const val REASON_ACCOUNT_IN_USE = "account_in_use"
const val REASON_SERVER_MOVING = "server_moving"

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
