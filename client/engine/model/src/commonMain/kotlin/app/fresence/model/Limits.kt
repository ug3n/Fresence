package app.fresence.model

import app.fresence.client.crypto.SEAL_OVERHEAD
import app.fresence.model.LimitOwner.Account
import app.fresence.model.LimitOwner.Recipient
import app.fresence.model.LimitOwner.Room
import app.fresence.model.LimitOwner.Server
import app.fresence.model.LimitPasses.AfterWait
import app.fresence.model.LimitPasses.Never
import app.fresence.model.LimitPasses.WhenFreed
import app.fresence.protocol.MAX_BLOB_BYTES
import fresence.errors.v1.ErrorReason

enum class LimitPasses { AfterWait, WhenFreed, Never }

// Account includes what the server counts per device or network of the caller; Recipient is the device being added.
enum class LimitOwner { Account, Recipient, Room, Server }

// owner is null for a reason this build does not know. resentAsIs: retried even when no retry_after came with it.
data class LimitKind(val passes: LimitPasses, val owner: LimitOwner?, val resentAsIs: Boolean = false)

const val MAX_POSTS = 10

const val MEDIA_MAX_BYTES = MAX_BLOB_BYTES
const val MAX_CLIP_BYTES = MEDIA_MAX_BYTES - SEAL_OVERHEAD

val SERVER_LIMITS: Map<String, LimitKind> = mapOf(
    ErrorReason.ERROR_REASON_RATE_LIMITED to LimitKind(AfterWait, Account, resentAsIs = true),
    ErrorReason.ERROR_REASON_STREAM_RATE_LIMITED to LimitKind(AfterWait, Account),
    ErrorReason.ERROR_REASON_REGISTRATION_RATE_LIMITED to LimitKind(AfterWait, Account),
    ErrorReason.ERROR_REASON_REGISTRATION_INTEGRITY_UNAVAILABLE to LimitKind(AfterWait, Server, resentAsIs = true),
    ErrorReason.ERROR_REASON_SIGN_IN_RATE_LIMITED to LimitKind(AfterWait, Account),
    ErrorReason.ERROR_REASON_CHAIN_READ_RATE_LIMITED to LimitKind(AfterWait, Account),
    ErrorReason.ERROR_REASON_CHAIN_APPEND_RATE_LIMITED to LimitKind(AfterWait, Account),
    ErrorReason.ERROR_REASON_PROVISION_RATE_LIMITED to LimitKind(AfterWait, Account),
    ErrorReason.ERROR_REASON_KEY_PACKAGE_CLAIM_RATE_LIMITED to LimitKind(AfterWait, Account),
    ErrorReason.ERROR_REASON_MEDIA_UPLOAD_QUOTA to LimitKind(WhenFreed, Account),
    ErrorReason.ERROR_REASON_WELCOME_QUOTA to LimitKind(WhenFreed, Recipient, resentAsIs = true),
    ErrorReason.ERROR_REASON_PROPOSAL_QUOTA to LimitKind(WhenFreed, Account, resentAsIs = true),
    ErrorReason.ERROR_REASON_INVITE_QUOTA to LimitKind(WhenFreed, Account, resentAsIs = true),
    ErrorReason.ERROR_REASON_JOIN_REQUEST_QUOTA to LimitKind(WhenFreed, Room),
    ErrorReason.ERROR_REASON_KEY_PACKAGE_QUOTA to LimitKind(WhenFreed, Account),
    ErrorReason.ERROR_REASON_MEDIA_UPLOAD_RATE_LIMITED to LimitKind(AfterWait, Account, resentAsIs = true),
    ErrorReason.ERROR_REASON_MEDIA_QUOTA to LimitKind(WhenFreed, Account),
    ErrorReason.ERROR_REASON_ACCOUNT_UNLINKED to LimitKind(WhenFreed, Account),
    ErrorReason.ERROR_REASON_ROOM_LOG_QUOTA to LimitKind(WhenFreed, Room),
    ErrorReason.ERROR_REASON_ACCOUNT_LOG_QUOTA to LimitKind(WhenFreed, Account),
    ErrorReason.ERROR_REASON_MEDIA_SERVER_QUOTA to LimitKind(WhenFreed, Server),
    ErrorReason.ERROR_REASON_ROOM_LOG_SERVER_QUOTA to LimitKind(WhenFreed, Server),
    ErrorReason.ERROR_REASON_ROOM_QUOTA to LimitKind(Never, Account),
    ErrorReason.ERROR_REASON_DEVICE_QUOTA to LimitKind(Never, Account),
    ErrorReason.ERROR_REASON_CHAIN_QUOTA to LimitKind(Never, Account),
    ErrorReason.ERROR_REASON_PACK_QUOTA to LimitKind(Never, Account),
    ErrorReason.ERROR_REASON_PROVISION_QUOTA to LimitKind(Never, Account),
    ErrorReason.ERROR_REASON_REQUEST_TOO_LARGE to LimitKind(Never, Account),
    ErrorReason.ERROR_REASON_MESSAGE_TOO_LARGE to LimitKind(Never, Account),
    ErrorReason.ERROR_REASON_LINK_TOO_LARGE to LimitKind(Never, Account),
    ErrorReason.ERROR_REASON_PROVISION_MESSAGE_TOO_LARGE to LimitKind(Never, Account),
    ErrorReason.ERROR_REASON_PACK_TOO_LARGE to LimitKind(Never, Account),
    ErrorReason.ERROR_REASON_MEDIA_TOO_LARGE to LimitKind(Never, Account),
    ErrorReason.ERROR_REASON_MEDIA_METADATA_TOO_LARGE to LimitKind(Never, Account),
).mapKeys { it.key.wire }
