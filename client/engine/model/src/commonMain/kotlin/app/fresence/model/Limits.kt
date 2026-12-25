package app.fresence.model

import app.fresence.model.LimitOwner.Account
import app.fresence.model.LimitOwner.Recipient
import app.fresence.model.LimitOwner.Room
import app.fresence.model.LimitOwner.Server
import app.fresence.model.LimitPasses.AfterWait
import app.fresence.model.LimitPasses.Never
import app.fresence.model.LimitPasses.WhenFreed

enum class LimitPasses { AfterWait, WhenFreed, Never }

// Account includes what the server counts per device or network of the caller; Recipient is the device being added.
enum class LimitOwner { Account, Recipient, Room, Server }

// owner is null for a reason this build does not know. resentAsIs: retried even when no retry_after came with it.
data class LimitKind(val passes: LimitPasses, val owner: LimitOwner?, val resentAsIs: Boolean = false)

val SERVER_LIMITS: Map<String, LimitKind> = mapOf(
    "rate_limited" to LimitKind(AfterWait, Account, resentAsIs = true),
    "stream_rate_limited" to LimitKind(AfterWait, Account),
    REASON_REGISTRATION_RATE_LIMITED to LimitKind(AfterWait, Account),
    REASON_INTEGRITY_UNAVAILABLE to LimitKind(AfterWait, Server, resentAsIs = true),
    "sign_in_rate_limited" to LimitKind(AfterWait, Account),
    "chain_read_rate_limited" to LimitKind(AfterWait, Account),
    "chain_append_rate_limited" to LimitKind(AfterWait, Account),
    "provision_rate_limited" to LimitKind(AfterWait, Account),
    "key_package_claim_rate_limited" to LimitKind(AfterWait, Account),
    "media_upload_quota" to LimitKind(WhenFreed, Account),
    "welcome_quota" to LimitKind(WhenFreed, Recipient, resentAsIs = true),
    "proposal_quota" to LimitKind(WhenFreed, Account, resentAsIs = true),
    "invite_quota" to LimitKind(WhenFreed, Account, resentAsIs = true),
    "join_request_quota" to LimitKind(WhenFreed, Room),
    "key_package_quota" to LimitKind(WhenFreed, Account),
    "media_upload_rate_limited" to LimitKind(AfterWait, Account, resentAsIs = true),
    "media_quota" to LimitKind(WhenFreed, Account),
    REASON_ACCOUNT_UNLINKED to LimitKind(WhenFreed, Account),
    "room_log_quota" to LimitKind(WhenFreed, Room),
    "account_log_quota" to LimitKind(WhenFreed, Account),
    "media_server_quota" to LimitKind(WhenFreed, Server),
    "room_log_server_quota" to LimitKind(WhenFreed, Server),
    "room_quota" to LimitKind(Never, Account),
    "device_quota" to LimitKind(Never, Account),
    "chain_quota" to LimitKind(Never, Account),
    "pack_quota" to LimitKind(Never, Account),
    "provision_quota" to LimitKind(Never, Account),
    "request_too_large" to LimitKind(Never, Account),
    "message_too_large" to LimitKind(Never, Account),
    "link_too_large" to LimitKind(Never, Account),
    "provision_message_too_large" to LimitKind(Never, Account),
    "pack_too_large" to LimitKind(Never, Account),
    "media_too_large" to LimitKind(Never, Account),
    "media_metadata_too_large" to LimitKind(Never, Account),
)
