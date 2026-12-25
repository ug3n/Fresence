package app.fresence.uikit

import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_UNLINKED
import app.fresence.model.REASON_INTEGRITY_UNAVAILABLE
import app.fresence.model.REASON_REGISTRATION_RATE_LIMITED
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.error_failed
import app.fresence.uikit.resources.error_packs_full
import app.fresence.uikit.resources.error_photo_too_big
import app.fresence.uikit.resources.limit_account_log
import app.fresence.uikit.resources.limit_chain
import app.fresence.uikit.resources.limit_code_used_up
import app.fresence.uikit.resources.limit_devices
import app.fresence.uikit.resources.limit_invite_full
import app.fresence.uikit.resources.limit_invites
import app.fresence.uikit.resources.limit_proposals
import app.fresence.uikit.resources.limit_room_log
import app.fresence.uikit.resources.limit_rooms
import app.fresence.uikit.resources.limit_server_full
import app.fresence.uikit.resources.limit_storage
import app.fresence.uikit.resources.limit_tile
import app.fresence.uikit.resources.limit_tile_code
import app.fresence.uikit.resources.limit_tile_state
import app.fresence.uikit.resources.limit_tile_wish
import app.fresence.uikit.resources.limit_tile_wishes
import app.fresence.uikit.resources.limit_tiles
import app.fresence.uikit.resources.limit_too_large
import app.fresence.uikit.resources.limit_uploads
import app.fresence.uikit.resources.limit_wait
import app.fresence.uikit.resources.limit_welcomes
import app.fresence.uikit.resources.unlinked_generic
import app.fresence.uikit.resources.unlinked_media_upload
import app.fresence.uikit.resources.unlinked_packs
import app.fresence.uikit.resources.unlinked_room_log
import app.fresence.uikit.resources.unlinked_rooms
import org.jetbrains.compose.resources.StringResource

// Every key of SERVER_LIMITS has an entry, the silent background ones too.
internal val LIMIT_TEXTS: Map<String, StringResource> = mapOf(
    "rate_limited" to Res.string.limit_wait,
    "stream_rate_limited" to Res.string.limit_wait,
    REASON_REGISTRATION_RATE_LIMITED to Res.string.limit_wait,
    REASON_INTEGRITY_UNAVAILABLE to Res.string.limit_wait,
    "sign_in_rate_limited" to Res.string.limit_wait,
    "chain_read_rate_limited" to Res.string.limit_wait,
    "chain_append_rate_limited" to Res.string.limit_wait,
    "provision_rate_limited" to Res.string.limit_wait,
    "key_package_claim_rate_limited" to Res.string.limit_wait,
    "media_upload_quota" to Res.string.limit_uploads,
    "welcome_quota" to Res.string.limit_welcomes,
    "proposal_quota" to Res.string.limit_proposals,
    "invite_quota" to Res.string.limit_invites,
    "join_request_quota" to Res.string.limit_invite_full,
    "key_package_quota" to Res.string.error_failed,
    "media_upload_rate_limited" to Res.string.limit_wait,
    "media_quota" to Res.string.limit_storage,
    REASON_ACCOUNT_UNLINKED to Res.string.unlinked_generic,
    "room_log_quota" to Res.string.limit_room_log,
    "account_log_quota" to Res.string.limit_account_log,
    "media_server_quota" to Res.string.limit_server_full,
    "room_log_server_quota" to Res.string.limit_server_full,
    "room_quota" to Res.string.limit_rooms,
    "device_quota" to Res.string.limit_devices,
    "chain_quota" to Res.string.limit_chain,
    "pack_quota" to Res.string.error_packs_full,
    "provision_quota" to Res.string.limit_code_used_up,
    "request_too_large" to Res.string.limit_too_large,
    "message_too_large" to Res.string.limit_too_large,
    "link_too_large" to Res.string.limit_too_large,
    "provision_message_too_large" to Res.string.limit_too_large,
    "pack_too_large" to Res.string.limit_too_large,
    "media_too_large" to Res.string.error_photo_too_big,
    "media_metadata_too_large" to Res.string.limit_too_large,
)

// The reasons of `tileRefusal`: the account refuses these itself, no server limit stands behind them.
internal val TILE_LIMIT_TEXTS: Map<String, StringResource> = mapOf(
    "tile_code_too_large" to Res.string.limit_tile_code,
    "tile_too_large" to Res.string.limit_tile,
    "tile_state_too_large" to Res.string.limit_tile_state,
    "tiles_full" to Res.string.limit_tiles,
    "tile_wish_too_long" to Res.string.limit_tile_wish,
    "tile_wishes_full" to Res.string.limit_tile_wishes,
)

fun limitText(error: ClientError.Limit): StringResource = LIMIT_TEXTS[error.reason] ?: TILE_LIMIT_TEXTS[error.reason]
    ?: if (error.retryAfter != null) Res.string.limit_wait else Res.string.error_failed

fun unlinkedText(limit: String?): StringResource = when (limit) {
    "media_upload" -> Res.string.unlinked_media_upload
    "rooms" -> Res.string.unlinked_rooms
    "packs" -> Res.string.unlinked_packs
    "room_log" -> Res.string.unlinked_room_log
    else -> Res.string.unlinked_generic
}
